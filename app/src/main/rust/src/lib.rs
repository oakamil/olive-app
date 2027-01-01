// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

//! Android JNI entry points for `com.oakamil.olive.OliveEngine`.
//!
//! Manages the global Tokio runtimes, engine lifecycle thread, active camera (`AndroidCamera`,
//! `AndroidUvcCamera`, or `DummyCamera`), LX200/ASCOM Alpaca socket handoffs, Wi-Fi mount control,
//! JPL ephemeris queries, and targeted `libuvc` ABI workarounds.

use jni::errors::Error as JniError;
use jni::objects::{GlobalRef, JByteArray, JByteBuffer, JClass, JObject, JObjectArray, JString};
use jni::sys::{
    jboolean, jbyteArray, jdouble, jfloat, jfloatArray, jint, jintArray, jlong, jstring,
};
use jni::{JNIEnv, JavaVM};
use log::{LevelFilter, error, info, warn};
use olive_engine::mount::{
    ByteTransport, MANUAL_SLEW_MAX_SPEED, MAX_RESOLVE_ADDRS, MOUNT_CONNECT_TIMEOUT,
    MOUNT_SHUTDOWN_GRACE, MountCancel, MountConfig, MountHandle, MountProtocol, SerialConnector,
    TcpConnector, UdpConnector, bind_and_connect_udp, cancelled_err, connect_socket_cancellable,
    connect_tcp_with_timeout, connect_udp_default,
};
use olive_imu::ImuDevice;
use socket2::{Domain, Protocol, Socket, Type};
use std::collections::VecDeque;
use std::ffi::c_void;
use std::io::{Error as IoError, ErrorKind as IoErrorKind, Result as IoResult};
use std::net::{IpAddr, SocketAddr, TcpStream, UdpSocket};
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd};
use std::os::raw::{c_int, c_uint};
use std::sync::{
    Arc, Mutex, MutexGuard, OnceLock, RwLock,
    atomic::{AtomicBool, Ordering},
    mpsc,
};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};
use tokio::sync::mpsc::{Sender as MpscSender, channel as mpsc_channel};
use tokio::sync::oneshot::{Receiver as OneshotReceiver, channel as oneshot_channel};

pub mod android_camera;
pub mod android_imu;
pub mod android_uvc_camera;

struct AndroidJniBridge {
    jvm: JavaVM,
    olive_engine_class: GlobalRef,
}

static ENGINE_LIFECYCLE_LOCK: Mutex<()> = Mutex::new(());
static ANDROID_JNI: OnceLock<AndroidJniBridge> = OnceLock::new();
static LAST_BUFFER_WARN: Mutex<Option<Instant>> = Mutex::new(None);
static RUNTIME: Mutex<Option<tokio::runtime::Runtime>> = Mutex::new(None);
static TELESCOPE_RUNTIME: Mutex<Option<tokio::runtime::Runtime>> = Mutex::new(None);
static ENGINE_STOP_TX: Mutex<Option<tokio::sync::oneshot::Sender<()>>> = Mutex::new(None);
static ENGINE_IS_RUNNING: Mutex<Option<Arc<AtomicBool>>> = Mutex::new(None);
static ENGINE_STATE: Mutex<Option<Arc<RwLock<olive_engine::engine::EngineStateData>>>> =
    Mutex::new(None);
static MOUNT_HANDLE: Mutex<Option<Arc<MountHandle>>> = Mutex::new(None);
static CAMERA: Mutex<Option<Arc<dyn olive_engine::CameraTrait>>> = Mutex::new(None);
static UVC_CAMERA_RECEIVER: Mutex<Option<Arc<android_uvc_camera::AndroidUvcCamera>>> =
    Mutex::new(None);
static MAIN_ENGINE_THREAD: Mutex<Option<JoinHandle<()>>> = Mutex::new(None);
static LX200_FD_TX: Mutex<Option<MpscSender<OwnedFd>>> = Mutex::new(None);
static ALPACA_FD_TX: Mutex<Option<MpscSender<OwnedFd>>> = Mutex::new(None);
static LX200_CONTROLLER: Mutex<
    Option<Arc<RwLock<olive_engine::telescope_server::Lx200Controller>>>,
> = Mutex::new(None);
static BLE_LX200_SESSION: Mutex<Option<olive_engine::telescope_server::Lx200ByteSession>> =
    Mutex::new(None);
static BLE_EFINDER_CHANNEL: Mutex<Option<Arc<olive_engine::efinder::BleByteChannel>>> =
    Mutex::new(None);

/// Bridges `olive_imu::PersistentStorage` to Kotlin `SettingsManager` via a JNI `GlobalRef`.
/// Each call attaches the current native thread to the JVM and clears any Java exception.
struct JniStorage {
    jvm: JavaVM,
    settings_mgr: GlobalRef,
}

impl olive_imu::PersistentStorage for JniStorage {
    fn get(&self, key: &str) -> Option<String> {
        if let Ok(mut env) = self.jvm.attach_current_thread() {
            if let Ok(jkey) = env.new_string(key) {
                match env.call_method(
                    &self.settings_mgr,
                    "getString",
                    "(Ljava/lang/String;)Ljava/lang/String;",
                    &[(&jkey).into()],
                ) {
                    Ok(result) => {
                        if let Ok(jstr) = result.l() {
                            if !jstr.is_null() {
                                return env.get_string(&JString::from(jstr)).ok().map(|s| s.into());
                            }
                        }
                    }
                    Err(e) => {
                        error!("JniStorage::get call_method error: {:?}", e);
                        if let Ok(true) = env.exception_check() {
                            let _ = env.exception_clear();
                        }
                    }
                }
            }
        } else {
            error!("JniStorage::get attach_current_thread failed!");
        }
        None
    }

    fn set(&self, key: &str, value: &str) {
        if let Ok(mut env) = self.jvm.attach_current_thread() {
            if let (Ok(jkey), Ok(jval)) = (env.new_string(key), env.new_string(value)) {
                match env.call_method(
                    &self.settings_mgr,
                    "setString",
                    "(Ljava/lang/String;Ljava/lang/String;)V",
                    &[(&jkey).into(), (&jval).into()],
                ) {
                    Ok(_) => {}
                    Err(e) => {
                        error!("JniStorage::set call_method error: {:?}", e);
                        if let Ok(true) = env.exception_check() {
                            let _ = env.exception_clear();
                        }
                    }
                }
            }
        } else {
            error!("JniStorage::set attach_current_thread failed!");
        }
    }

    fn remove(&self, key: &str) {
        if let Ok(mut env) = self.jvm.attach_current_thread() {
            if let Ok(jkey) = env.new_string(key) {
                match env.call_method(
                    &self.settings_mgr,
                    "removeString",
                    "(Ljava/lang/String;)V",
                    &[(&jkey).into()],
                ) {
                    Ok(_) => {}
                    Err(e) => {
                        error!("JniStorage::remove call_method error: {:?}", e);
                        if let Ok(true) = env.exception_check() {
                            let _ = env.exception_clear();
                        }
                    }
                }
            }
        } else {
            error!("JniStorage::remove attach_current_thread failed!");
        }
    }
}

fn lock_or_recover<'a, T>(mutex: &'a Mutex<T>, name: &str) -> MutexGuard<'a, T> {
    mutex.lock().unwrap_or_else(|e| {
        error!("Mutex {} poisoned; recovering inner state", name);
        e.into_inner()
    })
}

fn throw_runtime_exception(env: &mut JNIEnv, msg: &str) {
    error!("Throwing Java RuntimeException: {}", msg);
    if let Err(e) = env.throw_new("java/lang/RuntimeException", msg) {
        error!("Failed to throw RuntimeException ({}): {:?}", msg, e);
    }
}

fn build_jni_storage(
    env: &JNIEnv,
    settings_manager: &JObject,
) -> Result<Arc<dyn olive_imu::PersistentStorage>, String> {
    let jvm = env
        .get_java_vm()
        .map_err(|e| format!("Failed to acquire JavaVM: {:?}", e))?;
    let settings_mgr = env
        .new_global_ref(settings_manager)
        .map_err(|e| format!("Failed to create global ref for SettingsManager: {:?}", e))?;
    Ok(Arc::new(JniStorage { jvm, settings_mgr }))
}

fn get_or_init_runtime_handle(
    runtime_mutex: &Mutex<Option<tokio::runtime::Runtime>>,
    name: &str,
) -> Result<tokio::runtime::Handle, String> {
    let mut runtime_lock = lock_or_recover(runtime_mutex, name);
    if runtime_lock.is_none() {
        let rt = tokio::runtime::Builder::new_multi_thread()
            .enable_all()
            .build()
            .map_err(|e| format!("Failed to build {} Tokio runtime: {}", name, e))?;
        *runtime_lock = Some(rt);
    }
    runtime_lock
        .as_ref()
        .map(|rt| rt.handle().clone())
        .ok_or_else(|| format!("{} Tokio runtime missing after initialization", name))
}

fn stop_engine_locked(_lifecycle: &MutexGuard<'_, ()>) {
    let deadline = Instant::now() + MOUNT_SHUTDOWN_GRACE;
    let mount_handle = lock_or_recover(&MOUNT_HANDLE, "MOUNT_HANDLE").take();
    if let Some(ref handle) = mount_handle {
        handle.shutdown();
    }

    if let Some(running) = lock_or_recover(&ENGINE_IS_RUNNING, "ENGINE_IS_RUNNING").take() {
        running.store(false, Ordering::SeqCst);
    }

    if let Some(tx) = lock_or_recover(&ENGINE_STOP_TX, "ENGINE_STOP_TX").take() {
        let _ = tx.send(());
    }

    // Clear globals immediately so UI and external handlers don't see stale state
    let active_camera = lock_or_recover(&CAMERA, "CAMERA").take();
    if let Some(cam) = active_camera {
        cam.stop_capture();
    }
    *lock_or_recover(&UVC_CAMERA_RECEIVER, "UVC_CAMERA_RECEIVER") = None;
    *lock_or_recover(&ENGINE_STATE, "ENGINE_STATE") = None;
    *lock_or_recover(&LX200_FD_TX, "LX200_FD_TX") = None;
    *lock_or_recover(&ALPACA_FD_TX, "ALPACA_FD_TX") = None;
    *lock_or_recover(&BLE_LX200_SESSION, "BLE_LX200_SESSION") = None;
    *lock_or_recover(&LX200_CONTROLLER, "LX200_CONTROLLER") = None;
    if let Some(ch) = lock_or_recover(&BLE_EFINDER_CHANNEL, "BLE_EFINDER_CHANNEL").take() {
        ch.close();
    }

    // Join engine thread so hardware release completes before USB teardown.
    if let Some(handle) = lock_or_recover(&MAIN_ENGINE_THREAD, "MAIN_ENGINE_THREAD").take() {
        let _ = handle.join();
    }

    if let Some(handle) = mount_handle {
        let rem = deadline.saturating_duration_since(Instant::now());
        if !handle.wait_until_exited(rem) {
            warn!("Mount controller did not finish exiting within shutdown grace");
        }
    }
}

