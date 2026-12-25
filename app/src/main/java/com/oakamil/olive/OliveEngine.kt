// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.annotation.Keep
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * JNI bridge to the native Rust engine (`libolive_jni.so`, implemented in `app/src/main/rust/src/lib.rs`).
 *
 * Exposes engine/camera lifecycle, Camera2 and UVC controls, direct-ByteBuffer frame transfer,
 * LX200/ASCOM Alpaca telescope protocol handoff, Wi-Fi mount control, and JPL ephemeris queries.
 */
object OliveEngine : EngineBridge {
    init {
        System.loadLibrary("olive_jni")
    }

    private const val MAX_ADDRS_PER_NETWORK = 2
    private const val MOUNT_WIFI_LOCK_TAG = "OliveMountLowLatencyWifiLock"

    private val wifiLockMutex = Any()
    private var mountWifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var appContext: Context? = null

    fun initAppContext(context: Context) {
        appContext = context.applicationContext
    }

    private fun acquireMountWifiLock() {
        val ctx = appContext ?: return
        if (!ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI)) return
        synchronized(wifiLockMutex) {
            val existing = mountWifiLock
            if (existing != null) {
                if (!existing.isHeld) {
                    runCatching { existing.acquire() }
                        .onFailure {
                            Log.w(
                                "OliveEngine",
                                "Unable to acquire low-latency Wi-Fi lock",
                                it
                            )
                        }
                }
                return
            }
            val wifiManager = ctx.getSystemService(WifiManager::class.java) ?: return
            try {
                mountWifiLock = wifiManager.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                    MOUNT_WIFI_LOCK_TAG
                ).apply {
                    setReferenceCounted(false)
                    acquire()
                }
            } catch (e: Exception) {
                Log.w("OliveEngine", "Unable to acquire low-latency Wi-Fi lock", e)
                mountWifiLock = null
            }
        }
    }

    internal fun releaseMountWifiLock() {
        synchronized(wifiLockMutex) {
            mountWifiLock?.let { lock ->
                try {
                    if (lock.isHeld) {
                        lock.release()
                    }
                } catch (e: Exception) {
                    Log.w("OliveEngine", "Error releasing low-latency Wi-Fi lock", e)
                }
            }
            mountWifiLock = null
        }
    }

    @Suppress("DEPRECATION")
    private fun activePhysicalLanNetworks(cm: ConnectivityManager): List<Network> =
        cm.allNetworks.filter { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@filter false
            (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        }

    /**
     * Resolves [host] on active physical (non-VPN) Wi-Fi / Ethernet networks.
     * Returns `null` when no physical LAN network is active, or `"<networkHandle>|<ip>"` entries
     * (empty if DNS failed on the active LAN network).
     */
    @Keep
    @Suppress("unused")
    @JvmStatic
    fun resolveWifiTargets(host: String): Array<String>? {
        val cm = appContext?.getSystemService(ConnectivityManager::class.java) ?: return null
        val lanNetworks = activePhysicalLanNetworks(cm)
        if (lanNetworks.isEmpty()) return null

        val results = mutableListOf<String>()
        for (network in lanNetworks) {
            val addresses = runCatching { network.getAllByName(host) }.getOrNull() ?: continue
            val handle = network.networkHandle
            for (addr in addresses.take(MAX_ADDRS_PER_NETWORK)) {
                val ip = addr.hostAddress ?: continue
                results.add("$handle|$ip")
            }
        }
        return results.toTypedArray()
    }

    /**
     * Binds a Rust-owned socket [fd] to the physical Wi-Fi / Ethernet network identified by [netHandle].
     * Uses `adoptFd` + `detachFd` in `finally` so `fdsan` and `CloseGuard` never close [fd].
     */
    @Keep
    @Suppress("unused")
    @JvmStatic
    fun bindFdToWifiNetwork(netHandle: Long, fd: Int): Boolean {
        val cm = appContext?.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = activePhysicalLanNetworks(cm).firstOrNull { it.networkHandle == netHandle }
            ?: return false
        val pfd = ParcelFileDescriptor.adoptFd(fd)
        return try {
            network.bindSocket(pfd.fileDescriptor)
            true
        } finally {
            pfd.detachFd()
        }
    }

    @Keep
    @Suppress("unused")
    @JvmStatic
    fun usbSerialOpen(vidPid: String, baud: Int): Int {
        val ctx = appContext ?: return -1
        return UsbSerialMountBridge.open(ctx, vidPid, baud)
    }

    @Keep
    @Suppress("unused")
    @JvmStatic
    fun usbSerialWrite(handle: Int, data: ByteArray, timeoutMs: Int): Boolean =
        UsbSerialMountBridge.write(handle, data, timeoutMs)

    @Keep
    @Suppress("unused")
    @JvmStatic
    fun usbSerialRead(handle: Int, timeoutMs: Int): ByteArray? =
        UsbSerialMountBridge.read(handle, timeoutMs)

    @Keep
    @Suppress("unused")
    @JvmStatic
    fun usbSerialClose(handle: Int) {
        UsbSerialMountBridge.close(handle)
    }

    // Must remain an instance method on `object OliveEngine` (do not add `@JvmStatic`) so JNI
    // receives `OliveEngine.INSTANCE` and caches `OliveEngine.class` via `get_object_class`.
    external fun initJni(filesDir: String)

    external override fun startNativeCameraEngine(
        motionSensorMode: Int,
        sensorMode: String,
        internalCameraId: String,
        downsampleMode: Int,
        lat: Double,
        lon: Double,
        settingsManager: SettingsManager,
        autoMode: Boolean,
        initialZoom: Float
    )

    external override fun startExternalCameraEngine(
        width: Int,
        height: Int,
        motionSensorMode: Int,
        downsampleMode: Int,
        lat: Double,
        lon: Double,
        settingsManager: SettingsManager,
        autoMode: Boolean,
        uvcFps: Int,
        uvcWrapper: UvcCameraHandler?
    )

    external fun pushExternalUvcFrame(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        timestamp: Long
    )

    // Native libuvc workarounds taking UVCCamera's raw mNativePtr (see Rust lib.rs).
    external fun disableUvcStatusCallback(nativePtr: Long): Boolean
    external fun prepareUvcRelease(nativePtr: Long, wasStreaming: Boolean): Boolean

    private external fun nativeStopEngine()

    override fun stopEngine() {
        try {
            nativeStopEngine()
        } finally {
            releaseMountWifiLock()
            UsbSerialMountBridge.closeAll()
        }
    }

    external override fun getEngineStats(): String
    external override fun setNativeCameraExposure(exposureUs: Int)
    external override fun setNativeCameraGain(gain: Float)
    external override fun setNativeCameraFocus(distance: Float)
    external override fun setNativeCameraNoiseReduction(mode: Int)
    external override fun getNativeCameraExposure(): Int
    external override fun getNativeCameraGainRange(): FloatArray?
    external override fun getNativeCameraGain(): Float
    external override fun getNativeCameraNoiseReduction(): Int
    external override fun getNativeCameraBrightnessRange(): IntArray?
    external override fun getNativeCameraBrightness(): Int
    external override fun setNativeCameraBrightness(brightness: Int)
    external override fun setNativeCameraZoomRatio(zoom: Float)
    external override fun getNativeCameraZoomRatio(): Float
    external override fun getNativeCameraFocus(): Float
    external override fun getNativeCameraSupportedHotPixelModes(): IntArray
    external override fun setNativeCameraHotPixelMode(mode: Int)
    external override fun getNativeCameraHotPixelMode(): Int
    external override fun getAvailableInternalCameras(): String

    /**
     * Copies the latest grayscale frame expanded to RGBA_8888 into a direct [ByteBuffer]
     * using the layout `[width: u32 LE][height: u32 LE][RGBA pixels...]`.
     * Returns the frame timestamp in ms, or <= [lastTimestamp] / 0 when no newer frame is ready.
     */
    external fun getLatestFrameInto(buffer: ByteBuffer, lastTimestamp: Long): Long

    // Reused across polls; expected to be called from a single consumer thread/coroutine.
    private var frameBuffer: ByteBuffer? = null

    override fun getLatestFrame(lastTimestamp: Long): LatestFrame? {
        val targetSize = 52 * 1024 * 1024
        if (frameBuffer == null || frameBuffer!!.capacity() < targetSize) {
            frameBuffer = ByteBuffer.allocateDirect(targetSize).order(ByteOrder.LITTLE_ENDIAN)
        }
        val buffer = frameBuffer ?: return null

        val ts = getLatestFrameInto(buffer, lastTimestamp)
        if (ts <= 0L || ts <= lastTimestamp) return null

        buffer.rewind()
        val width = buffer.int
        val height = buffer.int
        val pixelCount = width * height
        if (pixelCount !in 1..25000000) return null

        val bitmap = createBitmap(width, height)
        bitmap.copyPixelsFromBuffer(buffer)
        return LatestFrame(ts, bitmap.asImageBitmap())
    }

    external override fun setHfrEnabled(enabled: Boolean)
    external override fun setEngineSigma(sigma: Float)
    external override fun setEngineStrictMatch(strict: Boolean)
    external override fun updateUvcStacking(frames: Int)
    external fun processTelescopeData(data: ByteArray): ByteArray?
    external fun resetTelescopeServer()

    // Transfers ownership of a detached POSIX socket fd to the native Alpaca server (Rust closes it).
    external fun handleAlpacaConnection(fd: Int)
    external fun handleAlpacaConnectionV6(fd: Int)
    external override fun getPlanets(
        bspPath: String,
        timeMs: Long,
        lat: Double,
        lon: Double
    ): String

    external override fun getAsteroids(
        bspPath: String,
        timeMs: Long,
        lat: Double,
        lon: Double,
        asteroidsJson: String
    ): String

    external override fun getComets(
        bspPath: String,
        timeMs: Long,
        lat: Double,
        lon: Double,
        jsonArray: String
    ): String

    external override fun setGoToTarget(ra: Double, dec: Double, epoch: Double, isLunar: Boolean)
    external override fun clearGoToTarget()
    external override fun setAlignTargetPixel(x: Double, y: Double)
    external override fun clearAlignTargetPixel()
    external override fun syncTelescope()
    external override fun syncTelescopeToTarget(ra: Double, dec: Double)
    private external fun nativeConfigureMount(
        protocol: String,
        host: String,
        port: Int
    ): Boolean

    private external fun nativeDisconnectMount()

    override fun configureMount(
        protocol: String,
        host: String,
        port: Int
    ) {
        acquireMountWifiLock()
        if (!nativeConfigureMount(protocol, host, port)) {
            releaseMountWifiLock()
        }
    }

    override fun configureMountSerial(protocol: String, device: String) {
        releaseMountWifiLock()
        nativeConfigureMount(protocol, device, 0)
    }

    override fun disconnectMount() {
        try {
            nativeDisconnectMount()
        } finally {
            releaseMountWifiLock()
        }
    }

    external override fun abortMountSlew()
    external override fun manualMountSlew(axis1Dir: Int, axis2Dir: Int, speed: Int)
    external override fun stopManualMountSlew()
    external override fun setMountZeroPosition()
    external override fun gotoMountZeroPosition()
    external override fun searchMountZeroPosition()
}
