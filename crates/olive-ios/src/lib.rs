// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

//! C-ABI bridge exposing `olive-engine`, `olive-imu`, Wi-Fi mount control, and ephemeris
//! calculations to iOS (Swift `iosApp/` and Kotlin/Native `shared/iosMain` via `OliveBridge.h`).
//!
//! # FFI Ownership & Threading
//! - `*mut c_char` returned by `olive_ios_*` functions in this crate are Rust `CString::into_raw`
//!   allocations and must be released with [`olive_ios_free_string`].
//! - `*mut c_char` returned by [`AppleStorageGetCallback`] must be `malloc`/`strdup`-allocated;
//!   Rust releases them with libc `free`.
//! - Borrowed `*const c_char` inputs must remain valid NUL-terminated UTF-8 for the call duration.

#[cfg(target_vendor = "apple")]
use libc::{
    AF_INET, AF_INET6, IFF_RUNNING, IFF_UP, IP_BOUND_IF, IPPROTO_IP, IPPROTO_IPV6, IPV6_BOUND_IF,
    c_void, freeifaddrs, getifaddrs, if_nametoindex, ifaddrs, sa_family_t, setsockopt, socklen_t,
};
use log::{error, info, warn};
use olive_engine::CameraTrait;
use olive_engine::engine::EngineStateData;
use olive_engine::mount::{
    MANUAL_SLEW_MAX_SPEED, MAX_RESOLVE_ADDRS, MOUNT_CONNECT_TIMEOUT, MOUNT_SHUTDOWN_GRACE,
    MountCancel, MountConfig, MountHandle, MountProtocol, TcpConnector, UdpConnector,
    bind_and_connect_udp, cancelled_err, connect_socket_cancellable,
};
use olive_imu::{ImuDevice, PersistentStorage};
use socket2::{Domain, Protocol, Socket, Type};
use std::env::current_exe;
use std::ffi::{CStr, CString};
use std::io::{Error as IoError, ErrorKind as IoErrorKind, Result as IoResult};
#[cfg(target_vendor = "apple")]
use std::mem::size_of;
#[cfg(all(target_os = "ios", not(target_abi = "sim")))]
use std::net::IpAddr;
use std::net::{SocketAddr, TcpStream, ToSocketAddrs, UdpSocket};
#[cfg(target_vendor = "apple")]
use std::os::fd::AsRawFd;
use std::os::raw::c_char;
use std::path::{Path, PathBuf};
#[cfg(target_vendor = "apple")]
use std::ptr::null_mut;
use std::sync::{
    Arc, Mutex, MutexGuard, RwLock,
    atomic::{AtomicBool, Ordering},
};
use std::thread::JoinHandle;
use std::time::{Duration, Instant};
use tokio::runtime::{Builder as RuntimeBuilder, Handle as RuntimeHandle, Runtime};

pub mod apple_camera;
pub mod apple_imu;

use apple_camera::set_active_apple_camera;

pub use apple_camera::{
    AppleCamera, AppleCameraControlCallback, OPTICAL_INFINITY_FOCUS, olive_ios_push_camera_frame,
    olive_ios_register_camera_control_callback, olive_ios_unregister_camera_control_callback,
};
pub use apple_imu::{AppleImu, olive_ios_push_gyro_update};

/// Returns a `malloc`/`strdup`-allocated UTF-8 string (freed by Rust via libc `free`), or null.
/// May be called from engine background threads.
pub type AppleStorageGetCallback = extern "C" fn(key: *const c_char) -> *mut c_char;
/// Stores a key/value pair in iOS `UserDefaults`. May be called from engine background threads.
pub type AppleStorageSetCallback = extern "C" fn(key: *const c_char, value: *const c_char);
/// Removes a key from iOS `UserDefaults`. May be called from engine background threads.
pub type AppleStorageRemoveCallback = extern "C" fn(key: *const c_char);

static STORAGE_GET_CB: Mutex<Option<AppleStorageGetCallback>> = Mutex::new(None);
static STORAGE_SET_CB: Mutex<Option<AppleStorageSetCallback>> = Mutex::new(None);
static STORAGE_REMOVE_CB: Mutex<Option<AppleStorageRemoveCallback>> = Mutex::new(None);

unsafe extern "C" {
    fn free(ptr: *mut std::ffi::c_void);
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_register_storage_callbacks(
    get_cb: AppleStorageGetCallback,
    set_cb: AppleStorageSetCallback,
    remove_cb: AppleStorageRemoveCallback,
) {
    *STORAGE_GET_CB.lock().unwrap() = Some(get_cb);
    *STORAGE_SET_CB.lock().unwrap() = Some(set_cb);
    *STORAGE_REMOVE_CB.lock().unwrap() = Some(remove_cb);
}

/// `PersistentStorage` backed by Swift `UserDefaults` callbacks.
///
/// External UVC sessions suppress `"imu_calibration"` persistence because camera-to-iPad-IMU
/// alignment varies per mount/session.
pub struct IosStorage {
    pub is_external: bool,
}

impl olive_imu::PersistentStorage for IosStorage {
    fn get(&self, key: &str) -> Option<String> {
        if key == "imu_calibration" && self.is_external {
            return None;
        }
        let cb = (*STORAGE_GET_CB.lock().unwrap())?;
        let c_key = CString::new(key).ok()?;
        let res_ptr = cb(c_key.as_ptr());
        if res_ptr.is_null() {
            None
        } else {
            let s = unsafe { CStr::from_ptr(res_ptr) }
                .to_str()
                .ok()
                .map(|s| s.to_string());
            unsafe { free(res_ptr as *mut std::ffi::c_void) };
            s
        }
    }

    fn set(&self, key: &str, value: &str) {
        if key == "imu_calibration" && self.is_external {
            return;
        }
        if let Some(cb) = *STORAGE_SET_CB.lock().unwrap() {
            if let (Ok(c_key), Ok(c_val)) = (CString::new(key), CString::new(value)) {
                cb(c_key.as_ptr(), c_val.as_ptr());
            }
        }
    }

    fn remove(&self, key: &str) {
        if key == "imu_calibration" && self.is_external {
            return;
        }
        if let Some(cb) = *STORAGE_REMOVE_CB.lock().unwrap() {
            if let Ok(c_key) = CString::new(key) {
                cb(c_key.as_ptr());
            }
        }
    }
}

static ENGINE_LIFECYCLE_LOCK: Mutex<()> = Mutex::new(());
static RUNTIME: Mutex<Option<Runtime>> = Mutex::new(None);
static TELESCOPE_RUNTIME: Mutex<Option<Runtime>> = Mutex::new(None);
static ENGINE_STOP_TX: Mutex<Option<tokio::sync::oneshot::Sender<()>>> = Mutex::new(None);
static ENGINE_IS_RUNNING: Mutex<Option<Arc<AtomicBool>>> = Mutex::new(None);
static ENGINE_STATE: Mutex<Option<Arc<RwLock<EngineStateData>>>> = Mutex::new(None);
static MOUNT_HANDLE: Mutex<Option<Arc<MountHandle>>> = Mutex::new(None);
static CAMERA: Mutex<Option<Arc<dyn CameraTrait>>> = Mutex::new(None);
static MAIN_ENGINE_THREAD: Mutex<Option<JoinHandle<()>>> = Mutex::new(None);
static LAST_BUFFER_WARN: Mutex<Option<Instant>> = Mutex::new(None);
static LX200_CONTROLLER: Mutex<
    Option<Arc<RwLock<olive_engine::telescope_server::Lx200Controller>>>,
> = Mutex::new(None);
static BLE_LX200_SESSION: Mutex<Option<olive_engine::telescope_server::Lx200ByteSession>> =
    Mutex::new(None);
static BLE_EFINDER_CHANNEL: Mutex<Option<Arc<olive_engine::efinder::BleByteChannel>>> =
    Mutex::new(None);

fn lock_or_recover<'a, T>(mutex: &'a Mutex<T>, name: &str) -> MutexGuard<'a, T> {
    mutex.lock().unwrap_or_else(|e| {
        error!("Mutex {} poisoned; recovering inner state", name);
        e.into_inner()
    })
}

