// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.ui.graphics.ImageBitmap

class LatestFrame(
    val timestamp: Long,
    val imageBitmap: ImageBitmap
)

/**
 * Platform bridge between shared Compose/Kotlin code and the native camera, plate-solving,
 * Wi-Fi mount control, and DE421/Keplerian ephemeris engine. Stats, camera lists, and ephemeris
 * responses are JSON-encoded strings; GoTo/sync coordinates are in J2000 degrees.
 */
interface EngineBridge {
    fun startNativeCameraEngine(
        motionSensorMode: Int,
        sensorMode: String,
        internalCameraId: String,
        downsampleMode: Int,
        lat: Double,
        lon: Double,
        settingsManager: SettingsManager,
        autoMode: Boolean,
        initialZoom: Float = 1.0f
    )

    fun startExternalCameraEngine(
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

    fun startExternalFinderEngine(
        host: String,
        port: Int,
        lat: Double,
        lon: Double
    ) {
    }

    fun startExternalFinderBleEngine(
        displayName: String,
        lat: Double,
        lon: Double
    ) {
    }

    fun stopEngine()
    fun getEngineStats(): String
    fun setNativeCameraExposure(exposureUs: Int)
    fun setNativeCameraGain(gain: Float)
    fun setNativeCameraFocus(distance: Float)
    fun setNativeCameraNoiseReduction(mode: Int)
    fun getNativeCameraExposure(): Int
    fun getNativeCameraGainRange(): FloatArray?
    fun getNativeCameraGain(): Float
    fun getNativeCameraNoiseReduction(): Int
    fun getNativeCameraBrightnessRange(): IntArray?
    fun getNativeCameraBrightness(): Int
    fun setNativeCameraBrightness(brightness: Int)
    fun setNativeCameraZoomRatio(zoom: Float)
    fun getNativeCameraZoomRatio(): Float
    fun getNativeCameraFocus(): Float
    fun getNativeCameraSupportedHotPixelModes(): IntArray
    fun setNativeCameraHotPixelMode(mode: Int)
    fun getNativeCameraHotPixelMode(): Int
    fun getAvailableInternalCameras(): String
    fun getAvailableExternalCameraFormats(): String = ""
    fun getLatestFrame(lastTimestamp: Long): LatestFrame?
    fun setHfrEnabled(enabled: Boolean)
    fun setEngineSigma(sigma: Float)
    fun setEngineStrictMatch(strict: Boolean)
    fun updateUvcStacking(frames: Int)
    fun getPlanets(bspPath: String, timeMs: Long, lat: Double, lon: Double): String
    fun getAsteroids(
        bspPath: String,
        timeMs: Long,
        lat: Double,
        lon: Double,
        asteroidsJson: String
    ): String

    fun getComets(
        bspPath: String,
        timeMs: Long,
        lat: Double,
        lon: Double,
        jsonArray: String
    ): String

    fun setGoToTarget(ra: Double, dec: Double, epoch: Double, isLunar: Boolean = false)
    fun clearGoToTarget()
    fun setAlignTargetPixel(x: Double, y: Double)
    fun clearAlignTargetPixel()
    fun syncTelescope()
    fun syncTelescopeToTarget(ra: Double, dec: Double)

    /** Connects to a Wi-Fi mount using a canonical [SupportedMount.id] `protocol`. */
    fun configureMount(protocol: String, host: String, port: Int)

    /** Connects to a USB-serial mount using a canonical [SupportedMount.id] `protocol` and `"vid:pid"`. */
    fun configureMountSerial(protocol: String, device: String) {}
    fun disconnectMount()
    fun abortMountSlew()

    /**
     * Drives manual directional slewing (`axis1Dir`/`axis2Dir` in `-1..1`, `speed` in `1..9`);
     * callers must re-send periodically while held to renew the native dead-man timer.
     */
    fun manualMountSlew(axis1Dir: Int, axis2Dir: Int, speed: Int)
    fun stopManualMountSlew()
    fun setMountZeroPosition()
    fun gotoMountZeroPosition()
    fun searchMountZeroPosition()
}
