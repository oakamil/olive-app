// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

enum class EngineStatus(val rawValue: String) {
    IDLE("Idle"),
    SOLVING("Solving"),
    SLEWING("Slewing"),
    CAMERA_MODE("Camera Mode"),
    CALIBRATING("Calibrating"),
    CALIBRATING_FOCUS("Calibrating Focus");

    companion object {
        fun fromRaw(status: String): EngineStatus? = entries.find { it.rawValue == status }
    }
}

/** Connection, calibration, and motion state reported by the native mount controller. */
enum class MountUiState(val rawValue: String) {
    DISABLED("Disabled"),
    CONNECTING("Connecting"),
    CONNECTED("Connected"),
    NEEDS_CALIBRATION("NeedsCalibration"),
    CALIBRATING("Calibrating"),
    AT_ZERO("AtZero"),
    PARKED("Parked"),
    SLEWING("Slewing"),
    TRACKING("Tracking"),
    AUTO_CENTERING("AutoCentering"),
    RECONNECTING("Reconnecting");

    val isEnabled: Boolean
        get() = this != DISABLED

    val isSlewActive: Boolean
        get() = this == SLEWING || this == CALIBRATING

    val isConnecting: Boolean
        get() = this == CONNECTING || this == RECONNECTING

    val isWarning: Boolean
        get() = this == RECONNECTING || this == NEEDS_CALIBRATION

    val isAvailableForManualSlew: Boolean
        get() = this != DISABLED &&
                this != CONNECTING &&
                this != RECONNECTING &&
                this != CALIBRATING

    val canAcceptGoTo: Boolean
        get() = isAvailableForManualSlew && this != NEEDS_CALIBRATION

    companion object {
        fun fromRaw(raw: String?): MountUiState =
            entries.find { it.rawValue == raw } ?: DISABLED
    }
}

enum class MountNotice {
    CONNECTION_ERROR,
    MOVED_OFF_TARGET,
    CENTERING_FAILED,
    TARGET_ALTITUDE_LIMIT,
    MERIDIAN_LIMIT,
    TRACKING_STOPPED,
    COMMAND_REJECTED,
    CALIBRATION_FAILED
}

enum class SyncFailureReason { OUT_OF_BOUNDS, SOLVE_FAILED }

/**
 * Telemetry snapshot parsed from the native engine's JSON stats payload.
 * Celestial coordinates, FOV, roll, and GoTo offsets are in degrees (J2000 RA/Dec);
 * stage timings are in milliseconds.
 */