fn get_or_init_runtime_handle(
    runtime_mutex: &Mutex<Option<Runtime>>,
    name: &str,
) -> Result<RuntimeHandle, String> {
    let mut runtime_lock = lock_or_recover(runtime_mutex, name);
    if runtime_lock.is_none() {
        let rt = RuntimeBuilder::new_multi_thread()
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

// --- FFI Helpers ---

unsafe fn c_str_to_str<'a>(ptr: *const c_char) -> &'a str {
    if ptr.is_null() {
        ""
    } else {
        unsafe { CStr::from_ptr(ptr) }.to_str().unwrap_or("")
    }
}

fn str_to_c_char_ptr(s: &str) -> *mut c_char {
    CString::new(s).unwrap_or_default().into_raw()
}

/// Frees a C string allocated by Rust `olive_ios_*` functions.
/// Do not pass `strdup` strings allocated by Swift (`CameraService.swift`).
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_free_string(ptr: *mut c_char) {
    if !ptr.is_null() {
        unsafe {
            let _ = CString::from_raw(ptr);
        }
    }
}

static LOGGER_INIT: std::sync::Once = std::sync::Once::new();

fn init_ios_logger() {
    LOGGER_INIT.call_once(|| {
        let _ = oslog::OsLogger::new("com.oakamil.olive")
            .level_filter(log::LevelFilter::Info)
            .category_level_filter("engine", log::LevelFilter::Debug)
            .init();
        info!("Olive iOS logging initialized via oslog");
    });
}

/// Returns the `en0` Wi-Fi (or `bridge*` Personal Hotspot) interface index when up, running,
/// and holding an address matching `is_v6`.
#[cfg(target_vendor = "apple")]
fn active_lan_if_index(is_v6: bool) -> Option<u32> {
    let target_family = if is_v6 {
        AF_INET6 as sa_family_t
    } else {
        AF_INET as sa_family_t
    };
    let mut ifap: *mut ifaddrs = null_mut();
    if unsafe { getifaddrs(&mut ifap) } != 0 || ifap.is_null() {
        return None;
    }
    let mut en0_idx = None;
    let mut bridge_idx = None;
    let mut cur = ifap;
    while !cur.is_null() {
        let ifa = unsafe { &*cur };
        if !ifa.ifa_name.is_null() && !ifa.ifa_addr.is_null() {
            let name = unsafe { CStr::from_ptr(ifa.ifa_name) }.to_bytes();
            let flags = ifa.ifa_flags as i32;
            let is_up_running = (flags & IFF_UP) != 0 && (flags & IFF_RUNNING) != 0;
            let family = unsafe { (*ifa.ifa_addr).sa_family };
            if is_up_running && family == target_family {
                if name == b"en0" {
                    let idx = unsafe { if_nametoindex(ifa.ifa_name) };
                    if idx != 0 {
                        en0_idx = Some(idx);
                        break;
                    }
                } else if bridge_idx.is_none() && name.starts_with(b"bridge") {
                    let idx = unsafe { if_nametoindex(ifa.ifa_name) };
                    if idx != 0 {
                        bridge_idx = Some(idx);
                    }
                }
            }
        }
        cur = ifa.ifa_next;
    }
    unsafe { freeifaddrs(ifap) };
    en0_idx.or(bridge_idx)
}

#[cfg(target_vendor = "apple")]
fn bind_socket_to_en0_if_active(sock: &Socket, addr: SocketAddr) -> IoResult<()> {
    if addr.ip().is_loopback() {
        return Ok(());
    }
    let Some(if_idx) = active_lan_if_index(addr.is_ipv6()) else {
        #[cfg(all(target_os = "ios", not(target_abi = "sim")))]
        return Err(IoError::new(
            IoErrorKind::NetworkUnreachable,
            "Wi-Fi network unavailable for mount connection",
        ));
        #[cfg(not(all(target_os = "ios", not(target_abi = "sim"))))]
        return Ok(());
    };
    let (level, opt) = if addr.is_ipv6() {
        (IPPROTO_IPV6, IPV6_BOUND_IF)
    } else {
        (IPPROTO_IP, IP_BOUND_IF)
    };
    let rc = unsafe {
        setsockopt(
            sock.as_raw_fd(),
            level,
            opt,
            (&if_idx as *const u32).cast::<c_void>(),
            size_of::<u32>() as socklen_t,
        )
    };
    if rc == 0 {
        Ok(())
    } else {
        Err(IoError::last_os_error())
    }
}

fn connect_ios_socket<T>(
    host: &str,
    port: u16,
    ty: Type,
    proto: Protocol,
    cancel: &MountCancel,
    finish: impl Fn(Socket, SocketAddr) -> IoResult<T>,
) -> IoResult<T> {
    if cancel.is_cancelled() {
        return Err(cancelled_err());
    }
    #[cfg(all(target_os = "ios", not(target_abi = "sim")))]
    if !host.eq_ignore_ascii_case("localhost")
        && host.parse::<IpAddr>().is_err()
        && active_lan_if_index(false).is_none()
        && active_lan_if_index(true).is_none()
    {
        return Err(IoError::new(
            IoErrorKind::NetworkUnreachable,
            "Wi-Fi network unavailable for mount connection",
        ));
    }
    let mut last_err = None;
    for addr in (host, port).to_socket_addrs()?.take(MAX_RESOLVE_ADDRS) {
        if cancel.is_cancelled() {
            return Err(cancelled_err());
        }
        let attempt = (|| -> IoResult<T> {
            let sock = Socket::new(Domain::for_address(addr), ty, Some(proto))?;
            #[cfg(target_vendor = "apple")]
            bind_socket_to_en0_if_active(&sock, addr)?;
            finish(sock, addr)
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
        IoError::new(IoErrorKind::AddrNotAvailable, "No socket address resolved")
    }))
}

fn build_ios_wifi_tcp_connector_with_timeout(timeout: Duration) -> TcpConnector {
    Arc::new(
        move |host: &str, port: u16, cancel: &MountCancel| -> IoResult<TcpStream> {
            connect_ios_socket(
                host,
                port,
                Type::STREAM,
                Protocol::TCP,
                cancel,
                |sock, addr| {
                    connect_socket_cancellable(&sock, addr, timeout, cancel)?;
                    Ok(TcpStream::from(sock))
                },
            )
        },
    )
}

fn build_ios_wifi_tcp_connector() -> TcpConnector {
    build_ios_wifi_tcp_connector_with_timeout(MOUNT_CONNECT_TIMEOUT)
}

fn build_ios_wifi_udp_connector() -> UdpConnector {
    Arc::new(|host: &str, port: u16| -> IoResult<UdpSocket> {
        let no_cancel = MountCancel::never();
        connect_ios_socket(
            host,
            port,
            Type::DGRAM,
            Protocol::UDP,
            &no_cancel,
            bind_and_connect_udp,
        )
    })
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

    let active_camera = lock_or_recover(&CAMERA, "CAMERA").take();
    if let Some(cam) = active_camera {
        cam.stop_capture();
    }
    set_active_apple_camera(None);
    *lock_or_recover(&ENGINE_STATE, "ENGINE_STATE") = None;
    *lock_or_recover(&BLE_LX200_SESSION, "BLE_LX200_SESSION") = None;
    *lock_or_recover(&LX200_CONTROLLER, "LX200_CONTROLLER") = None;
    if let Some(ch) = lock_or_recover(&BLE_EFINDER_CHANNEL, "BLE_EFINDER_CHANNEL").take() {
        ch.close();
    }

    if let Some(thread) = lock_or_recover(&MAIN_ENGINE_THREAD, "MAIN_ENGINE_THREAD").take() {
        let _ = thread.join();
    }

    if let Some(handle) = mount_handle {
        let rem = deadline.saturating_duration_since(Instant::now());
        if !handle.wait_until_exited(rem) {
            warn!("Mount controller did not finish exiting within shutdown grace");
        }
    }
}

fn init_engine_state(lat: f64, lon: f64) -> Arc<RwLock<EngineStateData>> {
    let mut initial_state = EngineStateData::default();
    if (-90.0..=90.0).contains(&lat) && (-180.0..=180.0).contains(&lon) {
        initial_state.client_latitude = Some(lat);
        initial_state.client_longitude = Some(lon);
    }
    let engine_state = Arc::new(RwLock::new(initial_state));
    *lock_or_recover(&ENGINE_STATE, "ENGINE_STATE") = Some(engine_state.clone());
    engine_state
}

fn attach_mount_handle(mount_handle: Arc<MountHandle>) {
    mount_handle.set_tcp_connector(Some(build_ios_wifi_tcp_connector()));
    mount_handle.set_udp_connector(Some(build_ios_wifi_udp_connector()));
    let old_mount = lock_or_recover(&MOUNT_HANDLE, "MOUNT_HANDLE").replace(mount_handle);
    if let Some(old) = old_mount {
        old.shutdown();
    }
}

fn finish_engine_startup(
    lifecycle: &MutexGuard<'_, ()>,
    ready_rx: std::sync::mpsc::Receiver<()>,
    new_thread: JoinHandle<()>,
    fn_name: &str,
) -> bool {
    match ready_rx.recv() {
        Ok(_) => {
            *lock_or_recover(&MAIN_ENGINE_THREAD, "MAIN_ENGINE_THREAD") = Some(new_thread);
            info!("{fn_name}: started.");
            true
        }
        Err(e) => {
            error!("{fn_name}: failed to start (thread exited or panicked): {e:?}");
            let _ = new_thread.join();
            stop_engine_locked(lifecycle);
            false
        }
    }
}

// --- Engine Lifecycle & Control Exports ---

/// Initializes the active camera, IMU, and solver engine on a background thread.
/// Blocks until the solver loop has started (returning `true`) or startup fails (`false`).
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_start_engine(
    width: u32,
    height: u32,
    motion_sensor_mode: i32,
    downsample_mode: i32,
    lat: f64,
    lon: f64,
    auto_mode: bool,
    initial_fov_deg: f32,
    camera_id: *const c_char,
    initial_zoom: f32,
) -> bool {
    init_ios_logger();
    let lifecycle = lock_or_recover(&ENGINE_LIFECYCLE_LOCK, "ENGINE_LIFECYCLE_LOCK");
    let camera_id_str = unsafe { c_str_to_str(camera_id) };
    let is_demo = camera_id_str == "demo";
    let is_external = camera_id_str == "external";

    let bundle_dir = current_exe()
        .ok()
        .and_then(|p| p.parent().map(|p| p.to_path_buf()))
        .unwrap_or_else(|| PathBuf::from("."));

    let db_candidate = bundle_dir.join("default_database.npz");
    let database_path = if db_candidate.exists() {
        db_candidate.to_string_lossy().to_string()
    } else if Path::new("default_database.npz").exists() {
        "default_database.npz".to_string()
    } else if Path::new("app/src/main/assets/default_database.npz").exists() {
        "app/src/main/assets/default_database.npz".to_string()
    } else {
        db_candidate.to_string_lossy().to_string()
    };
    if !Path::new(&database_path).exists() {
        error!("FATAL: Database path does not exist: {}", &database_path);
        return false;
    }

    let telescope_handle = match get_or_init_runtime_handle(&TELESCOPE_RUNTIME, "TELESCOPE_RUNTIME")
    {
        Ok(h) => h,
        Err(e) => {
            error!("{}", e);
            return false;
        }
    };
    let rt_handle = match get_or_init_runtime_handle(&RUNTIME, "RUNTIME") {
        Ok(h) => h,
        Err(e) => {
            error!("{}", e);
            return false;
        }
    };

    // Tear down any prior engine and mount socket cleanly before starting a new instance.
    stop_engine_locked(&lifecycle);

    let fov = if initial_fov_deg > 0.0 {
        Some(initial_fov_deg)
    } else {
        None
    };

    let camera: Arc<dyn CameraTrait> = if is_demo {
        use olive_engine::dummy_camera::DummyCamera;
        let mut cam = DummyCamera::new();
        if let Err(e) = cam.start_capture() {
            error!("Failed to start demo camera: {}", e);
            return false;
        }
        apple_camera::set_active_apple_camera(None);
        Arc::new(cam)
    } else {
        let cam = AppleCamera::new(
            width,
            height,
            if is_external { None } else { fov },
            if is_external { 1.0 } else { initial_zoom },
            camera_id_str,
            is_external,
        );
        apple_camera::set_active_apple_camera(Some(cam.clone()));
        cam
    };
    *lock_or_recover(&CAMERA, "CAMERA") = Some(camera.clone());

    info!(
        "Starting Olive engine with database_path: {}",
        database_path
    );

    let config = olive_engine::engine::EngineConfig {
        gain: None,
        target_centroids: 20,
        database_path,
        isp: false,
        bg_mode: olive_engine::engine::BgMode::Block,
        extractor_type: olive_engine::engine::Extractor::default(),
        crop: None,
        downsample: if is_demo { 0 } else { downsample_mode as u8 },
        auto_mode: auto_mode && !is_demo,
        is_adaptive_camera: !is_demo && !is_external,
        noise_filter: !is_external,
        min_noise_floor: if is_external { 0.65 } else { 0.0 },
        initial_fov: if is_demo || is_external { None } else { fov },
        use_observer_location: !is_demo,
    };

    let client_connected = Arc::new(AtomicBool::new(false));
    let engine_state = init_engine_state(lat, lon);

    let imu_type = if motion_sensor_mode != 0 {
        let mut imu_dev = AppleImu::new();
        if imu_dev.init().is_ok() {
            Some(olive_solve::ImuType::Custom(Box::new(imu_dev)))
        } else {
            None
        }
    } else {
        None
    };

    let storage: Option<Arc<dyn PersistentStorage>> = Some(Arc::new(IosStorage { is_external }));

    let (tx, rx) = tokio::sync::oneshot::channel::<()>();
    *lock_or_recover(&ENGINE_STOP_TX, "ENGINE_STOP_TX") = Some(tx);

    let (ready_tx, ready_rx) = std::sync::mpsc::channel::<()>();

    let camera_clone = camera.clone();
    let client_conn_clone = client_connected.clone();
    let engine_state_clone = engine_state.clone();

    let new_thread = std::thread::spawn(move || {
        rt_handle.block_on(async move {
            let server_cam = camera_clone.clone();
            let server_conn = client_conn_clone.clone();
            let server_st = engine_state_clone.clone();

            let server_handle = tokio::spawn(async move {
                olive_engine::control_server::start_server(server_cam, server_conn, server_st)
                    .await;
            });

            info!("Initializing Olive Engine instance...");
            let mut engine = olive_engine::engine::Engine::new(
                camera_clone,
                config,
                client_conn_clone,
                engine_state_clone,
                imu_type,
                Some(telescope_handle),
                storage,
                None,
            )
            .await;
            info!("Olive Engine created successfully.");

            if (-90.0..=90.0).contains(&lat) && (-180.0..=180.0).contains(&lon) {
                engine.fused_solver.set_observer_location(lat, lon);
            }

            let _ = engine.fused_solver.start_imu();
            attach_mount_handle(engine.mount_handle());
            *lock_or_recover(&LX200_CONTROLLER, "LX200_CONTROLLER") =
                Some(engine.lx200_controller());
            let is_running_clone = engine.is_running.clone();
            *lock_or_recover(&ENGINE_IS_RUNNING, "ENGINE_IS_RUNNING") =
                Some(is_running_clone.clone());
            let telescope_server_handle = engine.telescope_server_handle.take();
            let alpaca_server_handle = engine.alpaca_server_handle.take();

            let engine_thread = std::thread::spawn(move || {
                info!("Olive Engine solver loop starting...");
                let handles = engine.start();
                let _ = handles.0.join();
                let _ = handles.1.join();
                info!("Olive Engine solver loop stopped.");
            });

            let _ = ready_tx.send(());

            // Wait for stop signal
            let _ = rx.await;
            is_running_clone.store(false, Ordering::Relaxed);
            server_handle.abort();
            let _ = server_handle.await;

            if let Some(handle) = telescope_server_handle {
                handle.abort();
                let _ = handle.await;
            }
            if let Some(handle) = alpaca_server_handle {
                handle.abort();
                let _ = handle.await;
            }

            let _ = engine_thread.join();
        });
    });

    finish_engine_startup(&lifecycle, ready_rx, new_thread, "olive_ios_start_engine")
}

fn start_external_finder_ios(
    fn_name: &str,
    default_label: String,
    lat: f64,
    lon: f64,
    ble_channel: Option<Arc<olive_engine::efinder::BleByteChannel>>,
    connector: olive_engine::efinder::EfinderConnector,
) -> bool {
    let lifecycle = lock_or_recover(&ENGINE_LIFECYCLE_LOCK, "ENGINE_LIFECYCLE_LOCK");
    let telescope_handle = match get_or_init_runtime_handle(&TELESCOPE_RUNTIME, "TELESCOPE_RUNTIME")
    {
        Ok(h) => h,
        Err(e) => {
            error!("{}", e);
            return false;
        }
    };
    let rt_handle = match get_or_init_runtime_handle(&RUNTIME, "RUNTIME") {
        Ok(h) => h,
        Err(e) => {
            error!("{}", e);
            return false;
        }
    };

    stop_engine_locked(&lifecycle);
    let engine_state = init_engine_state(lat, lon);
    if let Some(ch) = ble_channel {
        *lock_or_recover(&BLE_EFINDER_CHANNEL, "BLE_EFINDER_CHANNEL") = Some(ch);
    }
    let (tx, rx) = tokio::sync::oneshot::channel::<()>();
    *lock_or_recover(&ENGINE_STOP_TX, "ENGINE_STOP_TX") = Some(tx);
    let (ready_tx, ready_rx) = std::sync::mpsc::channel::<()>();

    let new_thread = std::thread::spawn(move || {
        rt_handle.block_on(async move {
            let mut session = olive_engine::efinder::start_external_finder(
                default_label,
                connector,
                engine_state,
                Some(telescope_handle),
                None,
            )
            .await;

            attach_mount_handle(session.mount_handle.clone());
            *lock_or_recover(&ENGINE_IS_RUNNING, "ENGINE_IS_RUNNING") =
                Some(session.is_running.clone());

            let _ = ready_tx.send(());
            let _ = rx.await;
            session.shutdown_async().await;
        });
    });

    finish_engine_startup(&lifecycle, ready_rx, new_thread, fn_name)
}

/// Starts External LX200 E-Finder mode on a background thread (no camera or plate solver).
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_start_external_finder(
    host: *const c_char,
    port: u16,
    lat: f64,
    lon: f64,
) -> bool {
    init_ios_logger();
    let host_str = unsafe { c_str_to_str(host) }.trim().to_string();
    if host_str.is_empty() || port == 0 {
        error!("olive_ios_start_external_finder: invalid host/port");
        return false;
    }
    let default_label = format!("{}:{}", host_str, port);
    let connector = olive_engine::efinder::tcp_efinder_connector(
        host_str,
        port,
        Some(build_ios_wifi_tcp_connector_with_timeout(
            olive_engine::efinder::EFINDER_TIMEOUT,
        )),
    );
    start_external_finder_ios(
        "olive_ios_start_external_finder",
        default_label,
        lat,
        lon,
        None,
        connector,
    )
}

/// Starts External LX200 E-Finder mode backed by a platform-driven BLE Nordic UART channel.
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_start_external_finder_ble(
    display_name: *const c_char,
    lat: f64,
    lon: f64,
) -> bool {
    init_ios_logger();
    let raw_label = unsafe { c_str_to_str(display_name) }.trim().to_string();
    let default_label = if raw_label.is_empty() {
        "Bluetooth".to_string()
    } else {
        raw_label
    };
    let channel = Arc::new(olive_engine::efinder::BleByteChannel::new());
    let connector = olive_engine::efinder::ble_efinder_connector(channel.clone());
    start_external_finder_ios(
        "olive_ios_start_external_finder_ble",
        default_label,
        lat,
        lon,
        Some(channel),
        connector,
    )
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_ble_lx200_open() -> bool {
    let ctrl = lock_or_recover(&LX200_CONTROLLER, "LX200_CONTROLLER").clone();
    let Some(ctrl) = ctrl else {
        return false;
    };
    *lock_or_recover(&BLE_LX200_SESSION, "BLE_LX200_SESSION") =
        Some(olive_engine::telescope_server::Lx200ByteSession::new(ctrl));
    true
}

/// Feeds incoming BLE NUS RX bytes into the active LX200 byte session.
/// Returns `>= 0` response byte count written to `out_ptr`, or `-1` if closed/overflowed.
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_ble_lx200_feed(
    in_ptr: *const u8,
    in_len: usize,
    out_ptr: *mut u8,
    out_cap: usize,
) -> i32 {
    let input = if in_len == 0 || in_ptr.is_null() {
        &[]
    } else {
        unsafe { std::slice::from_raw_parts(in_ptr, in_len) }
    };
    let reply = {
        let mut guard = lock_or_recover(&BLE_LX200_SESSION, "BLE_LX200_SESSION");
        let Some(sess) = guard.as_mut() else {
            return -1;
        };
        match sess.feed(input) {
            Some(r) => r,
            None => {
                *guard = None;
                return -1;
            }
        }
    };
    if reply.is_empty() {
        return 0;
    }
    if out_ptr.is_null() || reply.len() > out_cap {
        return -1;
    }
    unsafe {
        std::ptr::copy_nonoverlapping(reply.as_ptr(), out_ptr, reply.len());
    }
    reply.len() as i32
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_ble_lx200_close() {
    *lock_or_recover(&BLE_LX200_SESSION, "BLE_LX200_SESSION") = None;
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_ble_efinder_connected() {
    if let Some(ch) = lock_or_recover(&BLE_EFINDER_CHANNEL, "BLE_EFINDER_CHANNEL").as_ref() {
        ch.mark_connected();
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_ble_efinder_push_rx(data: *const u8, len: usize) {
    if len == 0 || data.is_null() {
        return;
    }
    let slice = unsafe { std::slice::from_raw_parts(data, len) };
    if let Some(ch) = lock_or_recover(&BLE_EFINDER_CHANNEL, "BLE_EFINDER_CHANNEL").as_ref() {
        ch.push_rx(slice);
    }
}

/// Blocks until outgoing BLE TX bytes are available (at most `max_len`), writing into `out_ptr`.
/// Returns byte count (`> 0`), or `-1` once closed.
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_ble_efinder_pop_tx(out_ptr: *mut u8, max_len: usize) -> i32 {
    if out_ptr.is_null() || max_len == 0 {
        return -1;
    }
    let ch = lock_or_recover(&BLE_EFINDER_CHANNEL, "BLE_EFINDER_CHANNEL").clone();
    let Some(ch) = ch else {
        return -1;
    };
    let Some(chunk) = ch.pop_tx(max_len) else {
        return -1;
    };
    unsafe {
        std::ptr::copy_nonoverlapping(chunk.as_ptr(), out_ptr, chunk.len());
    }
    chunk.len() as i32
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_ble_efinder_disconnected() {
    if let Some(ch) = lock_or_recover(&BLE_EFINDER_CHANNEL, "BLE_EFINDER_CHANNEL").as_ref() {
        ch.close();
    }
}

/// Signals the engine and control/telescope servers to stop, detaches the active camera,
/// and joins the coordinator and mount teardown synchronously.
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_stop_engine() {
    let lifecycle = lock_or_recover(&ENGINE_LIFECYCLE_LOCK, "ENGINE_LIFECYCLE_LOCK");
    stop_engine_locked(&lifecycle);
}

/// Returns the current `EngineStateData` serialized as JSON.
/// Caller must free the returned pointer with [`olive_ios_free_string`].
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_get_engine_stats() -> *mut c_char {
    let state_lock = ENGINE_STATE.lock().unwrap();
    let json_str = if let Some(state) = state_lock.as_ref() {
        if let Ok(guard) = state.read() {
            serde_json::to_string(&*guard).unwrap_or_else(|_| "{}".to_string())
        } else {
            "{}".to_string()
        }
    } else {
        "{}".to_string()
    };
    str_to_c_char_ptr(&json_str)
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_set_hfr_enabled(enabled: bool) {
    if let Some(state_arc) = ENGINE_STATE.lock().unwrap().as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.hfr_enabled = enabled;
        }
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_set_engine_sigma(sigma: f32) {
    if let Some(state_arc) = ENGINE_STATE.lock().unwrap().as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.current_sigma = Some(sigma);
        }
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_set_engine_strict_match(strict: bool) {
    if let Some(state_arc) = ENGINE_STATE.lock().unwrap().as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.strict_match = strict;
        }
    }
}

// --- Camera Parameter Controls ---

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_set_camera_exposure(exposure_us: i32) {
    if let Some(cam) = CAMERA.lock().unwrap().as_ref() {
        cam.set_exposure(exposure_us);
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_get_camera_exposure() -> i32 {
    if let Some(cam) = CAMERA.lock().unwrap().as_ref() {
        cam.get_exposure()
    } else {
        250_000
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_set_camera_gain(gain: f32) {
    if let Some(cam) = CAMERA.lock().unwrap().as_ref() {
        cam.set_gain(gain);
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_get_camera_gain() -> f32 {
    if let Some(cam) = CAMERA.lock().unwrap().as_ref() {
        cam.get_gain()
    } else {
        100.0
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_get_camera_gain_range(
    min_gain: *mut f32,
    max_gain: *mut f32,
    default_gain: *mut f32,
) {
    let (min_g, max_g, def_g) = if let Some(cam) = CAMERA.lock().unwrap().as_ref() {
        cam.get_gain_range()
    } else {
        (50.0, 3200.0, 3200.0)
    };
    unsafe {
        if !min_gain.is_null() {
            *min_gain = min_g;
        }
        if !max_gain.is_null() {
            *max_gain = max_g;
        }
        if !default_gain.is_null() {
            *default_gain = def_g;
        }
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_set_camera_focus(distance: f32) {
    if let Some(cam) = CAMERA.lock().unwrap().as_ref() {
        cam.set_focus(distance);
    }
    if let Some(state_arc) = ENGINE_STATE.lock().unwrap().as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.focus = Some(distance);
        }
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_get_camera_focus() -> f32 {
    if let Some(cam) = CAMERA.lock().unwrap().as_ref() {
        cam.get_focus().unwrap_or(OPTICAL_INFINITY_FOCUS)
    } else {
        OPTICAL_INFINITY_FOCUS
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_set_camera_zoom(zoom: f32) {
    if let Some(cam) = CAMERA.lock().unwrap().as_ref() {
        cam.set_zoom(zoom);
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_get_camera_zoom() -> f32 {
    if let Some(cam) = CAMERA.lock().unwrap().as_ref() {
        cam.get_zoom().unwrap_or(1.0)
    } else {
        1.0
    }
}

// --- Frame Extraction ---

/// Copies the latest grayscale capture as RGBA8888 into `buffer` prefixed with a little-endian
/// 8-byte header (`[width: u32, height: u32]`).
///
/// Returns the frame's Unix epoch timestamp in ms:
/// - `0` if no frame is available or `capacity` is too small
/// - `<= last_timestamp_ms` if no newer frame has arrived (buffer untouched)
/// - `> last_timestamp_ms` when a new frame has been written
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_get_latest_frame_into(
    buffer: *mut u8,
    capacity: usize,
    last_timestamp_ms: i64,
) -> i64 {
    if buffer.is_null() || capacity < 8 {
        return 0;
    }

    if let Some(cam) = CAMERA.lock().unwrap().as_ref() {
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

            // RGBA requires 4 bytes per pixel + 8 bytes header (width, height)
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
            if capacity >= req_len {
                unsafe {
                    let slice = std::slice::from_raw_parts_mut(buffer, capacity);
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
                }
                return img_ts_ms;
            } else {
                let should_warn = {
                    let mut last = LAST_BUFFER_WARN.lock().unwrap_or_else(|e| e.into_inner());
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
                        "Provided buffer is too small. Need {}, got {}",
                        req_len, capacity
                    );
                }
            }
        }
    }
    0
}

// --- Telescope & Ephemeris Controls ---

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_set_goto_target(ra: f64, dec: f64, epoch: f64, is_lunar: bool) {
    if let Some(state_arc) = lock_or_recover(&ENGINE_STATE, "ENGINE_STATE").as_ref()
        && let Ok(mut state) = state_arc.write()
    {
        state.requested_target_ra = Some(ra);
        state.requested_target_dec = Some(dec);
        state.requested_target_epoch = Some(epoch);
        state.requested_target_lunar = is_lunar;
        state.requested_target_clear = false;
        state.mount_clear_dispatched = false;
        info!(
            "Target slew requested via iOS C-ABI: RA={}, Dec={}, Epoch={}, lunar={}",
            ra, dec, epoch, is_lunar
        );
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_clear_goto_target() {
    let mount = lock_or_recover(&MOUNT_HANDLE, "MOUNT_HANDLE").clone();
    let Some(state_arc) = lock_or_recover(&ENGINE_STATE, "ENGINE_STATE").clone() else {
        if let Some(ref handle) = mount {
            handle.clear_target();
        }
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
        info!("Target slew cleared via iOS C-ABI");
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_set_align_target_pixel(x: f64, y: f64) {
    if let Some(state_arc) = ENGINE_STATE.lock().unwrap().as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.pending_target_pixel_cmd =
                Some(olive_engine::engine::TargetPixelCommand::Set(x, y));
            info!("Align target pixel requested via iOS C-ABI: ({}, {})", x, y);
        }
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_clear_align_target_pixel() {
    if let Some(state_arc) = ENGINE_STATE.lock().unwrap().as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.pending_target_pixel_cmd = Some(olive_engine::engine::TargetPixelCommand::Clear);
            info!("Clear align target pixel requested via iOS C-ABI");
        }
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_sync_telescope() {
    if let Some(state_arc) = ENGINE_STATE.lock().unwrap().as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.requested_sync = true;
            info!("Sync telescope requested via iOS C-ABI");
        }
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_sync_telescope_to_target(ra: f64, dec: f64) {
    if let Some(state_arc) = ENGINE_STATE.lock().unwrap().as_ref() {
        if let Ok(mut state) = state_arc.write() {
            state.requested_sync_coords = Some((ra, dec));
            state.requested_sync = true;
            info!(
                "Sync telescope to target ({}, {}) requested via iOS C-ABI",
                ra, dec
            );
        }
    }
}

/// Connects to the Wi-Fi mount (`protocol`: `"ioptron" | "skywatcher" | "celestron" | "lx200" | "alpaca"`, `port > 0`).
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_configure_mount(
    protocol: *const c_char,
    host: *const c_char,
    port: u16,
) {
    if protocol.is_null() || host.is_null() || port == 0 {
        warn!("Ignoring invalid iOS mount config (null protocol/host or port=0)");
        return;
    }
    let Ok(protocol_str) = unsafe { CStr::from_ptr(protocol) }.to_str() else {
        warn!("Ignoring invalid UTF-8 mount protocol in olive_ios_configure_mount");
        return;
    };
    let Some(parsed_protocol) = MountProtocol::parse(protocol_str) else {
        warn!("Ignoring unknown iOS mount protocol {:?}", protocol_str);
        return;
    };
    let Ok(raw_host) = unsafe { CStr::from_ptr(host) }.to_str() else {
        warn!("Ignoring invalid UTF-8 mount host in olive_ios_configure_mount");
        return;
    };
    let host_str = raw_host.trim().to_string();
    if host_str.is_empty() {
        warn!("Ignoring empty mount host in olive_ios_configure_mount");
        return;
    }
    let Some(mount) = lock_or_recover(&MOUNT_HANDLE, "MOUNT_HANDLE").clone() else {
        warn!("olive_ios_configure_mount called but MOUNT_HANDLE is not initialized");
        return;
    };
    mount.configure(Some(MountConfig::new(parsed_protocol, host_str, port)));
}

fn with_mount_handle(f: impl FnOnce(&MountHandle)) {
    let handle = lock_or_recover(&MOUNT_HANDLE, "MOUNT_HANDLE").clone();
    if let Some(ref mount) = handle {
        f(mount);
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_disconnect_mount() {
    with_mount_handle(|m| m.configure(None));
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_abort_mount_slew() {
    with_mount_handle(|m| m.abort());
}

/// Drives manual directional slewing (`axis*_dir` in `-1..=1`, `speed` in `1..=9`; `0` stops)
/// and renews the native dead-man watchdog while held.
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_manual_mount_slew(axis1_dir: i8, axis2_dir: i8, speed: u8) {
    with_mount_handle(|m| {
        m.manual_slew(
            axis1_dir.clamp(-1, 1),
            axis2_dir.clamp(-1, 1),
            speed.min(MANUAL_SLEW_MAX_SPEED),
        );
    });
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_stop_manual_mount_slew() {
    with_mount_handle(|m| m.stop_manual_slew());
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_set_mount_zero_position() {
    with_mount_handle(|m| m.set_zero_position());
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_goto_mount_zero_position() {
    with_mount_handle(|m| m.goto_zero_position());
}

#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_search_mount_zero_position() {
    with_mount_handle(|m| m.search_zero_position());
}

/// Synchronously signals mount suspension on iOS background entry.
/// Returns a non-zero epoch when enabled (pass to [`olive_ios_wait_mount_suspended`]), or `0` if disabled.
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_begin_suspend_mount() -> u64 {
    let handle = lock_or_recover(&MOUNT_HANDLE, "MOUNT_HANDLE").clone();
    handle.map_or(0, |mount| mount.begin_suspend())
}

/// Blocks up to `timeout_ms` until the mount thread has halted active motion/host tracking and closed its socket.
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_wait_mount_suspended(epoch: u64, timeout_ms: u64) -> bool {
    let handle = lock_or_recover(&MOUNT_HANDLE, "MOUNT_HANDLE").clone();
    let suspended = handle
        .is_none_or(|mount| mount.wait_until_suspended(epoch, Duration::from_millis(timeout_ms)));
    if !suspended {
        warn!(
            "Mount controller did not finish suspending within {} ms",
            timeout_ms
        );
    }
    suspended
}

/// Synchronously resumes mount connectivity when iOS returns to foreground.
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_resume_mount() {
    with_mount_handle(|m| m.resume_connection());
}

// --- Ephemeris (Planets, Asteroids, Comets) ---

#[derive(serde::Serialize)]
struct EphemerisObj {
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

fn resolve_bsp_path(bsp_path: *const c_char) -> String {
    let bsp_path_str = unsafe { c_str_to_str(bsp_path) };
    if !bsp_path_str.is_empty() && std::path::Path::new(bsp_path_str).exists() {
        return bsp_path_str.to_string();
    }
    let bundle_dir = std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(|p| p.to_path_buf()))
        .unwrap_or_else(|| std::path::PathBuf::from("."));
    let candidate = bundle_dir.join("de421.bsp");
    if candidate.exists() {
        candidate.to_string_lossy().to_string()
    } else {
        "app/src/main/assets/de421.bsp".to_string()
    }
}

/// Computes planet/Moon positions as a JSON array. Panics are caught at the FFI boundary.
/// Caller must free the returned pointer with [`olive_ios_free_string`].
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_get_planets(
    bsp_path: *const c_char,
    time_ms: i64,
    latitude: f64,
    longitude: f64,
) -> *mut c_char {
    use chrono::{Datelike, TimeZone, Timelike};
    use starfield::jplephem::kernel::SpiceKernel;
    use starfield::time::Timescale;

    let actual_bsp = resolve_bsp_path(bsp_path);

    let result = std::panic::catch_unwind(|| {
        let mut kernel = SpiceKernel::open(&actual_bsp).map_err(|e| e.to_string())?;
        let ts = Timescale::default();

        let dt = chrono::Utc
            .timestamp_millis_opt(time_ms)
            .single()
            .ok_or("Invalid time")?;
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
                planets.push(EphemerisObj {
                    id,
                    catalog_label: "Planet".to_string(),
                    catalog_entry: common_name.to_string(),
                    ra: ra_hours * 15.0,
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
        Ok::<Vec<EphemerisObj>, String>(planets)
    });

    let json_str = match result {
        Ok(Ok(planets)) => serde_json::to_string(&planets).unwrap_or_else(|_| "[]".to_string()),
        _ => "[]".to_string(),
    };
    str_to_c_char_ptr(&json_str)
}

/// Computes asteroid positions and H-G magnitudes from `asteroids_json` as a JSON array.
/// Caller must free the returned pointer with [`olive_ios_free_string`].
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_get_asteroids(
    bsp_path: *const c_char,
    time_ms: i64,
    latitude: f64,
    longitude: f64,
    asteroids_json: *const c_char,
) -> *mut c_char {
    use chrono::{Datelike, TimeZone, Timelike};
    use starfield::constants::{C_AUDAY, GM_SUN};
    use starfield::jplephem::kernel::SpiceKernel;
    use starfield::jplephem_ext::SpiceKernelExt;
    use starfield::positions::Position;
    use starfield::time::Timescale;

    #[derive(serde::Deserialize)]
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

    let actual_bsp = resolve_bsp_path(bsp_path);
    let json_str = unsafe { c_str_to_str(asteroids_json) };

    let result = std::panic::catch_unwind(|| {
        let mut kernel = SpiceKernel::open(&actual_bsp).map_err(|e| e.to_string())?;
        let ts = Timescale::default();

        let dt = chrono::Utc
            .timestamp_millis_opt(time_ms)
            .single()
            .ok_or("Invalid time")?;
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

        let records: Vec<AsteroidRecord> = serde_json::from_str(json_str).unwrap_or_default();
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

            results.push(EphemerisObj {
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
                distance_au: None,
            });
        }

        Ok::<Vec<EphemerisObj>, String>(results)
    });

    let json_str = match result {
        Ok(Ok(asteroids)) => serde_json::to_string(&asteroids).unwrap_or_else(|_| "[]".to_string()),
        Ok(Err(e)) => {
            error!("Asteroids calculation error: {}", e);
            "[]".to_string()
        }
        Err(_) => {
            error!("Asteroids calculation panicked");
            "[]".to_string()
        }
    };
    str_to_c_char_ptr(&json_str)
}

/// Computes comet positions and magnitudes from `comets_json` as a JSON array.
/// Caller must free the returned pointer with [`olive_ios_free_string`].
#[unsafe(no_mangle)]
pub extern "C" fn olive_ios_get_comets(
    bsp_path: *const c_char,
    time_ms: i64,
    latitude: f64,
    longitude: f64,
    comets_json: *const c_char,
) -> *mut c_char {
    use chrono::{Datelike, TimeZone, Timelike};
    use starfield::constants::{C_AUDAY, GM_SUN};
    use starfield::jplephem::kernel::SpiceKernel;
    use starfield::jplephem_ext::SpiceKernelExt;
    use starfield::positions::Position;
    use starfield::time::Timescale;

    #[derive(serde::Deserialize)]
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

    let actual_bsp = resolve_bsp_path(bsp_path);
    let json_str = unsafe { c_str_to_str(comets_json) };

    let result = std::panic::catch_unwind(|| {
        let mut kernel = SpiceKernel::open(&actual_bsp).map_err(|e| e.to_string())?;
        let ts = Timescale::default();

        let dt = chrono::Utc
            .timestamp_millis_opt(time_ms)
            .single()
            .ok_or("Invalid time")?;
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

        let records: Vec<CometRecord> = serde_json::from_str(json_str).unwrap_or_default();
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

            results.push(EphemerisObj {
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
                distance_au: None,
            });
        }

        Ok::<Vec<EphemerisObj>, String>(results)
    });

    let json_str = match result {
        Ok(Ok(comets)) => serde_json::to_string(&comets).unwrap_or_else(|_| "[]".to_string()),
        Ok(Err(e)) => {
            error!("Comets calculation error: {}", e);
            "[]".to_string()
        }
        Err(_) => {
            error!("Comets calculation panicked");
            "[]".to_string()
        }
    };
    str_to_c_char_ptr(&json_str)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_c_string_conversion() {
        let orig = "Hello iOS";
        let c_ptr = str_to_c_char_ptr(orig);
        assert!(!c_ptr.is_null());
        let roundtrip = unsafe { c_str_to_str(c_ptr) };
        assert_eq!(orig, roundtrip);
        olive_ios_free_string(c_ptr);
    }

    #[test]
    fn test_stats_and_camera_getters_when_stopped() {
        let stats_ptr = olive_ios_get_engine_stats();
        let stats_str = unsafe { c_str_to_str(stats_ptr) };
        assert_eq!(stats_str, "{}");
        olive_ios_free_string(stats_ptr);

        assert_eq!(olive_ios_get_camera_focus(), OPTICAL_INFINITY_FOCUS);
        assert_eq!(olive_ios_get_camera_zoom(), 1.0);
        assert_eq!(olive_ios_get_camera_gain(), 100.0);
        assert_eq!(olive_ios_get_camera_exposure(), 250_000);
        let (mut min_g, mut max_g, mut def_g) = (0.0f32, 0.0f32, 0.0f32);
        olive_ios_get_camera_gain_range(&mut min_g, &mut max_g, &mut def_g);
        assert_eq!((min_g, max_g, def_g), (50.0, 3200.0, 3200.0));
    }

    #[test]
    fn test_asteroids_and_comets_empty_input() {
        let empty_json = CString::new("[]").unwrap();
        let bsp_path = CString::new("").unwrap();
        let ast_ptr = olive_ios_get_asteroids(
            bsp_path.as_ptr(),
            1700000000000,
            37.0,
            -122.0,
            empty_json.as_ptr(),
        );
        assert!(!ast_ptr.is_null());
        let ast_str = unsafe { c_str_to_str(ast_ptr) };
        assert_eq!(ast_str, "[]");
        olive_ios_free_string(ast_ptr);

        let comet_ptr = olive_ios_get_comets(
            bsp_path.as_ptr(),
            1700000000000,
            37.0,
            -122.0,
            empty_json.as_ptr(),
        );
        assert!(!comet_ptr.is_null());
        let comet_str = unsafe { c_str_to_str(comet_ptr) };
        assert_eq!(comet_str, "[]");
        olive_ios_free_string(comet_ptr);
    }
}
