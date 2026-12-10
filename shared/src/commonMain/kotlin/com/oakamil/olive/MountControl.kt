// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

/** Compile-time feature gate for GoTo mount control UI across Android and iOS. */
const val MOUNT_CONTROL_AVAILABLE: Boolean = false

/** Wi-Fi telescope mount presets and canonical protocol IDs accepted by [EngineBridge.configureMount]. */
enum class SupportedMount(
    val id: String,
    val defaultHost: String,
    val defaultPort: Int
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