data class EngineStats(
    val status: String = EngineStatus.IDLE.rawValue,
    val ra: Double? = null,
    val dec: Double? = null,
    val centerRa: Double? = null,
    val centerDec: Double? = null,
    val roll: Double? = null,
    val fov: Double? = null,
    val centroidCount: Int = 0,
    val exposureMs: Double = 0.0,
    val postProcessMs: Double = 0.0,
    val extractMs: Double = 0.0,
    val solveMs: Double = 0.0,
    val solveRateHz: Double = 0.0,
    val offsetRa: Double? = null,
    val offsetDec: Double? = null,
    val offsetAz: Double? = null,
    val offsetAlt: Double? = null,
    val offsetAngle: Double? = null,
    val hfr: Double = 0.0,
    val targetRa: Double? = null,
    val targetDec: Double? = null,
    val isImuEstimate: Boolean = false,
    val isMirrored: Boolean? = null,
    val solvedCrop: String? = null,
    val targetPixelX: Double? = null,
    val targetPixelY: Double? = null,
    val distortion: Double? = null,
    val focus: Float? = null,
    val mountState: MountUiState = MountUiState.DISABLED,
    val mountModel: String? = null,
    val mountNotice: MountNotice? = null,
    val mountNoticeSeq: Int = 0,
    val mountGotoReady: Boolean = false,
    val mountCanGotoZero: Boolean = false,
    val mountCanSearchZero: Boolean = false,
    val mountCanSetZero: Boolean = false,
    val syncFailureSeq: Int = 0,
    val syncFailureReason: SyncFailureReason? = null,
    val externalFinderLabel: String? = null
) {
    val parsedStatus: EngineStatus?
        get() = EngineStatus.fromRaw(status)

    val isCalibrating: Boolean
        get() = parsedStatus == EngineStatus.CALIBRATING || parsedStatus == EngineStatus.CALIBRATING_FOCUS

    val isCalibratingFocus: Boolean
        get() = parsedStatus == EngineStatus.CALIBRATING_FOCUS

    val isActivelySolvingOrSlewing: Boolean
        get() = parsedStatus == EngineStatus.SOLVING || parsedStatus == EngineStatus.SLEWING

    val isEstimateOrFailedSolve: Boolean
        get() = isImuEstimate || solvedCrop == CROP_FAILED

    val hasValidSolve: Boolean
        get() = solvedCrop != null && solvedCrop != CROP_FAILED && !isImuEstimate

    fun isCoordInCameraView(objRa: Double, objDec: Double): Boolean {
        val isStale = solvedCrop == CROP_FAILED && !isImuEstimate
        if (fov == null || isStale) return false
        val projRa = centerRa ?: ra
        val projDec = centerDec ?: dec
        return !(projRa == null || projDec == null) && AstrometryUtils.angularDistance(
            projRa,
            projDec,
            objRa,
            objDec
        ) < fov * 0.75
        // 0.75 * FOV covers the half-diagonal of common sensor aspect ratios (4:3 to 16:9).
    }

    fun canAlignToCoord(objRa: Double, objDec: Double): Boolean {
        if (fov != null) return isCoordInCameraView(objRa, objDec)
        if (!hasValidSolve) return false
        val projRa = ra ?: centerRa ?: return false
        val projDec = dec ?: centerDec ?: return false
        return AstrometryUtils.angularDistance(
            projRa,
            projDec,
            objRa,
            objDec
        ) < EXTERNAL_ALIGN_MAX_OFFSET_DEG
    }

    fun isTargetMatch(objRa: Double, objDec: Double): Boolean =
        targetRa != null && targetDec != null &&
                AstrometryUtils.angularDistance(objRa, objDec, targetRa, targetDec) < 0.05

    val isTargetVisible: Boolean
        get() = targetRa != null && targetDec != null && isCoordInCameraView(targetRa, targetDec)

    companion object {
        const val CROP_FAILED = "Failed"
        const val STATUS_EFINDER_CONNECT_FAILED = "ConnectFailed"
        const val STATUS_EFINDER_CONNECTION_LOST = "ConnectionLost"
        const val EXTERNAL_ALIGN_MAX_OFFSET_DEG = 15.0

        fun fromJson(obj: JSONObject): EngineStats = EngineStats(
            status = obj.optString("status", EngineStatus.IDLE.rawValue),
            ra = if (obj.isNull("ra")) null else obj.getDouble("ra"),
            dec = if (obj.isNull("dec")) null else obj.getDouble("dec"),
            centerRa = if (obj.isNull("center_ra")) null else obj.getDouble("center_ra"),
            centerDec = if (obj.isNull("center_dec")) null else obj.getDouble("center_dec"),
            roll = if (obj.isNull("roll")) null else obj.getDouble("roll"),
            fov = if (obj.isNull("fov")) null else obj.getDouble("fov"),
            centroidCount = obj.optInt("centroids", 0),
            exposureMs = obj.optInt("exposure_us", 0).toDouble() / 1000.0,
            postProcessMs = obj.optDouble("post_process_ms", 0.0),
            extractMs = obj.optDouble("extract_ms", 0.0),
            solveMs = obj.optDouble("solve_ms", 0.0),
            solveRateHz = obj.optDouble("solve_rate_hz", 0.0),
            offsetRa = if (obj.isNull("offset_ra")) null else obj.getDouble("offset_ra"),
            offsetDec = if (obj.isNull("offset_dec")) null else obj.getDouble("offset_dec"),
            offsetAz = if (obj.isNull("offset_az")) null else obj.getDouble("offset_az"),
            offsetAlt = if (obj.isNull("offset_alt")) null else obj.getDouble("offset_alt"),
            offsetAngle = if (obj.isNull("offset_angle")) null else obj.getDouble("offset_angle"),
            hfr = obj.optDouble("hfr", 0.0),
            targetRa = if (obj.isNull("target_ra")) null else obj.getDouble("target_ra"),
            targetDec = if (obj.isNull("target_dec")) null else obj.getDouble("target_dec"),
            isImuEstimate = obj.optBoolean("is_imu_estimate", false),
            isMirrored = if (obj.isNull("is_mirrored")) null else obj.getBoolean("is_mirrored"),
            solvedCrop = if (obj.isNull("solved_crop")) null else obj.getString("solved_crop"),
            targetPixelX = if (obj.isNull("target_pixel_x")) null else obj.getDouble("target_pixel_x"),
            targetPixelY = if (obj.isNull("target_pixel_y")) null else obj.getDouble("target_pixel_y"),
            distortion = if (obj.isNull("distortion")) null else obj.getDouble("distortion"),
            focus = if (obj.isNull("focus")) null else obj.getDouble("focus").toFloat(),
            mountState = MountUiState.fromRaw(obj.optString("mount_state")),
            mountModel = obj.optString("mount_model").takeIf { it.isNotBlank() },
            mountNotice = MountNotice.entries.find {
                it.name == obj.optString("mount_notice")
            },
            mountNoticeSeq = obj.optInt("mount_notice_seq", 0),
            mountGotoReady = obj.optBoolean("mount_goto_ready", false),
            mountCanGotoZero = obj.optBoolean("mount_can_goto_zero", false),
            mountCanSearchZero = obj.optBoolean("mount_can_search_zero", false),
            mountCanSetZero = obj.optBoolean("mount_can_set_zero", false),
            syncFailureSeq = obj.optInt("sync_failure_seq", 0),
            syncFailureReason = SyncFailureReason.entries.find {
                it.name == obj.optString("sync_failure_reason")
            },
            externalFinderLabel = obj.optString("external_finder_label").takeIf { it.isNotBlank() }
        )
    }
}