fn prepare_engine_restart(lifecycle: &MutexGuard<'_, ()>) -> OneshotReceiver<()> {
    stop_engine_locked(lifecycle);
    let (tx, rx) = oneshot_channel();
    *lock_or_recover(&ENGINE_STOP_TX, "ENGINE_STOP_TX") = Some(tx);
    rx
}

fn clear_jni_exception(env: &mut JNIEnv) -> bool {
    if let Ok(true) = env.exception_check() {
        let _ = env.exception_clear();
        true
    } else {
        false
    }
}

fn jni_io_err(env: &mut JNIEnv, ctx: &str, err: JniError) -> IoError {
    clear_jni_exception(env);
    IoError::other(format!("{}: {:?}", ctx, err))
}

/// Resolves `host` via Android's physical (non-VPN) Wi-Fi / Ethernet networks.
/// Returns `Ok(None)` when no physical LAN network is active, or `Ok(Some(targets))`
/// where each entry is `(net_handle, ip)`.
fn resolve_android_wifi_targets(
    bridge: &AndroidJniBridge,
    host: &str,
) -> IoResult<Option<Vec<(i64, IpAddr)>>> {
    let mut env = bridge
        .jvm
        .attach_current_thread()
        .map_err(|e| IoError::other(format!("JVM attach failed: {:?}", e)))?;
    let jhost = env
        .new_string(host)
        .map_err(|e| jni_io_err(&mut env, "JNI string alloc failed", e))?;
    let cls = <&JClass>::from(bridge.olive_engine_class.as_obj());
    let res = env.call_static_method(
        cls,
        "resolveWifiTargets",
        "(Ljava/lang/String;)[Ljava/lang/String;",
        &[(&jhost).into()],
    );
    if clear_jni_exception(&mut env) {
        return Err(IoError::other("Java exception in resolveWifiTargets"));
    }
    let arr_obj = res
        .and_then(|v| v.l())
        .map_err(|e| jni_io_err(&mut env, "resolveWifiTargets call failed", e))?;
    if arr_obj.is_null() {
        return Ok(None);
    }
    let arr = JObjectArray::from(arr_obj);
    let len = env
        .get_array_length(&arr)
        .map_err(|e| jni_io_err(&mut env, "get_array_length failed", e))?;
    let mut targets = Vec::with_capacity(len.max(0) as usize);
    for i in 0..len {
        let elem = env
            .get_object_array_element(&arr, i)
            .map_err(|e| jni_io_err(&mut env, "get_object_array_element failed", e))?;
        if elem.is_null() {
            continue;
        }
        let jstr = JString::from(elem);
        match env.get_string(&jstr) {
            Ok(raw) => {
                let entry: String = raw.into();
                if let Some((handle_str, ip_str)) = entry.split_once('|')
                    && let (Ok(net_handle), Ok(ip)) =
                        (handle_str.parse::<i64>(), ip_str.parse::<IpAddr>())
                {
                    targets.push((net_handle, ip));
                }
            }
            Err(_) => {
                clear_jni_exception(&mut env);
            }
        }
    }
    Ok(Some(targets))
}

fn bind_android_fd_to_wifi(bridge: &AndroidJniBridge, net_handle: i64, fd: i32) -> IoResult<bool> {
    let mut env = bridge
        .jvm
        .attach_current_thread()
        .map_err(|e| IoError::other(format!("JVM attach failed: {:?}", e)))?;
    let cls = <&JClass>::from(bridge.olive_engine_class.as_obj());
    let res = env.call_static_method(
        cls,
        "bindFdToWifiNetwork",
        "(JI)Z",
        &[(net_handle as jlong).into(), (fd as jint).into()],
    );
    if clear_jni_exception(&mut env) {
        return Err(IoError::other("Java exception in bindFdToWifiNetwork"));
    }
    res.and_then(|v| v.z())
        .map_err(|e| jni_io_err(&mut env, "bindFdToWifiNetwork call failed", e))
}

const MAX_ANDROID_LAN_TARGETS: usize = MAX_RESOLVE_ADDRS * 2;

fn connect_android_wifi_socket<T>(
    host: &str,
    port: u16,
    ty: Type,
    proto: Protocol,
    cancel: &MountCancel,
    fallback: impl FnOnce(&str, u16) -> IoResult<T>,
    finish: impl Fn(Socket, SocketAddr) -> IoResult<T>,
) -> IoResult<T> {
    if cancel.is_cancelled() {
        return Err(cancelled_err());
    }
    if host.eq_ignore_ascii_case("localhost")
        || host.parse::<IpAddr>().is_ok_and(|ip| ip.is_loopback())
    {
        return fallback(host, port);
    }
    let Some(bridge) = ANDROID_JNI.get() else {
        return fallback(host, port);
    };
    let Some(targets) = resolve_android_wifi_targets(bridge, host)? else {
        return Err(IoError::new(
            IoErrorKind::NetworkUnreachable,
            "Wi-Fi network unavailable for mount connection",
        ));
    };
    if targets.is_empty() {
        return Err(IoError::new(
            IoErrorKind::AddrNotAvailable,
            format!("Unable to resolve {} on active Wi-Fi network", host),
        ));
    }

    let mut last_err = None;
    for (net_handle, ip) in targets.into_iter().take(MAX_ANDROID_LAN_TARGETS) {
        if cancel.is_cancelled() {
            return Err(cancelled_err());
        }
        let sock_addr = SocketAddr::new(ip, port);
        let attempt = (|| -> IoResult<T> {
            let sock = Socket::new(Domain::for_address(sock_addr), ty, Some(proto))?;
            if !ip.is_loopback()
                && net_handle != 0
                && !bind_android_fd_to_wifi(bridge, net_handle, sock.as_raw_fd())?
            {
                return Err(IoError::new(
                    IoErrorKind::NetworkUnreachable,
                    "Wi-Fi network unavailable while binding mount socket",
                ));
            }
            finish(sock, sock_addr)
        })();
        match attempt {
            Ok(val) => return Ok(val),
            Err(e) => {
                if cancel.is_cancelled() {
                    return Err(e);
                }
                last_err = Some(e);
            }
        }
    }
    Err(last_err.unwrap_or_else(|| {
        IoError::new(IoErrorKind::ConnectionRefused, "Wi-Fi mount connect failed")
    }))
}

fn build_android_wifi_connector_with_timeout(timeout: Duration) -> TcpConnector {
    Arc::new(
        move |host: &str, port: u16, cancel: &MountCancel| -> IoResult<TcpStream> {
            connect_android_wifi_socket(
                host,
                port,
                Type::STREAM,
                Protocol::TCP,
                cancel,
                |h, p| connect_tcp_with_timeout(h, p, timeout, cancel),
                |sock, sock_addr| {
                    connect_socket_cancellable(&sock, sock_addr, timeout, cancel)?;
                    Ok(TcpStream::from(sock))
                },
            )
        },
    )
}

fn build_android_wifi_connector() -> TcpConnector {
    build_android_wifi_connector_with_timeout(MOUNT_CONNECT_TIMEOUT)
}

fn build_android_wifi_udp_connector() -> UdpConnector {
    Arc::new(|host: &str, port: u16| -> IoResult<UdpSocket> {
        let no_cancel = MountCancel::never();
        connect_android_wifi_socket(
            host,
            port,
            Type::DGRAM,
            Protocol::UDP,
            &no_cancel,
            connect_udp_default,
            bind_and_connect_udp,
        )
    })
}

struct AndroidUsbTransport {
    handle: jint,
    rx_buf: VecDeque<u8>,
    write_timeout: Duration,
    needs_hw_drain: bool,
}

fn with_jni_frame<T>(f: impl FnOnce(&mut JNIEnv, &JClass) -> Result<T, JniError>) -> IoResult<T> {
    let bridge = ANDROID_JNI
        .get()
        .ok_or_else(|| IoError::other("Android JNI bridge not initialized"))?;
    let mut env = bridge
        .jvm
        .attach_current_thread()
        .map_err(|e| IoError::other(format!("JVM attach failed: {:?}", e)))?;
    let cls = <&JClass>::from(bridge.olive_engine_class.as_obj());
    // Clear any pending Java exception before `PopLocalFrame` to satisfy ART `CheckJNI`,
    // and again after `with_local_frame` in case `PushLocalFrame` itself failed.
    let inner = env.with_local_frame(8, |env| {
        let res = f(env, cls);
        let had_exc = clear_jni_exception(env);
        Ok::<_, JniError>((res, had_exc))
    });
    clear_jni_exception(&mut env);
    match inner {
        Ok((Ok(val), false)) => Ok(val),
        Ok((_, true)) => Err(IoError::other("Java exception in USB serial JNI call")),
        Ok((Err(e), false)) | Err(e) => {
            Err(IoError::other(format!("USB serial JNI error: {:?}", e)))
        }
    }
}

impl AndroidUsbTransport {
    fn open(vid_pid: &str, baud: u32, cancel: &MountCancel) -> IoResult<Self> {
        if cancel.is_cancelled() {
            return Err(cancelled_err());
        }
        let handle = with_jni_frame(|env, cls| {
            let jdev = env.new_string(vid_pid)?;
            env.call_static_method(
                cls,
                "usbSerialOpen",
                "(Ljava/lang/String;I)I",
                &[(&jdev).into(), (baud as jint).into()],
            )?
            .i()
        })?;
        if handle <= 0 {
            return Err(IoError::new(
                IoErrorKind::NotConnected,
                format!("Unable to open USB serial adapter {} @ {}", vid_pid, baud),
            ));
        }
        Ok(Self {
            handle,
            rx_buf: VecDeque::with_capacity(256),
            write_timeout: MOUNT_CONNECT_TIMEOUT,
            needs_hw_drain: false,
        })
    }

    fn read_usb_chunk(&self, timeout_ms: jint) -> IoResult<Option<Vec<u8>>> {
        with_jni_frame(|env, cls| {
            let obj = env
                .call_static_method(
                    cls,
                    "usbSerialRead",
                    "(II)[B",
                    &[self.handle.into(), timeout_ms.max(1).into()],
                )?
                .l()?;
            if obj.is_null() {
                return Ok(None);
            }
            Ok(Some(env.convert_byte_array(&JByteArray::from(obj))?))
        })
    }
}

impl Drop for AndroidUsbTransport {
    fn drop(&mut self) {
        let _ = with_jni_frame(|env, cls| {
            env.call_static_method(cls, "usbSerialClose", "(I)V", &[self.handle.into()])
                .map(|_| ())
        });
    }
}

impl ByteTransport for AndroidUsbTransport {
    fn write_all(&mut self, buf: &[u8]) -> IoResult<()> {
        let timeout_ms = self.write_timeout.as_millis().clamp(1, i32::MAX as u128) as jint;
        let ok = with_jni_frame(|env, cls| {
            let jdata = env.byte_array_from_slice(buf)?;
            env.call_static_method(
                cls,
                "usbSerialWrite",
                "(I[BI)Z",
                &[self.handle.into(), (&jdata).into(), timeout_ms.into()],
            )?
            .z()
        })?;
        if ok {
            Ok(())
        } else {
            Err(IoError::new(
                IoErrorKind::BrokenPipe,
                "USB serial write failed",
            ))
        }
    }

