// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import kotlin.math.round

/**
 * Typed persistence wrapper over [KeyValueStorage] for camera, catalog, observing-list,
 * location, and UI preferences. Also exposes `@Keep` string callbacks read/written by the
 * native Rust engine layer.
 */
class
SettingsManager(
    private val storage: KeyValueStorage,
    val defaultFocus: Float = 0.0f
) {
    var cameraSelection: String
        get() = storage.getString("camera_selection", "internal") ?: "internal"
        set(value) = storage.putString("camera_selection", value)

    var externalFinderHost: String
        get() = storage.getString("external_finder_host", DEFAULT_EFINDER_HOST)
            ?: DEFAULT_EFINDER_HOST
        set(value) = storage.putString("external_finder_host", value)

    var externalFinderPort: Int
        get() = storage.getInt("external_finder_port", DEFAULT_EFINDER_PORT)
        set(value) = storage.putInt("external_finder_port", value)

    var cameraSettingsMode: String
        get() = storage.getString("camera_settings_mode", "Auto") ?: "Auto"
        set(value) = storage.putString("camera_settings_mode", value)

    var guidanceMode: String
        get() = storage.getString("guidance_mode", "alt_az") ?: "alt_az"
        set(value) = storage.putString("guidance_mode", value)

    var lowPowerTimeoutSeconds: Int
        get() = storage.getInt("low_power_timeout_seconds", 60)
        set(value) = storage.putInt("low_power_timeout_seconds", value)

    val hasExplicitMotionSensorMode: Boolean
        get() = storage.contains("motion_sensor_mode")

    var motionSensorMode: Int
        get() {
            if (storage.contains("motion_sensor_mode")) {
                return storage.getInt("motion_sensor_mode", 0)
            }
            return if (cameraSelection == "internal") 3 else 0
        }
        set(value) = storage.putInt("motion_sensor_mode", value)

    var uvcFps: Int
        get() = storage.getInt("uvc_fps", 30)
        set(value) = storage.putInt("uvc_fps", value)

    var uvcFormat: String
        get() = storage.getString("uvc_format", "MJPEG") ?: "MJPEG"
        set(value) = storage.putString("uvc_format", value)

    var uvcWidth: Int
        get() = storage.getInt("uvc_width", 1920)
        set(value) = storage.putInt("uvc_width", value)

    var uvcHeight: Int
        get() = storage.getInt("uvc_height", 1080)
        set(value) = storage.putInt("uvc_height", value)

    var sensorMode: String
        get() = storage.getString("sensor_mode", "Processed") ?: "Processed"
        set(value) = storage.putString("sensor_mode", value)

    var downsampling: Int
        get() = storage.getInt("downsampling", 0)
        set(value) = storage.putInt("downsampling", value)

    var internalCameraId: String
        get() {
            val v = storage.getString("internal_camera_id", "0") ?: "0"
            // Normalize legacy sentinel values to the default rear camera ID.
            return if (v == "auto" || v == "demo") "0" else v
        }
        set(value) = storage.putString("internal_camera_id", value)

    var manualZoomRatio: Float
        get() = storage.getFloat("manual_zoom_ratio", 1.0f)
        set(value) = storage.putFloat("manual_zoom_ratio", value)

    var autoZoomRatio: Float
        get() = storage.getFloat("auto_zoom_ratio", 2.0f)
        set(value) = storage.putFloat("auto_zoom_ratio", value)

    var manualExposureUs: Float
        get() = storage.getFloat("manual_exposure_us", 33000f)
        set(value) = storage.putFloat("manual_exposure_us", value)

    var manualGain: Float
        get() = storage.getFloat("manual_gain", -1f)
        set(value) = storage.putFloat("manual_gain", value)

    var manualFocus: Float
        get() = storage.getFloat("manual_focus", defaultFocus)
        set(value) = storage.putFloat("manual_focus", value)

    var manualStarSensitivity: Float
        get() = storage.getFloat("manual_star_sensitivity", 50f)
        set(value) = storage.putFloat("manual_star_sensitivity", value)

    var manualUvcStacking: Int
        get() = storage.getInt("manual_uvc_stacking", 1)
        set(value) = storage.putInt("manual_uvc_stacking", value)

    var manualNoiseReduction: Int
        get() = storage.getInt("manual_noise_reduction", 0)
        set(value) = storage.putInt("manual_noise_reduction", value)

    var manualHotPixelMode: Int
        get() = storage.getInt("manual_hot_pixel_mode", 0)
        set(value) = storage.putInt("manual_hot_pixel_mode", value)

    var manualUvcBrightness: Int
        get() = storage.getInt("manual_uvc_brightness", 50)
        set(value) = storage.putInt("manual_uvc_brightness", value)

    var catalogSortBy: String
        get() = storage.getString("catalog_sort_by", "catalog ID") ?: "catalog ID"
        set(value) = storage.putString("catalog_sort_by", value)

    var catalogVisibilityFilter: String
        get() = storage.getString("catalog_visibility_filter", "Above Horizon") ?: "Above Horizon"
        set(value) = storage.putString("catalog_visibility_filter", value)

    var catalogMagLimit: Double?
        get() {
            return if (storage.contains("catalog_mag_limit")) {
                storage.getFloat("catalog_mag_limit", 0f).toDouble()
            } else {
                null
            }
        }
        set(value) {
            if (value != null) {
                storage.putFloat("catalog_mag_limit", value.toFloat())
            } else {
                storage.remove("catalog_mag_limit")
            }
        }

    var catalogTypeFilters: Set<String>
        get() {
            if (!storage.contains("catalog_type_filters")) {
                return DEFAULT_CATALOG_TYPE_FILTERS
            }
            val set = storage.getStringSet("catalog_type_filters", null)
                ?: return DEFAULT_CATALOG_TYPE_FILTERS
            // Migrate legacy "Double Star" filter label to "Multiple Star".
            if ("Double Star" in set) {
                val migrated = (set - "Double Star" + "Multiple Star").toSet()
                storage.putStringSet("catalog_type_filters", migrated)
                return migrated
            }
            return set.toSet()
        }
        set(value) = storage.putStringSet("catalog_type_filters", value.toSet())

    var catalogSelectedCategory: String
        get() = storage.getString("catalog_selected_category", "Nearest Objects")
            ?: "Nearest Objects"
        set(value) = storage.putString("catalog_selected_category", value)

    var lastSelectedObservingListId: Long
        get() = storage.getString("last_selected_observing_list_id", null)?.toLongOrNull() ?: -1L
        set(value) {
            if (value > 0L) {
                storage.putString("last_selected_observing_list_id", value.toString())
            } else {
                storage.remove("last_selected_observing_list_id")
            }
        }

    var listsSortBy: String
        get() = storage.getString("lists_sort_by", "list_order") ?: "list_order"
        set(value) = storage.putString("lists_sort_by", value)

    var listsVisibilityFilter: String
        get() = storage.getString("lists_visibility_filter", "All Objects") ?: "All Objects"
        set(value) = storage.putString("lists_visibility_filter", value)

    var listsObservedFilter: String
        get() = storage.getString("lists_observed_filter", "All") ?: "All"
        set(value) = storage.putString("lists_observed_filter", value)

    var landscapeKeyboardOnRight: Boolean
        get() = storage.getBoolean("landscape_keyboard_on_right", true)
        set(value) = storage.putBoolean("landscape_keyboard_on_right", value)

    var locationMode: String
        get() = storage.getString("location_mode", "Auto") ?: "Auto"
        set(value) = storage.putString("location_mode", value)

    fun saveLocation(latitude: Float, longitude: Float) {
        storage.putFloat("saved_latitude", latitude)
        storage.putFloat("saved_longitude", longitude)
    }

    val savedLocation: Pair<Double, Double>?
        get() {
            if (!storage.contains("saved_latitude") || !storage.contains("saved_longitude")) return null
            val lat = storage.getFloat("saved_latitude", 0f)
            val lon = storage.getFloat("saved_longitude", 0f)
            return if (lat in -90.0f..90.0f && lon in -180.0f..180.0f) {
                Pair(lat.toDouble(), lon.toDouble())
            } else null
        }

    var appTheme: String
        get() = storage.getString("app_theme", "red") ?: "red"
        set(value) = storage.putString("app_theme", value)

    var textSize: String
        get() = storage.getString("text_size", OliveTextSize.NORMAL.key) ?: OliveTextSize.NORMAL.key
        set(value) = storage.putString("text_size", value)

    var screenBrightnessOverride: Float?
        get() = storage.getFloat("screen_brightness_override", -1f)
            .takeIf { it.isFinite() && it >= 0f }
            ?.coerceIn(0.01f, 1f)
        set(value) {
            val sanitized = value?.takeIf { it.isFinite() }?.coerceIn(0.01f, 1f)
            if (sanitized != null) {
                storage.putFloat("screen_brightness_override", sanitized)
            } else {
                storage.remove("screen_brightness_override")
            }
        }

    var showLiveCamera: Boolean
        get() = storage.getBoolean("show_live_camera", true)
        set(value) = storage.putBoolean("show_live_camera", value)

    var fovCirclesMode: String
        get() = sanitizeFovCirclesMode(storage.getString("fov_circles_mode", FOV_MODE_OFF))
        set(value) = storage.putString("fov_circles_mode", sanitizeFovCirclesMode(value))

    var fovCirclesDeg: List<Float>
        get() = parseFovCirclesCsv(storage.getString("fov_circles_deg", DEFAULT_FOV_CIRCLES_CSV))
        set(value) = storage.putString("fov_circles_deg", formatFovCirclesCsv(value))

    var showMapPosition: Boolean
        get() = storage.getBoolean("show_map_position", true)
        set(value) = storage.putBoolean("show_map_position", value)

    var showSkyBackground: Boolean
        get() = storage.getBoolean("show_sky_background", false)
        set(value) = storage.putBoolean("show_sky_background", value)

    var showStats: Boolean
        get() = storage.getBoolean("show_stats", true)
        set(value) = storage.putBoolean("show_stats", value)

    var reverseLayout: Boolean
        get() = storage.getBoolean("reverse_layout", false)
        set(value) = storage.putBoolean("reverse_layout", value)

    var skyMapFov: Double
        get() = storage.getFloat("sky_map_fov", 60.0f).toDouble().coerceIn(0.5, 180.0)
        set(value) = storage.putFloat("sky_map_fov", value.toFloat())

    var mountControlEnabled: Boolean
        get() = storage.getBoolean("mount_control_enabled", false)
        set(value) = storage.putBoolean("mount_control_enabled", value)

    var mountType: String
        get() = SupportedMount.fromId(
            storage.getString("mount_type", SupportedMount.IOPTRON_WIFI.id)
        ).id
        set(value) = storage.putString("mount_type", SupportedMount.fromId(value).id)

    var mountUsbMode: Boolean
        get() = storage.getBoolean("mount_usb_mode", false)
        set(value) = storage.putBoolean("mount_usb_mode", value)

    fun getMountHost(mount: SupportedMount): String =
        storage.getString("mount_host_${mount.id}", null)
            ?.let(::validateMountHost)
            ?: mount.defaultHost

    fun setMountHost(mount: SupportedMount, host: String) {
        val valid = validateMountHost(host) ?: mount.defaultHost
        storage.putString("mount_host_${mount.id}", valid)
    }

    fun getMountPort(mount: SupportedMount): Int {
        val key = "mount_port_${mount.id}"
        val raw = if (storage.contains(key)) {
            storage.getInt(key, mount.defaultPort)
        } else {
            mount.defaultPort
        }
        return raw.takeIf { it in MOUNT_PORT_RANGE } ?: mount.defaultPort
    }

    fun setMountPort(mount: SupportedMount, port: Int) {
        val valid = port.takeIf { it in MOUNT_PORT_RANGE } ?: mount.defaultPort
        storage.putInt("mount_port_${mount.id}", valid)
    }

    var mountManualSpeed: Int
        get() = storage.getInt("mount_manual_speed", MOUNT_DEFAULT_MANUAL_SPEED)
            .takeIf { it in MOUNT_MANUAL_SPEED_RANGE } ?: MOUNT_DEFAULT_MANUAL_SPEED
        set(value) = storage.putInt(
            "mount_manual_speed",
            value.coerceIn(MOUNT_MANUAL_SPEED_RANGE)
        )

    var externalFinderTransport: String
        get() = sanitizeEfinderTransport(
            storage.getString("external_finder_transport", EFINDER_TRANSPORT_WIFI)
        )
        set(value) = storage.putString(
            "external_finder_transport",
            sanitizeEfinderTransport(value)
        )

    private fun sanitizeEfinderTransport(value: String?): String = when (value) {
        EFINDER_TRANSPORT_BLE, EFINDER_TRANSPORT_SPP -> value
        else -> EFINDER_TRANSPORT_WIFI
    }

    var externalFinderSppDeviceId: String
        get() = storage.getString("external_finder_spp_device_id", "") ?: ""
        set(value) = storage.putString("external_finder_spp_device_id", value.trim())

    /* Native layer callbacks (JNI / FFI); ignores phone IMU calibration keys when an external USB camera is selected */
    @Keep
    fun getString(key: String): String? {
        if (key == "imu_calibration" && cameraSelection == "external") {
            return null
        }
        return storage.getString(key)
    }

    @Keep
    @Suppress("unused")
    fun setString(key: String, value: String) {
        if (key == "imu_calibration" && cameraSelection == "external") {
            return
        }
        storage.putString(key, value)
    }

    @Keep
    fun removeString(key: String) = storage.remove(key)

    companion object {
        const val DEFAULT_EFINDER_HOST = "192.168.4.1"
        const val DEFAULT_EFINDER_PORT = 4030
        const val EFINDER_TRANSPORT_WIFI = "wifi"
        const val EFINDER_TRANSPORT_BLE = "ble"
        const val EFINDER_TRANSPORT_SPP = "spp"
        const val FOV_MODE_OFF = "off"
        const val FOV_MODE_SOLVING = "solving"
        const val FOV_MODE_ALWAYS = "always"
        const val MAX_FOV_CIRCLES = 5
        const val MAX_FOV_CIRCLE_DEG = 9.9f
        const val DEFAULT_FOV_CIRCLES_CSV = "0.5,2.0,4.0"

        fun sanitizeFovCirclesMode(mode: String?): String = when (mode) {
            FOV_MODE_ALWAYS, FOV_MODE_SOLVING, FOV_MODE_OFF -> mode
            else -> FOV_MODE_OFF
        }

        fun sanitizeFovCircleDeg(value: Float): Float {
            if (!value.isFinite() || value <= 0f) return 0f
            return round(value.coerceIn(0f, MAX_FOV_CIRCLE_DEG) * 10f) / 10f
        }

        fun normalizeFovCircles(values: Iterable<Float>): List<Float> =
            values.asSequence()
                .map { sanitizeFovCircleDeg(it) }
                .filter { it >= 0.1f }
                .distinct()
                .sorted()
                .take(MAX_FOV_CIRCLES)
                .toList()

        fun parseFovCirclesCsv(csv: String?): List<Float> {
            if (csv.isNullOrBlank()) return emptyList()
            return normalizeFovCircles(
                csv.split(',').mapNotNull { it.trim().toFloatOrNull() }
            )
        }

        fun formatFovCirclesCsv(values: Iterable<Float>): String =
            normalizeFovCircles(values).joinToString(",") { v ->
                val tenths = round(v * 10f).toInt()
                "${tenths / 10}.${tenths % 10}"
            }
    }
}
