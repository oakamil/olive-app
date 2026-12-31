// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import kotlin.math.abs
import kotlin.math.hypot

/** Wi-Fi telescope mount presets and canonical protocol IDs accepted by [EngineBridge.configureMount]. */
enum class SupportedMount(
    val id: String,
    val defaultHost: String,
    val defaultPort: Int,
    val supportsUsb: Boolean = true
) {
    IOPTRON_WIFI(
        id = "ioptron",
        defaultHost = "10.10.100.254",
        defaultPort = 8899
    ),
    CELESTRON_NEXSTAR_WIFI(
        id = "celestron",
        defaultHost = "1.2.3.4",
        defaultPort = 2000
    ),
    SKYWATCHER_SYNSCAN_WIFI(
        id = "skywatcher",
        defaultHost = "192.168.4.1",
        defaultPort = 11880
    ),
    LX200_WIFI(
        id = "lx200",
        defaultHost = "192.168.4.1",
        defaultPort = 4030
    ),
    ASCOM_ALPACA(
        id = "alpaca",
        defaultHost = "192.168.4.1",
        defaultPort = 11111,
        supportsUsb = false
    );

    companion object {
        fun fromId(id: String?): SupportedMount =
            entries.find { it.id == id } ?: IOPTRON_WIFI
    }
}

val MOUNT_PORT_RANGE: IntRange = 1..65535
val MOUNT_MANUAL_SPEED_RANGE: IntRange = 1..9
const val MOUNT_DEFAULT_MANUAL_SPEED: Int = 5
const val MOUNT_DISCLAIMER_PHRASE: String = "I ACCEPT"

fun isMountDisclaimerAccepted(input: String): Boolean =
    input.trim() == MOUNT_DISCLAIMER_PHRASE

fun validateMountHost(host: String): String? {
    val trimmed = host.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.any { it.isWhitespace() || it.isISOControl() || it == ':' || it == '/' }) return null
    return trimmed
}

fun validateMountPort(portText: String): Int? =
    portText.trim().toIntOrNull()?.takeIf { it in MOUNT_PORT_RANGE }

fun canOpenMountControl(
    mountControlEnabled: Boolean,
    isEngineRunning: Boolean,
    isStarting: Boolean,
    isStopping: Boolean
): Boolean = mountControlEnabled && isEngineRunning && !isStarting && !isStopping

/**
 * Gates target GoTo dispatch across Push-To (allowed whenever running and no mount connect is pending)
 * and motorized GoTo (requires [mountControlEnabled], `stats.mountGotoReady`, and `canAcceptGoTo`).
 */
fun canTriggerGoTo(
    isEngineRunning: Boolean,
    stats: EngineStats,
    hasPendingConnect: Boolean = false,
    mountControlEnabled: Boolean = true
): Boolean {
    if (!isEngineRunning) return false
    if (!stats.mountState.isEnabled) return !hasPendingConnect
    return mountControlEnabled && stats.mountGotoReady && stats.mountState.canAcceptGoTo
}

fun canModifyConnectedMount(
    isEngineRunning: Boolean,
    stats: EngineStats,
    hasActiveEndpoint: Boolean,
    mountControlEnabled: Boolean = true
): Boolean = mountControlEnabled && isEngineRunning && hasActiveEndpoint &&
        stats.mountState.isEnabled &&
        !stats.mountState.isConnecting &&
        !stats.mountState.isSlewActive

fun canGotoMountZeroPosition(
    isEngineRunning: Boolean,
    stats: EngineStats,
    hasActiveEndpoint: Boolean,
    mountControlEnabled: Boolean = true
): Boolean = stats.mountCanGotoZero &&
        canModifyConnectedMount(isEngineRunning, stats, hasActiveEndpoint, mountControlEnabled)

fun canSearchMountZeroPosition(
    isEngineRunning: Boolean,
    stats: EngineStats,
    hasActiveEndpoint: Boolean,
    mountControlEnabled: Boolean = true
): Boolean = stats.mountCanSearchZero &&
        canModifyConnectedMount(isEngineRunning, stats, hasActiveEndpoint, mountControlEnabled)

fun canSetMountZeroPosition(
    isEngineRunning: Boolean,
    stats: EngineStats,
    hasActiveEndpoint: Boolean,
    mountControlEnabled: Boolean = true
): Boolean = stats.mountCanSetZero &&
        stats.mountState != MountUiState.PARKED &&
        canModifyConnectedMount(isEngineRunning, stats, hasActiveEndpoint, mountControlEnabled)

private const val JOYSTICK_RELEASE_DEADZONE_RATIO = 0.75f

// tan(55°) ≈ 1.428: adds ±10° angular hysteresis around the 45° diagonals.
private const val JOYSTICK_AXIS_SWITCH_RATIO = 1.428f

/**
 * Maps a touch offset `(dx, dy)` (+x right, +y down) from a floating origin to a 4-way cardinal
 * mount slew direction `(axis1, axis2)` in `{(-1,0), (1,0), (0,1), (0,-1)}`, or `null` inside the
 * deadzone, applying radial release hysteresis and ±10° angular hysteresis across 45° boundaries.
 */
fun resolveManualSlewDirection(
    dx: Float,
    dy: Float,
    deadzonePx: Float,
    currentDirection: Pair<Int, Int>?
): Pair<Int, Int>? {
    if (!deadzonePx.isFinite() || deadzonePx <= 0f || !dx.isFinite() || !dy.isFinite()) return null
    val threshold = if (currentDirection == null) {
        deadzonePx
    } else {
        deadzonePx * JOYSTICK_RELEASE_DEADZONE_RATIO
    }
    if (hypot(dx, dy) < threshold) return null

    val absX = abs(dx)
    val absY = abs(dy)
    val useHorizontal = when {
        currentDirection == null -> absX >= absY
        currentDirection.first != 0 -> absY <= absX * JOYSTICK_AXIS_SWITCH_RATIO
        else -> absX > absY * JOYSTICK_AXIS_SWITCH_RATIO
    }
    return if (useHorizontal) {
        if (dx >= 0f) 1 to 0 else -1 to 0
    } else {
        if (dy <= 0f) 0 to 1 else 0 to -1
    }
}

data class GoToStoppedAlert(
    val reason: MountNotice,
    val targetRa: Double,
    val targetDec: Double,
    val targetName: String? = null,
    val noticeSeq: Int = 0,
    val isLunar: Boolean = false
)

fun detectGoToStoppedAlert(
    prev: EngineStats,
    next: EngineStats,
    targetName: String? = null,
    isLunar: Boolean = false
): GoToStoppedAlert? {
    val prevRa = prev.targetRa ?: return null
    val prevDec = prev.targetDec ?: return null
    if (!prev.mountState.isEnabled || !next.mountState.isEnabled || next.mountState.isConnecting) {
        return null
    }
    if (next.targetRa != null || next.targetDec != null) return null
    val reason = next.mountNotice ?: return null
    if (next.mountNoticeSeq == prev.mountNoticeSeq) return null
    return GoToStoppedAlert(reason, prevRa, prevDec, targetName, next.mountNoticeSeq, isLunar)
}