    fn read_timeout(&mut self, buf: &mut [u8], timeout: Duration) -> IoResult<usize> {
        if !self.rx_buf.is_empty() {
            let n = buf.len().min(self.rx_buf.len());
            for slot in &mut buf[..n] {
                *slot = self.rx_buf.pop_front().unwrap();
            }
            return Ok(n);
        }
        let timeout_ms = timeout.as_millis().clamp(1, i32::MAX as u128) as jint;
        let Some(chunk) = self.read_usb_chunk(timeout_ms)? else {
            return Ok(0);
        };
        if chunk.is_empty() {
            self.needs_hw_drain = true;
            return Err(IoError::new(
                IoErrorKind::TimedOut,
                "USB serial read timed out",
            ));
        }
        self.needs_hw_drain = false;
        let n = buf.len().min(chunk.len());
        buf[..n].copy_from_slice(&chunk[..n]);
        self.rx_buf.extend(&chunk[n..]);
        Ok(n)
    }

    fn drain_rx(&mut self) -> IoResult<()> {
        self.rx_buf.clear();
        if self.needs_hw_drain {
            self.needs_hw_drain = false;
            for _ in 0..4 {
                match self.read_usb_chunk(20)? {
                    None => {
                        return Err(IoError::new(
                            IoErrorKind::UnexpectedEof,
                            "USB serial adapter detached",
                        ));
                    }
                    Some(chunk) if chunk.is_empty() => break,
                    Some(_) => continue,
                }
            }
        }
        Ok(())
    }

    fn set_write_timeout(&mut self, timeout: Option<Duration>) -> IoResult<()> {
        if let Some(t) = timeout {
            self.write_timeout = t;
        }
        Ok(())
    }
}

fn build_android_usb_serial_connector() -> SerialConnector {
    Arc::new(
        |vid_pid: &str, baud: u32, cancel: &MountCancel| -> IoResult<Box<dyn ByteTransport>> {
            Ok(Box::new(AndroidUsbTransport::open(vid_pid, baud, cancel)?))
        },
    )
}

fn init_engine_state(
    latitude: f64,
    longitude: f64,
) -> Arc<RwLock<olive_engine::engine::EngineStateData>> {
    let mut initial_state = olive_engine::engine::EngineStateData::default();
    if (-90.0..=90.0).contains(&latitude) && (-180.0..=180.0).contains(&longitude) {
        initial_state.client_latitude = Some(latitude);
        initial_state.client_longitude = Some(longitude);
    }
    let engine_state = Arc::new(RwLock::new(initial_state));
    *lock_or_recover(&crate::ENGINE_STATE, "ENGINE_STATE") = Some(engine_state.clone());
    engine_state
}

fn init_server_fd_receivers() -> olive_engine::engine::ServerFdReceivers {
    let (lx200_tx, lx200_rx) = mpsc_channel::<OwnedFd>(16);
    let (alpaca_tx, alpaca_rx) = mpsc_channel::<OwnedFd>(16);
    *lock_or_recover(&LX200_FD_TX, "LX200_FD_TX") = Some(lx200_tx);
    *lock_or_recover(&ALPACA_FD_TX, "ALPACA_FD_TX") = Some(alpaca_tx);
    olive_engine::engine::ServerFdReceivers {
        lx200: lx200_rx,
        alpaca: alpaca_rx,
    }
}

fn attach_mount_handle(mount_handle: Arc<MountHandle>) {
    mount_handle.set_tcp_connector(Some(build_android_wifi_connector()));
    mount_handle.set_udp_connector(Some(build_android_wifi_udp_connector()));
    mount_handle.set_serial_connector(Some(build_android_usb_serial_connector()));
    let old_mount = lock_or_recover(&MOUNT_HANDLE, "MOUNT_HANDLE").replace(mount_handle);
    if let Some(old) = old_mount {
        old.shutdown();
    }
}

fn finish_engine_startup(
    env: &mut JNIEnv,
    lifecycle: &MutexGuard<'_, ()>,
    ready_rx: mpsc::Receiver<Result<(), String>>,
    new_thread: JoinHandle<()>,
) {
    match ready_rx.recv() {
        Ok(Ok(())) => {
            *lock_or_recover(&MAIN_ENGINE_THREAD, "MAIN_ENGINE_THREAD") = Some(new_thread);
        }
        Ok(Err(msg)) => {
            let _ = new_thread.join();
            stop_engine_locked(lifecycle);
            throw_runtime_exception(env, &msg);
        }
        Err(e) => {
            let _ = new_thread.join();
            stop_engine_locked(lifecycle);
            throw_runtime_exception(
                env,
                &format!("Engine startup channel closed unexpectedly: {}", e),
            );
        }
    }
}

fn jstring_to_string(env: &mut JNIEnv, value: &JString, name: &str) -> Result<String, String> {
    env.get_string(value)
        .map(|s| s.into())
        .map_err(|e| format!("Failed to read JNI string '{}': {:?}", name, e))
}

fn new_java_string(env: &JNIEnv, value: &str) -> jstring {
    match env.new_string(value) {
        Ok(s) => s.into_raw(),
        Err(e) => {
            error!("Failed to create Java string: {:?}", e);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_initJni(
    mut env: JNIEnv,
    this_obj: JObject,
    files_dir: JString,
) {
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(LevelFilter::Info)
            .with_tag("OliveRust"),
    );

    std::panic::set_hook(Box::new(|panic_info| {
        error!("RUST PANIC: {}", panic_info);
    }));

    if ANDROID_JNI.get().is_none() {
        let bridge_res = (|| -> Result<AndroidJniBridge, JniError> {
            let jvm = env.get_java_vm()?;
            // `OliveEngine.initJni` is an instance method on Kotlin `object OliveEngine` (not `@JvmStatic`),
            // so `this_obj` is `OliveEngine.INSTANCE` and `get_object_class` yields `OliveEngine.class`.
            let cls = env.get_object_class(&this_obj)?;
            let olive_engine_class = env.new_global_ref(&cls)?;
            Ok(AndroidJniBridge {
                jvm,
                olive_engine_class,
            })
        })();
        match bridge_res {
            Ok(bridge) => {
                let _ = ANDROID_JNI.set(bridge);
            }
            Err(e) => {
                clear_jni_exception(&mut env);
                warn!("Failed to cache AndroidJniBridge in initJni: {:?}", e);
            }
        }
    }

    if let Ok(dir) = env.get_string(&files_dir) {
        if let Ok(dir_str) = dir.to_str() {
            if let Err(e) = std::env::set_current_dir(dir_str) {
                error!("Failed to set current directory to {}: {}", dir_str, e);
            } else {
                info!("Successfully set current directory to {}", dir_str);
            }
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_startNativeCameraEngine(
    mut env: JNIEnv,
    _class: JClass,
    motion_sensor_mode: jint,
    sensor_mode: JString,
    internal_camera_id: JString,
    downsample_mode: jint,
    latitude: jdouble,
    longitude: jdouble,
    settings_manager: JObject,
    auto_mode: jboolean,
    initial_zoom: jfloat,
) {
    let storage = match build_jni_storage(&env, &settings_manager) {
        Ok(s) => Some(s),
        Err(e) => {
            throw_runtime_exception(&mut env, &e);
            return;
        }
    };

    let motion_sensor_mode = motion_sensor_mode as i32;
    let internal_camera_id_str =
        match jstring_to_string(&mut env, &internal_camera_id, "internal_camera_id") {
            Ok(s) => s,
            Err(e) => {
                throw_runtime_exception(&mut env, &e);
                return;
            }
        };
    let sensor_mode_str = match jstring_to_string(&mut env, &sensor_mode, "sensor_mode") {
        Ok(s) => s,
        Err(e) => {
            throw_runtime_exception(&mut env, &e);
            return;
        }
    };

    let rt_handle = match get_or_init_runtime_handle(&RUNTIME, "engine") {
        Ok(h) => h,
        Err(e) => {
            throw_runtime_exception(&mut env, &e);
            return;
        }
    };

    let lifecycle = lock_or_recover(&ENGINE_LIFECYCLE_LOCK, "ENGINE_LIFECYCLE_LOCK");
    let rx = prepare_engine_restart(&lifecycle);
    let (ready_tx, ready_rx) = mpsc::channel::<Result<(), String>>();

    let new_thread = thread::spawn(move || {
        rt_handle.block_on(async {
            use crate::android_camera::AndroidCamera;
            use olive_engine::CameraTrait;
            use olive_engine::control_server;
            use olive_engine::engine::{Engine, EngineConfig};

            let camera: Arc<dyn CameraTrait> = if internal_camera_id_str == "demo" {
                use olive_engine::dummy_camera::DummyCamera;
                AndroidCamera::clear_supported_hot_pixel_modes();
                let mut cam = DummyCamera::new();
                if let Err(e) = cam.start_capture() {
                    let msg = format!("Failed to start demo camera: {}", e);
                    error!("{}", msg);
                    let _ = ready_tx.send(Err(msg));
                    return;
                }
                Arc::new(cam)
            } else {
                let mut cam = match AndroidCamera::new(
                    Some(internal_camera_id_str.clone()),
                    Some(sensor_mode_str.clone()),
                    Some(initial_zoom.max(1.0)),
                ) {
                    Ok(c) => c,
                    Err(e) => {
                        let msg = format!("Failed to initialize Android camera: {}", e);
                        error!("{}", msg);
                        let _ = ready_tx.send(Err(msg));
                        return;
                    }
                };
                if let Err(e) = cam.start_capture() {
                    let msg = format!("Failed to start Android camera: {}", e);
                    error!("{}", msg);
                    let _ = ready_tx.send(Err(msg));
                    return;
                }
                Arc::new(cam)
            };
            *lock_or_recover(&CAMERA, "CAMERA") = Some(camera.clone());

            let config = EngineConfig {
                gain: None,
                target_centroids: 20,
                database_path: "default_database.npz".to_string(),
                isp: false,
                bg_mode: olive_engine::engine::BgMode::Block,
                extractor_type: olive_engine::engine::Extractor::default(),
                crop: None,
                downsample: downsample_mode as u8,
                auto_mode: auto_mode != 0 && internal_camera_id_str != "demo",
                is_adaptive_camera: internal_camera_id_str != "demo",
                noise_filter: true,
                min_noise_floor: 0.0,
                initial_fov: camera.get_config().and_then(|c| c.initial_fov),
                use_observer_location: internal_camera_id_str != "demo",
            };
            let client_connected = Arc::new(AtomicBool::new(false));

            let engine_state = init_engine_state(latitude, longitude);
            let server_camera = camera.clone();
            let server_client_connected = client_connected.clone();
            let server_engine_state = engine_state.clone();

            let server_handle = tokio::spawn(async move {
                control_server::start_server(
                    server_camera,
                    server_client_connected,
                    server_engine_state,
                )
                .await;
            });

            use crate::android_imu::AndroidImu;

            let imu_type = if motion_sensor_mode != 0 {
                let mut imu_dev = AndroidImu::new(motion_sensor_mode);
                if imu_dev.init().is_ok() {
                    Some(olive_solve::ImuType::Custom(Box::new(imu_dev)))
                } else {
                    None
                }
            } else {
                None
            };

            let telescope_rt_handle =
                match get_or_init_runtime_handle(&TELESCOPE_RUNTIME, "telescope") {
                    Ok(h) => h,
                    Err(e) => {
                        server_handle.abort();
                        let _ = server_handle.await;
                        let _ = ready_tx.send(Err(e));
                        return;
                    }
                };

            let fd_receivers = init_server_fd_receivers();

            let mut engine = Engine::new(
                camera,
                config,
                client_connected,
                engine_state,
                imu_type,
                Some(telescope_rt_handle),
                storage,
                Some(fd_receivers),
            )
            .await;

            if latitude >= -90.0 && latitude <= 90.0 && longitude >= -180.0 && longitude <= 180.0 {
                engine
                    .fused_solver
                    .set_observer_location(latitude, longitude);
            }

            let _ = engine.fused_solver.start_imu();
            attach_mount_handle(engine.mount_handle());
            *lock_or_recover(&LX200_CONTROLLER, "LX200_CONTROLLER") =
                Some(engine.lx200_controller());
            let is_running_clone = engine.is_running.clone();
            *lock_or_recover(&ENGINE_IS_RUNNING, "ENGINE_IS_RUNNING") =
                Some(is_running_clone.clone());
            // Take ownership of telescope/Alpaca server handles for shutdown
            let telescope_handle = engine.telescope_server_handle.take();
            let alpaca_handle = engine.alpaca_server_handle.take();

            // Run engine in a separate thread since it might block
            let engine_thread = thread::spawn(move || {
                let handles = engine.start();
                let _ = handles.0.join();
                let _ = handles.1.join();
            });

            let _ = ready_tx.send(Ok(()));

            let _ = rx.await;
            is_running_clone.store(false, Ordering::Relaxed);
            server_handle.abort();
            let _ = server_handle.await;

            if let Some(handle) = telescope_handle {
                handle.abort();
                let _ = handle.await;
            }
            if let Some(handle) = alpaca_handle {
                handle.abort();
                let _ = handle.await;
            }

            let _ = engine_thread.join();
        });
    });

    finish_engine_startup(&mut env, &lifecycle, ready_rx, new_thread);
}

fn start_external_finder_jni(
    env: &mut JNIEnv,
    default_label: String,
    latitude: f64,
    longitude: f64,
    ble_channel: Option<Arc<olive_engine::efinder::BleByteChannel>>,
    connector: olive_engine::efinder::EfinderConnector,
) {
    let rt_handle = match get_or_init_runtime_handle(&RUNTIME, "engine") {
        Ok(h) => h,
        Err(e) => {
            throw_runtime_exception(env, &e);
            return;
        }
    };

    let lifecycle = lock_or_recover(&ENGINE_LIFECYCLE_LOCK, "ENGINE_LIFECYCLE_LOCK");
    let rx = prepare_engine_restart(&lifecycle);
    if let Some(ch) = ble_channel {
        *lock_or_recover(&BLE_EFINDER_CHANNEL, "BLE_EFINDER_CHANNEL") = Some(ch);
    }
    let (ready_tx, ready_rx) = mpsc::channel::<Result<(), String>>();

    let new_thread = thread::spawn(move || {
        rt_handle.block_on(async move {
            let engine_state = init_engine_state(latitude, longitude);
            let telescope_rt_handle =
                match get_or_init_runtime_handle(&TELESCOPE_RUNTIME, "telescope") {
                    Ok(h) => h,
                    Err(e) => {
                        let _ = ready_tx.send(Err(e));
                        return;
                    }
                };
            let fd_receivers = init_server_fd_receivers();
            let mut session = olive_engine::efinder::start_external_finder(
                default_label,
                connector,
                engine_state,
                Some(telescope_rt_handle),
                Some(fd_receivers),
            )
            .await;

            attach_mount_handle(session.mount_handle.clone());
            *lock_or_recover(&ENGINE_IS_RUNNING, "ENGINE_IS_RUNNING") =
                Some(session.is_running.clone());

            let _ = ready_tx.send(Ok(()));
            let _ = rx.await;
            session.shutdown_async().await;
        });
    });

    finish_engine_startup(env, &lifecycle, ready_rx, new_thread);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_startExternalFinderEngine(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    port: jint,
    latitude: jdouble,
    longitude: jdouble,
) {
    let host_str = match jstring_to_string(&mut env, &host, "host") {
        Ok(s) => {
            let trimmed = s.trim().to_string();
            if trimmed.is_empty() {
                throw_runtime_exception(&mut env, "Invalid external e-finder host");
                return;
            }
            trimmed
        }
        Err(e) => {
            throw_runtime_exception(&mut env, &e);
            return;
        }
    };
    let port_u16 = match u16::try_from(port) {
        Ok(p) if p > 0 => p,
        _ => {
            throw_runtime_exception(&mut env, "Invalid external e-finder port");
            return;
        }
    };
    let default_label = format!("{}:{}", host_str, port_u16);
    let connector = olive_engine::efinder::tcp_efinder_connector(
        host_str,
        port_u16,
        Some(build_android_wifi_connector_with_timeout(
            olive_engine::efinder::EFINDER_TIMEOUT,
        )),
    );
    start_external_finder_jni(
        &mut env,
        default_label,
        latitude,
        longitude,
        None,
        connector,
    );
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_startExternalFinderBleEngine(
    mut env: JNIEnv,
    _class: JClass,
    display_name: JString,
    latitude: jdouble,
    longitude: jdouble,
) {
    let default_label = match jstring_to_string(&mut env, &display_name, "displayName") {
        Ok(s) => {
            let trimmed = s.trim().to_string();
            if trimmed.is_empty() {
                "Bluetooth".to_string()
            } else {
                trimmed
            }
        }
        Err(e) => {
            throw_runtime_exception(&mut env, &e);
            return;
        }
    };
    let channel = Arc::new(olive_engine::efinder::BleByteChannel::new());
    let connector = olive_engine::efinder::ble_efinder_connector(channel.clone());
    start_external_finder_jni(
        &mut env,
        default_label,
        latitude,
        longitude,
        Some(channel),
        connector,
    );
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_openBleLx200Session(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    let ctrl = lock_or_recover(&LX200_CONTROLLER, "LX200_CONTROLLER").clone();
    let Some(ctrl) = ctrl else {
        return 0;
    };
    *lock_or_recover(&BLE_LX200_SESSION, "BLE_LX200_SESSION") =
        Some(olive_engine::telescope_server::Lx200ByteSession::new(ctrl));
    1
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_feedBleLx200Session(
    env: JNIEnv,
    _class: JClass,
    data: JByteArray,
) -> jbyteArray {
    let bytes = match env.convert_byte_array(&data) {
        Ok(b) => b,
        Err(_) => return std::ptr::null_mut(),
    };
    let reply = {
        let mut guard = lock_or_recover(&BLE_LX200_SESSION, "BLE_LX200_SESSION");
        let Some(sess) = guard.as_mut() else {
            return std::ptr::null_mut();
        };
        match sess.feed(&bytes) {
            Some(r) => r,
            None => {
                *guard = None;
                return std::ptr::null_mut();
            }
        }
    };
    match env.byte_array_from_slice(&reply) {
        Ok(arr) => arr.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_closeBleLx200Session(
    _env: JNIEnv,
    _class: JClass,
) {
    *lock_or_recover(&BLE_LX200_SESSION, "BLE_LX200_SESSION") = None;
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_notifyBleEfinderConnected(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Some(ch) = lock_or_recover(&BLE_EFINDER_CHANNEL, "BLE_EFINDER_CHANNEL").as_ref() {
        ch.mark_connected();
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_pushBleEfinderRx(
    env: JNIEnv,
    _class: JClass,
    data: JByteArray,
) {
    if let Ok(bytes) = env.convert_byte_array(&data) {
        if let Some(ch) = lock_or_recover(&BLE_EFINDER_CHANNEL, "BLE_EFINDER_CHANNEL").as_ref() {
            ch.push_rx(&bytes);
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_popBleEfinderTx(
    env: JNIEnv,
    _class: JClass,
    max_bytes: jint,
) -> jbyteArray {
    let ch = lock_or_recover(&BLE_EFINDER_CHANNEL, "BLE_EFINDER_CHANNEL").clone();
    let Some(ch) = ch else {
        return std::ptr::null_mut();
    };
    let Some(chunk) = ch.pop_tx(max_bytes.max(1) as usize) else {
        return std::ptr::null_mut();
    };
    match env.byte_array_from_slice(&chunk) {
        Ok(arr) => arr.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_notifyBleEfinderDisconnected(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Some(ch) = lock_or_recover(&BLE_EFINDER_CHANNEL, "BLE_EFINDER_CHANNEL").as_ref() {
        ch.close();
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_nativeStopEngine(
    _env: JNIEnv,
    _class: JClass,
) {
    let lifecycle = lock_or_recover(&ENGINE_LIFECYCLE_LOCK, "ENGINE_LIFECYCLE_LOCK");
    stop_engine_locked(&lifecycle);
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setNativeCameraExposure(
    _env: JNIEnv,
    _class: JClass,
    exposure_us: jint,
) {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.set_exposure(exposure_us);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_updateUvcStacking(
    _env: JNIEnv,
    _class: JClass,
    stack_count: jint,
) {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.set_stack_count(stack_count as usize);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setNativeCameraGain(
    _env: JNIEnv,
    _class: JClass,
    gain: jfloat,
) {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.set_gain(gain);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setNativeCameraFocus(
    _env: JNIEnv,
    _class: JClass,
    distance: jfloat,
) {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.set_focus(distance);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setNativeCameraNoiseReduction(
    _env: JNIEnv,
    _class: JClass,
    mode: jint,
) {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.set_noise_reduction(mode as u8);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getNativeCameraBrightnessRange<'local>(
    env: JNIEnv<'local>,
    _class: JClass,
) -> jintArray {
    let result = if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.get_brightness_range()
    } else {
        None
    };

    if let Some((min, max, current)) = result {
        match env.new_int_array(3) {
            Ok(arr) => {
                if let Err(e) = env.set_int_array_region(&arr, 0, &[min, max, current]) {
                    error!("Failed to fill brightness range array: {:?}", e);
                    return std::ptr::null_mut();
                }
                arr.into_raw()
            }
            Err(e) => {
                error!("Failed to allocate brightness range array: {:?}", e);
                std::ptr::null_mut()
            }
        }
    } else {
        std::ptr::null_mut()
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setNativeCameraBrightness(
    _env: JNIEnv,
    _class: JClass,
    brightness: jint,
) {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.set_brightness(brightness);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setNativeCameraZoomRatio(
    _env: JNIEnv,
    _class: JClass,
    zoom: jfloat,
) {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.set_zoom(zoom);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getNativeCameraGainRange(
    env: JNIEnv,
    _class: JClass,
) -> jfloatArray {
    let (min, max, default_val) = if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.get_gain_range()
    } else {
        (100.0, 3200.0, 3200.0)
    };

    match env.new_float_array(3) {
        Ok(array) => {
            if let Err(e) = env.set_float_array_region(&array, 0, &[min, max, default_val]) {
                error!("Failed to fill gain range array: {:?}", e);
                return std::ptr::null_mut();
            }
            array.into_raw()
        }
        Err(e) => {
            error!("Failed to allocate gain range array: {:?}", e);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getNativeCameraGain(
    _env: JNIEnv,
    _class: JClass,
) -> jfloat {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.get_gain()
    } else {
        100.0
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getNativeCameraExposure(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.get_exposure()
    } else {
        500_000
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getLatestFrameInto(
    env: JNIEnv,
    _class: JClass,
    buffer: JByteBuffer,
    last_timestamp_ms: jlong,
) -> jlong {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        if let Some(img) = cam.get_last_capture() {
            let img_ts_ms = img
                .timestamp
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap_or_default()
                .as_millis() as i64;

            if img_ts_ms <= last_timestamp_ms {
                return img_ts_ms; // No new frame
            }

            let width = img.width as usize;
            let height = img.height as usize;
            let data = &img.data;

            // Wire layout: 8-byte LE header (width, height) + 4 bytes/pixel RGBA_8888
            // (matches Android Bitmap.Config.ARGB_8888 copyPixelsFromBuffer byte order).
            let Some(pixel_count) = width.checked_mul(height) else {
                return 0;
            };
            let Some(req_len) = pixel_count
                .checked_mul(4)
                .and_then(|bytes| bytes.checked_add(8))
            else {
                return 0;
            };
            let pixels = &data[..pixel_count.min(data.len())];
            if let Ok(capacity) = env.get_direct_buffer_capacity(&buffer) {
                if capacity >= req_len {
                    if let Ok(buf_ptr) = env.get_direct_buffer_address(&buffer) {
                        // SAFETY: `buffer` is a valid direct ByteBuffer with `capacity >= req_len`
                        // bytes pinned for the duration of this JNI call.
                        let slice =
                            unsafe { std::slice::from_raw_parts_mut(buf_ptr as *mut u8, capacity) };
                        slice[0..4].copy_from_slice(&(width as u32).to_le_bytes());
                        slice[4..8].copy_from_slice(&(height as u32).to_le_bytes());

                        let mut dest_idx = 8;
                        for &gray in pixels {
                            slice[dest_idx] = gray; // R
                            slice[dest_idx + 1] = gray; // G
                            slice[dest_idx + 2] = gray; // B
                            slice[dest_idx + 3] = 255; // A
                            dest_idx += 4;
                        }
                        return img_ts_ms;
                    }
                } else {
                    let should_warn = {
                        let mut last = lock_or_recover(&LAST_BUFFER_WARN, "LAST_BUFFER_WARN");
                        let now = Instant::now();
                        let ready = last.map_or(true, |prev| {
                            now.saturating_duration_since(prev) >= Duration::from_secs(5)
                        });
                        if ready {
                            *last = Some(now);
                        }
                        ready
                    };
                    if should_warn {
                        warn!(
                            "Provided ByteBuffer is too small. Need {}, got {}",
                            req_len, capacity
                        );
                    }
                }
            }
        }
    }
    0
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setHfrEnabled(
    _env: JNIEnv,
    _class: JClass,
    enabled: jboolean,
) {
    if let Some(state_arc) = lock_or_recover(&ENGINE_STATE, "ENGINE_STATE").as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.hfr_enabled = enabled != 0;
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getAvailableInternalCameras(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    use crate::android_camera::AndroidCamera;
    let json_str = AndroidCamera::get_available_cameras();
    new_java_string(&env, &json_str)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getEngineStats(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let state_lock = lock_or_recover(&ENGINE_STATE, "ENGINE_STATE");
    let json_str = if let Some(state) = state_lock.as_ref() {
        if let Ok(guard) = state.read() {
            serde_json::to_string(&*guard).unwrap_or_else(|_| "{}".to_string())
        } else {
            "{}".to_string()
        }
    } else {
        "{}".to_string()
    };

    new_java_string(&env, &json_str)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setEngineSigma(
    _env: JNIEnv,
    _class: JClass,
    sigma: jfloat,
) {
    if let Some(engine_state_arc) = lock_or_recover(&ENGINE_STATE, "ENGINE_STATE").as_ref() {
        if let Ok(mut state) = engine_state_arc.write() {
            state.current_sigma = Some(sigma as f32);
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setEngineStrictMatch(
    _env: JNIEnv,
    _class: JClass,
    strict: jboolean,
) {
    if let Some(engine_state_arc) = lock_or_recover(&ENGINE_STATE, "ENGINE_STATE").as_ref() {
        if let Ok(mut state) = engine_state_arc.write() {
            state.strict_match = strict != 0;
        }
    }
}

/// Takes sole ownership of a detached POSIX socket fd from `OliveService` and forwards it to
/// `slot` (dropping/closing the fd immediately if negative, stopped, or channel-full).
fn forward_detached_fd(slot: &Mutex<Option<MpscSender<OwnedFd>>>, name: &str, fd: jint) {
    if fd < 0 {
        return;
    }
    // SAFETY: `OliveService` detached `fd` via `ParcelFileDescriptor.detachFd()`.
    let owned = unsafe { OwnedFd::from_raw_fd(fd) };
    if let Some(tx) = lock_or_recover(slot, name).as_ref() {
        let _ = tx.try_send(owned);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_handleLx200Connection(
    _env: JNIEnv,
    _class: JClass,
    fd: jint,
) {
    forward_detached_fd(&LX200_FD_TX, "LX200_FD_TX", fd);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_handleAlpacaConnection(
    _env: JNIEnv,
    _class: JClass,
    fd: jint,
) {
    forward_detached_fd(&ALPACA_FD_TX, "ALPACA_FD_TX", fd);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getNativeCameraBrightness(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.get_brightness().unwrap_or(0)
    } else {
        0
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getNativeCameraZoomRatio(
    _env: JNIEnv,
    _class: JClass,
) -> jfloat {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.get_zoom().unwrap_or(1.0)
    } else {
        1.0
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getNativeCameraFocus(
    _env: JNIEnv,
    _class: JClass,
) -> jfloat {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.get_focus().unwrap_or(0.0)
    } else {
        0.0
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getNativeCameraSupportedHotPixelModes<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jintArray {
    let modes = lock_or_recover(
        &crate::android_camera::SUPPORTED_HOT_PIXEL_MODES,
        "SUPPORTED_HOT_PIXEL_MODES",
    );
    let modes_i32: Vec<i32> = modes.iter().map(|&x| x as i32).collect();
    match env.new_int_array(modes_i32.len() as i32) {
        Ok(array) => {
            if !modes_i32.is_empty() {
                if let Err(e) = env.set_int_array_region(&array, 0, &modes_i32) {
                    error!("Failed to fill hot pixel modes array: {:?}", e);
                    return std::ptr::null_mut();
                }
            }
            array.into_raw()
        }
        Err(e) => {
            error!("Failed to allocate hot pixel modes array: {:?}", e);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setNativeCameraHotPixelMode(
    _env: JNIEnv,
    _class: JClass,
    mode: jint,
) {
    crate::android_camera::CURRENT_HOT_PIXEL_MODE.store(mode as u32, Ordering::Relaxed);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getNativeCameraHotPixelMode(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    crate::android_camera::CURRENT_HOT_PIXEL_MODE.load(Ordering::Relaxed) as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getPlanets(
    mut env: JNIEnv,
    _class: JClass,
    bsp_path: JString,
    time_ms: jlong,
    latitude: jdouble,
    longitude: jdouble,
) -> jstring {
    use chrono::TimeZone;
    use serde::Serialize;
    use starfield::jplephem::kernel::SpiceKernel;
    use starfield::time::Timescale;

    #[derive(Serialize)]
    struct PlanetObj {
        id: i32,
        #[serde(rename = "catalogLabel")]
        catalog_label: String,
        #[serde(rename = "catalogEntry")]
        catalog_entry: String,
        ra: f64,
        dec: f64,
        constellation: Option<String>,
        #[serde(rename = "objectType")]
        object_type: String,
        #[serde(rename = "broadCategory")]
        broad_category: String,
        magnitude: Option<f64>,
        #[serde(rename = "surfaceBrightness")]
        surface_brightness: Option<f64>,
        #[serde(rename = "angularSize")]
        angular_size: Option<String>,
        #[serde(rename = "commonName")]
        common_name: Option<String>,
        description: Option<String>,
        copyright: Option<String>,
        #[serde(rename = "distanceAu", skip_serializing_if = "Option::is_none")]
        distance_au: Option<f64>,
    }

    let bsp_path_str: String = env
        .get_string(&bsp_path)
        .map(|s| s.into())
        .unwrap_or_default();

    let result_json = std::panic::catch_unwind(|| {
        let mut kernel = SpiceKernel::open(&bsp_path_str).map_err(|e| e.to_string())?;
        let ts = Timescale::default();

        let dt = chrono::Utc
            .timestamp_millis_opt(time_ms)
            .single()
            .ok_or("Invalid time")?;
        use chrono::{Datelike, Timelike};
        let time = ts.utc((
            dt.year(),
            dt.month(),
            dt.day(),
            dt.hour(),
            dt.minute(),
            dt.second() as f64 + dt.nanosecond() as f64 / 1_000_000_000.0,
        ));
        let observer_loc = starfield::toposlib::WGS84.latlon(latitude, longitude, 0.0);
        let earth = observer_loc
            .at(&time, &mut kernel)
            .map_err(|e| e.to_string())?;

        let mut planets = vec![];
        let targets = [
            ("MERCURY BARYCENTER", "Mercury", 1),
            ("VENUS BARYCENTER", "Venus", 2),
            ("MOON", "Moon", 3),
            ("MARS BARYCENTER", "Mars", 4),
            ("JUPITER BARYCENTER", "Jupiter", 5),
            ("SATURN BARYCENTER", "Saturn", 6),
            ("URANUS BARYCENTER", "Uranus", 7),
            ("NEPTUNE BARYCENTER", "Neptune", 8),
            ("PLUTO BARYCENTER", "Pluto", 9),
        ];

        for (name, common_name, id) in targets {
            if let Ok(astrometric) = earth.observe(name, &mut kernel, &time) {
                let (ra_hours, dec_deg, dist_au) = astrometric.radec(None);

                planets.push(PlanetObj {
                    id,
                    catalog_label: "Planet".to_string(),
                    catalog_entry: common_name.to_string(),
                    ra: ra_hours * 15.0, // convert hours to degrees
                    dec: dec_deg,
                    constellation: None,
                    object_type: "Planet".to_string(),
                    broad_category: "planet".to_string(),
                    magnitude: starfield::magnitudelib::planetary_magnitude(&astrometric, &time)
                        .ok()
                        .filter(|m| m.is_finite()),
                    surface_brightness: None,
                    angular_size: None,
                    common_name: Some(common_name.to_string()),
                    description: Some(format!("The planet {}", common_name)),
                    copyright: None,
                    distance_au: dist_au.is_finite().then_some(dist_au),
                });
            }
        }

        Ok::<Vec<PlanetObj>, String>(planets)
    });

    let json_str = match result_json {
        Ok(Ok(planets)) => serde_json::to_string(&planets).unwrap_or_else(|_| "[]".to_string()),
        Ok(Err(e)) => {
            error!("Planet calculation error: {}", e);
            "[]".to_string()
        }
        Err(_) => {
            error!("Planet calculation panicked");
            "[]".to_string()
        }
    };

    new_java_string(&env, &json_str)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setGoToTarget(
    _env: JNIEnv,
    _class: JClass,
    ra: jdouble,
    dec: jdouble,
    epoch: jdouble,
    is_lunar: jboolean,
) {
    let lunar = is_lunar != 0;
    if let Some(state_arc) = lock_or_recover(&ENGINE_STATE, "ENGINE_STATE").as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.requested_target_ra = Some(ra as f64);
            state.requested_target_dec = Some(dec as f64);
            state.requested_target_epoch = Some(epoch as f64);
            state.requested_target_lunar = lunar;
            state.requested_target_clear = false;
            state.mount_clear_dispatched = false;
            info!(
                "Target slew requested via JNI (EngineState): RA={}, Dec={}, Epoch={}, lunar={}",
                ra, dec, epoch, lunar
            );
        }
    } else {
        warn!("setGoToTarget called but ENGINE_STATE is not initialized");
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_clearGoToTarget(
    _env: JNIEnv,
    _class: JClass,
) {
    let mount = lock_or_recover(&MOUNT_HANDLE, "MOUNT_HANDLE").clone();
    let Some(state_arc) = lock_or_recover(&ENGINE_STATE, "ENGINE_STATE").clone() else {
        if let Some(ref handle) = mount {
            handle.clear_target();
        }
        warn!("clearGoToTarget called but ENGINE_STATE is not initialized");
        return;
    };
    if let Ok(mut state) = state_arc.write() {
        state.requested_target_ra = None;
        state.requested_target_dec = None;
        state.requested_target_epoch = None;
        state.requested_target_lunar = false;
        state.set_target(None);
        state.requested_target_clear = true;
        // Dispatch under ENGINE_STATE write lock (matching t2's lock order) so ClearTarget's
        // seq strictly follows any GoTo that t2 dispatched before this clear.
        if let Some(ref handle) = mount {
            handle.clear_target();
        }
        state.mount_clear_dispatched = mount.is_some();
        info!("Target slew cleared via JNI");
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setAlignTargetPixel(
    _env: JNIEnv,
    _class: JClass,
    x: jdouble,
    y: jdouble,
) {
    if let Some(state_arc) = lock_or_recover(&ENGINE_STATE, "ENGINE_STATE").as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.pending_target_pixel_cmd = Some(olive_engine::engine::TargetPixelCommand::Set(
                x as f64, y as f64,
            ));
            info!("Align target pixel requested via JNI: ({}, {})", x, y);
        }
    } else {
        warn!("setAlignTargetPixel called but ENGINE_STATE is not initialized");
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_clearAlignTargetPixel(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Some(state_arc) = lock_or_recover(&ENGINE_STATE, "ENGINE_STATE").as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.pending_target_pixel_cmd = Some(olive_engine::engine::TargetPixelCommand::Clear);
            info!("Clear align target pixel requested via JNI");
        }
    } else {
        warn!("clearAlignTargetPixel called but ENGINE_STATE is not initialized");
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_syncTelescope(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Some(state_arc) = lock_or_recover(&ENGINE_STATE, "ENGINE_STATE").as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.requested_sync = true;
            info!("Sync telescope requested via JNI");
        }
    } else {
        warn!("syncTelescope called but ENGINE_STATE is not initialized");
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_syncTelescopeToTarget(
    _env: JNIEnv,
    _class: JClass,
    ra: jdouble,
    dec: jdouble,
) {
    if let Some(state_arc) = lock_or_recover(&ENGINE_STATE, "ENGINE_STATE").as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.requested_sync_coords = Some((ra as f64, dec as f64));
            state.requested_sync = true;
            info!(
                "Sync telescope to target ({}, {}) requested via JNI",
                ra, dec
            );
        }
    } else {
        warn!("syncTelescopeToTarget called but ENGINE_STATE is not initialized");
    }
}

/// Configures the Wi-Fi (`port > 0`) or USB-serial (`port == 0`, `host` = `"vid:pid"`) mount
/// (`protocol`: `"ioptron" | "skywatcher" | "celestron" | "lx200" | "alpaca"`).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_configureMount(
    mut env: JNIEnv,
    _class: JClass,
    protocol: JString,
    host: JString,
    port: jint,
) {
    let protocol_str = match jstring_to_string(&mut env, &protocol, "mount_protocol") {
        Ok(s) => s,
        Err(e) => {
            warn!("{}", e);
            return;
        }
    };
    let Some(parsed_protocol) = MountProtocol::parse(&protocol_str) else {
        warn!("Ignoring unknown mount protocol {:?}", protocol_str);
        return;
    };
    let host_str = match jstring_to_string(&mut env, &host, "mount_host") {
        Ok(s) => s.trim().to_string(),
        Err(e) => {
            warn!("{}", e);
            return;
        }
    };
    let cfg = match (host_str.is_empty(), port) {
        (false, 0) => MountConfig::serial(parsed_protocol, host_str, 0),
        (false, p) if u16::try_from(p).is_ok() => {
            MountConfig::new(parsed_protocol, host_str, p as u16)
        }
        _ => {
            warn!(
                "Ignoring invalid mount endpoint host={:?} port={}",
                host_str, port
            );
            return;
        }
    };
    let Some(mount) = lock_or_recover(&MOUNT_HANDLE, "MOUNT_HANDLE").clone() else {
        warn!("configureMount called but MOUNT_HANDLE is not initialized");
        return;
    };
    mount.configure(Some(cfg));
}

fn with_mount_handle(f: impl FnOnce(&MountHandle)) {
    let handle = lock_or_recover(&MOUNT_HANDLE, "MOUNT_HANDLE").clone();
    if let Some(ref mount) = handle {
        f(mount);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_disconnectMount(
    _env: JNIEnv,
    _class: JClass,
) {
    with_mount_handle(|m| m.configure(None));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_abortMountSlew(
    _env: JNIEnv,
    _class: JClass,
) {
    with_mount_handle(|m| m.abort());
}

/// Drives manual directional slewing (`axis*_dir` in `-1..=1`, `speed` in `1..=9`; `0` stops)
/// and renews the native dead-man watchdog while held.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_manualMountSlew(
    _env: JNIEnv,
    _class: JClass,
    axis1_dir: jint,
    axis2_dir: jint,
    speed: jint,
) {
    with_mount_handle(|m| {
        m.manual_slew(
            axis1_dir.clamp(-1, 1) as i8,
            axis2_dir.clamp(-1, 1) as i8,
            speed.clamp(0, MANUAL_SLEW_MAX_SPEED as jint) as u8,
        );
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_stopManualMountSlew(
    _env: JNIEnv,
    _class: JClass,
) {
    with_mount_handle(|m| m.stop_manual_slew());
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_setMountZeroPosition(
    _env: JNIEnv,
    _class: JClass,
) {
    with_mount_handle(|m| m.set_zero_position());
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_gotoMountZeroPosition(
    _env: JNIEnv,
    _class: JClass,
) {
    with_mount_handle(|m| m.goto_zero_position());
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_searchMountZeroPosition(
    _env: JNIEnv,
    _class: JClass,
) {
    with_mount_handle(|m| m.search_zero_position());
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getAsteroids(
    mut env: JNIEnv,
    _class: JClass,
    bsp_path: JString,
    time_ms: jlong,
    latitude: jdouble,
    longitude: jdouble,
    asteroids_json: JString,
) -> jstring {
    use chrono::TimeZone;
    use serde::{Deserialize, Serialize};
    use starfield::constants::{C_AUDAY, GM_SUN};
    use starfield::jplephem::kernel::SpiceKernel;
    use starfield::jplephem_ext::SpiceKernelExt;
    use starfield::positions::Position;
    use starfield::time::Timescale;

    #[derive(Deserialize)]
    struct AsteroidRecord {
        id: i32,
        catalog_id: Option<String>,
        common_name: Option<String>,
        h: f64,
        g: f64,
        epoch: f64,
        m: f64,
        peri: f64,
        node: f64,
        incl: f64,
        e: f64,
        a: f64,
    }

    #[derive(Serialize)]
    struct PlanetObj {
        id: i32,
        #[serde(rename = "catalogLabel")]
        catalog_label: String,
        #[serde(rename = "catalogEntry")]
        catalog_entry: String,
        ra: f64,
        dec: f64,
        constellation: Option<String>,
        #[serde(rename = "objectType")]
        object_type: String,
        #[serde(rename = "broadCategory")]
        broad_category: String,
        magnitude: Option<f64>,
        #[serde(rename = "surfaceBrightness")]
        surface_brightness: Option<f64>,
        #[serde(rename = "angularSize")]
        angular_size: Option<String>,
        #[serde(rename = "commonName")]
        common_name: Option<String>,
        description: Option<String>,
        copyright: Option<String>,
    }

    let bsp_path_str: String = env
        .get_string(&bsp_path)
        .map(|s| s.into())
        .unwrap_or_default();

    let json_str: String = env
        .get_string(&asteroids_json)
        .map(|s| s.into())
        .unwrap_or_default();

    let result_json = std::panic::catch_unwind(|| {
        let mut kernel = SpiceKernel::open(&bsp_path_str).map_err(|e| e.to_string())?;
        let ts = Timescale::default();

        let dt = chrono::Utc
            .timestamp_millis_opt(time_ms)
            .single()
            .ok_or("Invalid time")?;
        use chrono::{Datelike, Timelike};
        let time = ts.utc((
            dt.year(),
            dt.month(),
            dt.day(),
            dt.hour(),
            dt.minute(),
            dt.second() as f64 + dt.nanosecond() as f64 / 1_000_000_000.0,
        ));
        let observer_loc = starfield::toposlib::WGS84.latlon(latitude, longitude, 0.0);
        let earth = observer_loc
            .at(&time, &mut kernel)
            .map_err(|e| e.to_string())?;
        let sun = kernel.at("sun", &time).map_err(|e| e.to_string())?;

        let records: Vec<AsteroidRecord> = serde_json::from_str(&json_str).unwrap_or_default();
        let mut results = vec![];

        for rec in records {
            let orbit = starfield::keplerlib::mpcorb_orbit(
                rec.a,
                rec.e,
                rec.incl,
                rec.node,
                rec.peri,
                rec.m,
                &ts.tt_jd(rec.epoch, None),
                GM_SUN,
                rec.common_name.as_deref(),
            );

            let mut target_helio = orbit.at(&time);
            let mut target_bary_pos = target_helio.position + sun.position;
            let mut target_bary_vel = target_helio.velocity + sun.velocity;
            let mut distance_au = (target_bary_pos - earth.position).norm();
            let mut light_time0 = 0.0;

            for _ in 0..5 {
                let light_time = distance_au / C_AUDAY;
                let delta_t = light_time - light_time0;
                if delta_t.abs() < 1e-7 {
                    break;
                }
                let retarded_time = ts.tdb_jd(time.tdb() - light_time);
                target_helio = orbit.at(&retarded_time);
                let sun_ret = kernel
                    .at("sun", &retarded_time)
                    .unwrap_or_else(|_| sun.clone());
                target_bary_pos = target_helio.position + sun_ret.position;
                target_bary_vel = target_helio.velocity + sun_ret.velocity;
                distance_au = (target_bary_pos - earth.position).norm();
                light_time0 = light_time;
            }

            let vector = target_bary_pos - earth.position;
            let velocity = target_bary_vel - earth.velocity;

            let astrometric = Position::astrometric(vector, velocity, &earth, -1, light_time0);

            let (ra_hours, dec_deg, _) = astrometric.radec(None);

            // H-G magnitude
            let r_vec = -target_helio.position;
            let delta_vec = earth.position - target_bary_pos;
            let r = r_vec.norm();
            let delta = delta_vec.norm();
            let ph_ang = r_vec.angle(&delta_vec);
            let ta = (ph_ang / 2.0).tan();
            let phi1 = (-3.33 * ta.powf(0.63)).exp();
            let phi2 = (-1.87 * ta.powf(1.22)).exp();
            let mag = rec.h + 5.0 * (r * delta).log10()
                - 2.5 * ((1.0 - rec.g) * phi1 + rec.g * phi2).log10();

            results.push(PlanetObj {
                id: rec.id,
                catalog_label: "Asteroid".to_string(),
                catalog_entry: rec.catalog_id.unwrap_or_default(),
                ra: ra_hours * 15.0,
                dec: dec_deg,
                constellation: None,
                object_type: "Asteroid".to_string(),
                broad_category: "asteroid".to_string(),
                magnitude: Some(mag),
                surface_brightness: None,
                angular_size: None,
                common_name: rec.common_name.clone(),
                description: rec.common_name.map(|n| format!("The asteroid {}", n)),
                copyright: None,
            });
        }

        Ok::<Vec<PlanetObj>, String>(results)
    });

    let output = match result_json {
        Ok(Ok(planets)) => serde_json::to_string(&planets).unwrap_or_else(|_| "[]".to_string()),
        Ok(Err(e)) => {
            error!("Asteroids calculation error: {}", e);
            "[]".to_string()
        }
        Err(_) => {
            error!("Asteroids calculation panicked");
            "[]".to_string()
        }
    };

    new_java_string(&env, &output)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getComets(
    mut env: JNIEnv,
    _class: JClass,
    bsp_path: JString,
    time_ms: jlong,
    latitude: jdouble,
    longitude: jdouble,
    comets_json: JString,
) -> jstring {
    use chrono::TimeZone;
    use serde::{Deserialize, Serialize};
    use starfield::constants::{C_AUDAY, GM_SUN};
    use starfield::jplephem::kernel::SpiceKernel;
    use starfield::jplephem_ext::SpiceKernelExt;
    use starfield::positions::Position;
    use starfield::time::Timescale;

    #[derive(Deserialize)]
    struct CometRecord {
        id: i32,
        catalog_id: Option<String>,
        common_name: Option<String>,
        h: f64,
        k: f64,
        t_peri: f64,
        q: f64,
        e: f64,
        w: f64,
        node: f64,
        incl: f64,
    }

    #[derive(Serialize)]
    struct PlanetObj {
        id: i32,
        #[serde(rename = "catalogLabel")]
        catalog_label: String,
        #[serde(rename = "catalogEntry")]
        catalog_entry: String,
        ra: f64,
        dec: f64,
        constellation: Option<String>,
        #[serde(rename = "objectType")]
        object_type: String,
        #[serde(rename = "broadCategory")]
        broad_category: String,
        magnitude: Option<f64>,
        #[serde(rename = "surfaceBrightness")]
        surface_brightness: Option<f64>,
        #[serde(rename = "angularSize")]
        angular_size: Option<String>,
        #[serde(rename = "commonName")]
        common_name: Option<String>,
        description: Option<String>,
        copyright: Option<String>,
    }

    let bsp_path_str: String = env
        .get_string(&bsp_path)
        .map(|s| s.into())
        .unwrap_or_default();

    let json_str: String = env
        .get_string(&comets_json)
        .map(|s| s.into())
        .unwrap_or_default();

    let result_json = std::panic::catch_unwind(|| {
        let mut kernel = SpiceKernel::open(&bsp_path_str).map_err(|e| e.to_string())?;
        let ts = Timescale::default();

        let dt = chrono::Utc
            .timestamp_millis_opt(time_ms)
            .single()
            .ok_or("Invalid time")?;
        use chrono::{Datelike, Timelike};
        let time = ts.utc((
            dt.year(),
            dt.month(),
            dt.day(),
            dt.hour(),
            dt.minute(),
            dt.second() as f64 + dt.nanosecond() as f64 / 1_000_000_000.0,
        ));
        let observer_loc = starfield::toposlib::WGS84.latlon(latitude, longitude, 0.0);
        let earth = observer_loc
            .at(&time, &mut kernel)
            .map_err(|e| e.to_string())?;
        let sun = kernel.at("sun", &time).map_err(|e| e.to_string())?;

        let records: Vec<CometRecord> = serde_json::from_str(&json_str).unwrap_or_default();
        let mut results = vec![];

        for rec in records {
            let orbit = starfield::keplerlib::comet_orbit(
                rec.q,
                rec.e,
                rec.incl,
                rec.node,
                rec.w,
                &ts.tt_jd(rec.t_peri, None),
                GM_SUN,
                rec.common_name.as_deref(),
            );

            let mut target_helio = orbit.at(&time);
            let mut target_bary_pos = target_helio.position + sun.position;
            let mut target_bary_vel = target_helio.velocity + sun.velocity;
            let mut distance_au = (target_bary_pos - earth.position).norm();
            let mut light_time0 = 0.0;

            for _ in 0..5 {
                let light_time = distance_au / C_AUDAY;
                let delta_t = light_time - light_time0;
                if delta_t.abs() < 1e-7 {
                    break;
                }
                let retarded_time = ts.tdb_jd(time.tdb() - light_time);
                target_helio = orbit.at(&retarded_time);
                let sun_ret = kernel
                    .at("sun", &retarded_time)
                    .unwrap_or_else(|_| sun.clone());
                target_bary_pos = target_helio.position + sun_ret.position;
                target_bary_vel = target_helio.velocity + sun_ret.velocity;
                distance_au = (target_bary_pos - earth.position).norm();
                light_time0 = light_time;
            }

            let vector = target_bary_pos - earth.position;
            let velocity = target_bary_vel - earth.velocity;

            let astrometric = Position::astrometric(vector, velocity, &earth, -1, light_time0);

            let (ra_hours, dec_deg, _) = astrometric.radec(None);

            // Cometary magnitude
            let r_vec = -target_helio.position;
            let delta_vec = earth.position - target_bary_pos;
            let r = r_vec.norm();
            let delta = delta_vec.norm();
            let mag = rec.h + 5.0 * delta.log10() + 2.5 * rec.k * r.log10();

            results.push(PlanetObj {
                id: rec.id,
                catalog_label: "Comet".to_string(),
                catalog_entry: rec.catalog_id.unwrap_or_default(),
                ra: ra_hours * 15.0,
                dec: dec_deg,
                constellation: None,
                object_type: "Comet".to_string(),
                broad_category: "comet".to_string(),
                magnitude: Some(mag),
                surface_brightness: None,
                angular_size: None,
                common_name: rec.common_name.clone(),
                description: rec.common_name.map(|n| format!("The comet {}", n)),
                copyright: None,
            });
        }

        Ok::<Vec<PlanetObj>, String>(results)
    });

    let output = match result_json {
        Ok(Ok(planets)) => serde_json::to_string(&planets).unwrap_or_else(|_| "[]".to_string()),
        Ok(Err(e)) => {
            error!("Comets calculation error: {}", e);
            "[]".to_string()
        }
        Err(_) => {
            error!("Comets calculation panicked");
            "[]".to_string()
        }
    };

    new_java_string(&env, &output)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_startExternalCameraEngine(
    mut env: JNIEnv,
    _class: JClass,
    width: jint,
    height: jint,
    motion_sensor_mode: jint,
    downsample_mode: jint,
    latitude: jdouble,
    longitude: jdouble,
    settings_manager: JObject,
    auto_mode: jboolean,
    fps: jint,
    uvc_wrapper: JObject,
) {
    let jvm_for_uvc = match env.get_java_vm() {
        Ok(vm) => vm,
        Err(e) => {
            throw_runtime_exception(&mut env, &format!("Failed to acquire JavaVM: {:?}", e));
            return;
        }
    };
    let wrapper_global = if !uvc_wrapper.is_null() {
        match env.new_global_ref(&uvc_wrapper) {
            Ok(r) => Some(r),
            Err(e) => {
                throw_runtime_exception(
                    &mut env,
                    &format!("Failed to create global ref for UVC wrapper: {:?}", e),
                );
                return;
            }
        }
    } else {
        None
    };

    let storage = match build_jni_storage(&env, &settings_manager) {
        Ok(s) => Some(s),
        Err(e) => {
            throw_runtime_exception(&mut env, &e);
            return;
        }
    };

    let motion_sensor_mode = motion_sensor_mode as i32;

    let rt_handle = match get_or_init_runtime_handle(&RUNTIME, "engine") {
        Ok(h) => h,
        Err(e) => {
            throw_runtime_exception(&mut env, &e);
            return;
        }
    };

    let lifecycle = lock_or_recover(&ENGINE_LIFECYCLE_LOCK, "ENGINE_LIFECYCLE_LOCK");
    let rx = prepare_engine_restart(&lifecycle);
    let (ready_tx, ready_rx) = mpsc::channel::<Result<(), String>>();

    let new_thread = thread::spawn(move || {
        rt_handle.block_on(async {
            use olive_engine::CameraTrait;
            use olive_engine::control_server;
            use olive_engine::engine::{Engine, EngineConfig};

            let uvc_cam = Arc::new(android_uvc_camera::AndroidUvcCamera::new(
                width as u32,
                height as u32,
                fps as u32,
                Some(jvm_for_uvc),
                wrapper_global,
                auto_mode != 0,
            ));
            *lock_or_recover(&UVC_CAMERA_RECEIVER, "UVC_CAMERA_RECEIVER") = Some(uvc_cam.clone());
            let camera: Arc<dyn CameraTrait> = uvc_cam;
            *lock_or_recover(&CAMERA, "CAMERA") = Some(camera.clone());

            let config = EngineConfig {
                gain: None,
                target_centroids: 20,
                database_path: "default_database.npz".to_string(),
                isp: false,
                bg_mode: olive_engine::engine::BgMode::Block,
                extractor_type: olive_engine::engine::Extractor::default(),
                crop: None,
                downsample: downsample_mode as u8,
                auto_mode: auto_mode != 0,
                is_adaptive_camera: false,
                noise_filter: false,
                min_noise_floor: 0.0,
                initial_fov: camera.get_config().and_then(|c| c.initial_fov),
                use_observer_location: true,
            };
            let client_connected = Arc::new(AtomicBool::new(false));

            let engine_state = init_engine_state(latitude, longitude);
            let server_camera = camera.clone();
            let server_client_connected = client_connected.clone();
            let server_engine_state = engine_state.clone();

            let server_handle = tokio::spawn(async move {
                control_server::start_server(
                    server_camera,
                    server_client_connected,
                    server_engine_state,
                )
                .await;
            });

            use crate::android_imu::AndroidImu;

            let imu_type = if motion_sensor_mode != 0 {
                let mut imu_dev = AndroidImu::new(motion_sensor_mode);
                if imu_dev.init().is_ok() {
                    Some(olive_solve::ImuType::Custom(Box::new(imu_dev)))
                } else {
                    None
                }
            } else {
                None
            };

            let telescope_rt_handle =
                match get_or_init_runtime_handle(&TELESCOPE_RUNTIME, "telescope") {
                    Ok(h) => h,
                    Err(e) => {
                        server_handle.abort();
                        let _ = server_handle.await;
                        let _ = ready_tx.send(Err(e));
                        return;
                    }
                };

            let fd_receivers = init_server_fd_receivers();

            let mut engine = Engine::new(
                camera,
                config,
                client_connected,
                engine_state,
                imu_type,
                Some(telescope_rt_handle),
                storage,
                Some(fd_receivers),
            )
            .await;

            if latitude >= -90.0 && latitude <= 90.0 && longitude >= -180.0 && longitude <= 180.0 {
                engine
                    .fused_solver
                    .set_observer_location(latitude, longitude);
            }

            let _ = engine.fused_solver.start_imu();
            attach_mount_handle(engine.mount_handle());
            *lock_or_recover(&LX200_CONTROLLER, "LX200_CONTROLLER") =
                Some(engine.lx200_controller());
            let is_running_clone = engine.is_running.clone();
            *lock_or_recover(&ENGINE_IS_RUNNING, "ENGINE_IS_RUNNING") =
                Some(is_running_clone.clone());
            let telescope_handle = engine.telescope_server_handle.take();
            let alpaca_handle = engine.alpaca_server_handle.take();

            let engine_thread = thread::spawn(move || {
                let handles = engine.start();
                let _ = handles.0.join();
                let _ = handles.1.join();
            });

            let _ = ready_tx.send(Ok(()));

            let _ = rx.await;
            is_running_clone.store(false, Ordering::Relaxed);
            server_handle.abort();
            let _ = server_handle.await;

            if let Some(handle) = telescope_handle {
                handle.abort();
                let _ = handle.await;
            }
            if let Some(handle) = alpaca_handle {
                handle.abort();
                let _ = handle.await;
            }

            let _ = engine_thread.join();
        });
    });

    finish_engine_startup(&mut env, &lifecycle, ready_rx, new_thread);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_pushExternalUvcFrame(
    env: JNIEnv,
    _class: JClass,
    buffer: JByteBuffer,
    width: jint,
    height: jint,
    _timestamp: jlong,
) {
    if let Ok(data_ptr) = env.get_direct_buffer_address(&buffer) {
        if let Ok(data_len) = env.get_direct_buffer_capacity(&buffer) {
            // SAFETY: `buffer` is a direct ByteBuffer valid for `data_len` bytes during this JNI call.
            let data_slice = unsafe { std::slice::from_raw_parts(data_ptr as *const u8, data_len) };
            if let Some(cam) = lock_or_recover(&UVC_CAMERA_RECEIVER, "UVC_CAMERA_RECEIVER").as_ref()
            {
                cam.push_external_frame(data_slice, width as u32, height as u32);
            }
        }
    }
}

unsafe extern "C" {
    fn dlopen(
        filename: *const std::os::raw::c_char,
        flags: std::os::raw::c_int,
    ) -> *mut std::ffi::c_void;
    fn dlsym(
        handle: *mut std::ffi::c_void,
        symbol: *const std::os::raw::c_char,
    ) -> *mut std::ffi::c_void;
    fn dlclose(handle: *mut std::ffi::c_void) -> std::os::raw::c_int;
}

fn is_ptr_aligned(p: *const std::ffi::c_void) -> bool {
    !p.is_null() && (p as usize).is_multiple_of(std::mem::align_of::<*const std::ffi::c_void>())
}

/// Looks up `name` in an already-loaded library (RTLD_LAZY | RTLD_NOLOAD; identical on LP32/LP64).
unsafe fn loaded_sym(lib: &std::ffi::CStr, name: &std::ffi::CStr) -> *mut std::ffi::c_void {
    unsafe {
        let handle = dlopen(lib.as_ptr(), 0x1 | 0x4);
        if handle.is_null() {
            return std::ptr::null_mut();
        }
        let sym = dlsym(handle, name.as_ptr());
        let _ = dlclose(handle);
        sym
    }
}

/// Returns the `uvc_device_handle_t*` owned by a `UVCCamera` native pointer, or null if the
/// layout doesn't match libUVCCamera.so (AndroidUSBCamera 3.6.0) on arm64-v8a / armeabi-v7a:
///   slots[4] = mDeviceHandle, slots[5] = mStatusCallback (whose first word == mDeviceHandle)
unsafe fn resolve_uvc_devh(native_ptr: jlong) -> *mut std::ffi::c_void {
    // Bitcast via `as usize` (not `usize::try_from`): ARM64 TBI (`0xb4...`) and 32-bit sign-extension make valid `jlong` pointers negative.
    let cam = native_ptr as usize as *const std::ffi::c_void;
    if !is_ptr_aligned(cam) {
        return std::ptr::null_mut();
    }
    unsafe {
        let slots = cam as *const *mut std::ffi::c_void;
        let devh = *slots.add(4);
        let status_cb_obj = *slots.add(5);
        if !is_ptr_aligned(devh) || !is_ptr_aligned(status_cb_obj) {
            return std::ptr::null_mut();
        }
        if *(status_cb_obj as *const *mut std::ffi::c_void) != devh {
            warn!("UVCCamera layout mismatch; skipping native UVC workaround");
            return std::ptr::null_mut();
        }
        devh
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_disableUvcStatusCallback(
    _env: JNIEnv,
    _class: JClass,
    native_ptr: jlong,
) -> jboolean {
    unsafe {
        let devh = resolve_uvc_devh(native_ptr);
        if devh.is_null() {
            warn!("Could not resolve uvc_device_handle_t (native_ptr={native_ptr:#x})");
            return 0;
        }
        let sym = loaded_sym(c"libuvc.so", c"uvc_set_status_callback");
        if sym.is_null() {
            warn!("uvc_set_status_callback symbol not found in libuvc.so");
            return 0;
        }
        let set_status_cb: unsafe extern "C" fn(
            *mut std::ffi::c_void,
            *const std::ffi::c_void,
            *mut std::ffi::c_void,
        ) = std::mem::transmute(sym);
        set_status_cb(devh, std::ptr::null(), std::ptr::null_mut());
        info!("Cleared libuvc status callback to prevent JNI DetachCurrentThread abort");
        1
    }
}

// uvc_device_handle_t::streams in libuvc.so (AndroidUSBCamera 3.6.0), read by uvc_stop_streaming.
#[cfg(target_pointer_width = "64")]
const DEVH_STREAMS_OFF: usize = 0x98;
#[cfg(target_pointer_width = "32")]
const DEVH_STREAMS_OFF: usize = 0x4c;

/// Prepares a `UVCCamera` native instance (AndroidUSBCamera 3.6.0) for `stopPreview()`/`destroy()`:
/// 1. If `connect()` failed after `strdup(usbfs)` (`slots[0] = mUsbFs != null`, `slots[2] = mFd == 0`,
///    `slots[3..=4] = mDevice/mDeviceHandle == null`, identical word offsets on LP32/LP64), marks
///    `mFd = -1` so `UVCCamera::release()` frees `mUsbFs` without calling `close(0)` (Bionic fdsan).
/// 2. Otherwise, if `was_streaming != 0`, stops the active libuvc stream and waits until libuvc's
///    USB event thread finishes handling cancelled transfers (via a `GET_STATUS` control barrier)
///    so `stopPreview()` can destroy the stream without racing that thread.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_prepareUvcRelease(
    _env: JNIEnv,
    _class: JClass,
    native_ptr: jlong,
    was_streaming: jboolean,
) -> jboolean {
    type StreamStopFn = unsafe extern "C" fn(*mut c_void) -> c_int;
    type GetUsbHandleFn = unsafe extern "C" fn(*mut c_void) -> *mut c_void;
    type ControlTransferFn =
        unsafe extern "C" fn(*mut c_void, u8, u8, u16, u16, *mut u8, u16, c_uint) -> c_int;

    let cam = native_ptr as usize as *mut c_void;
    if !is_ptr_aligned(cam) {
        return 0;
    }

    unsafe {
        let slots = cam as *mut *mut c_void;
        let fd = slots.add(2) as *mut c_int;
        if !(*slots).is_null() && *fd == 0 && (*slots.add(3)).is_null() && (*slots.add(4)).is_null()
        {
            *fd = -1;
            info!("Invalidated unconnected UVCCamera fd to prevent fdsan close(0)");
            return 1;
        }
        if was_streaming == 0 {
            return 0;
        }

        let devh = resolve_uvc_devh(native_ptr);
        if devh.is_null() {
            return 0;
        }
        // Head of devh->streams; Olive only ever opens a single stream.
        let strmh = *((devh as *const u8).add(DEVH_STREAMS_OFF) as *const *mut std::ffi::c_void);
        if !is_ptr_aligned(strmh) {
            return 0;
        }
        // strmh->devh is the stream's first field; refuse to proceed if the layout differs.
        if *(strmh as *const *mut std::ffi::c_void) != devh {
            warn!("uvc_stream_handle layout mismatch; skipping UVC stream quiesce");
            return 0;
        }

        let stop = loaded_sym(c"libuvc.so", c"uvc_stream_stop");
        let get_usb = loaded_sym(c"libuvc.so", c"uvc_get_libusb_handle");
        let ctrl = loaded_sym(c"libusb100.so", c"libusb_control_transfer");
        if stop.is_null() || get_usb.is_null() || ctrl.is_null() {
            warn!("libuvc/libusb symbols not found; skipping UVC stream quiesce");
            return 0;
        }
        let stop: StreamStopFn = std::mem::transmute(stop);
        let get_usb: GetUsbHandleFn = std::mem::transmute(get_usb);
        let ctrl: ControlTransferFn = std::mem::transmute(ctrl);

        // 1. Stop the stream while strmh and its cb_mutex are still alive
        //    (cancels transfers and joins libuvc's callback thread).
        let stop_rc = stop(strmh);
        if stop_rc != 0 {
            return 0;
        }

        // 2. Barrier: a standard GET_STATUS request on the control endpoint is completed by the
        //    same libuvc event thread, after every transfer that finished before it was submitted.
        let usb = get_usb(devh);
        if usb.is_null() {
            return 0;
        }
        let mut status = [0u8; 2];
        let barrier_rc = ctrl(usb, 0x80, 0x00, 0, 0, status.as_mut_ptr(), 2, 500);
        info!("Quiesced UVC stream (stop_rc={stop_rc}, barrier_rc={barrier_rc})");
        1
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_oakamil_olive_OliveEngine_getNativeCameraNoiseReduction(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    if let Some(cam) = lock_or_recover(&CAMERA, "CAMERA").as_ref() {
        cam.get_noise_reduction() as i32
    } else {
        0
    }
}
