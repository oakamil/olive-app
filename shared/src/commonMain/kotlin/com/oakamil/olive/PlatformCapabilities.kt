// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.runtime.staticCompositionLocalOf

/** Platform feature flags and camera focus/exposure parameter bounds (Android vs. Apple). */
interface PlatformCapabilities {
    val isApple: Boolean
    val supportsUsbCamera: Boolean
    val supportsUsbSerial: Boolean get() = false
    val hasInternalCamera: Boolean
    val supportsLocation: Boolean
    val supportsPip: Boolean
    val supportsBluetoothLe: Boolean get() = false
    val supportsBluetoothSpp: Boolean get() = false
    val supportsVolumeSlewSpeed: Boolean get() = false
    val defaultFocus: Float
    val focusRange: ClosedFloatingPointRange<Float>
    val exposureRange: ClosedFloatingPointRange<Float>
    val appVersion: String
    val isTestingBuild: Boolean
}

open class AndroidPlatformCapabilities(
    override val supportsUsbCamera: Boolean = true,
    override val hasInternalCamera: Boolean = true,
    override val supportsLocation: Boolean = true,
    override val supportsBluetoothLe: Boolean = true,
    override val supportsBluetoothSpp: Boolean = true,
    override val appVersion: String = "",
    override val isTestingBuild: Boolean = appVersion.trim().endsWith('d')
) : PlatformCapabilities {
    override val isApple: Boolean = false
    override val supportsUsbSerial: Boolean get() = supportsUsbCamera
    override val supportsPip: Boolean = true
    override val supportsVolumeSlewSpeed: Boolean = true
    override val defaultFocus: Float = 0.0f // 0.0 diopters = optical infinity
    override val focusRange: ClosedFloatingPointRange<Float> =
        0.0f..10.0f // diopters (0.0=inf, 10.0=10cm)
    override val exposureRange: ClosedFloatingPointRange<Float> =
        16667f..5000000f // 16.7ms to 5000ms

    companion object : AndroidPlatformCapabilities()
}

open class ApplePlatformCapabilities(
    override val supportsUsbCamera: Boolean = false,
    override val hasInternalCamera: Boolean = true,
    override val supportsLocation: Boolean = true,
    override val supportsBluetoothLe: Boolean = true,
    override val appVersion: String = "",
    override val isTestingBuild: Boolean = false
) : PlatformCapabilities {
    override val isApple: Boolean = true
    override val supportsPip: Boolean = false
    override val defaultFocus: Float =
        0.92f // Empirical optical infinity baseline (avoids 1.0 hyper-infinity)
    override val focusRange: ClosedFloatingPointRange<Float> =
        0.0f..1.0f // AVFoundation lensPosition stroke
    override val exposureRange: ClosedFloatingPointRange<Float> =
        16667f..1000000f // 16.7ms to 1000ms

    companion object :
        ApplePlatformCapabilities(supportsUsbCamera = false, hasInternalCamera = true)
}

/** Resolves a requested camera source (`"internal"`, `"external"`, `"demo"`) against platform capabilities and connection state. */
fun PlatformCapabilities.resolveCameraSelection(
    requested: String,
    isExternalConnected: Boolean
): String = when (requested) {
    "internal" -> when {
        hasInternalCamera -> "internal"
        supportsUsbCamera && isExternalConnected -> "external"
        else -> "demo"
    }

    "external" -> when {
        supportsUsbCamera && isExternalConnected -> "external"
        hasInternalCamera -> "internal"
        else -> "demo"
    }

    "efinder" -> "efinder"
    "demo" -> "demo"
    else -> when {
        supportsUsbCamera && isExternalConnected -> "external"
        hasInternalCamera -> "internal"
        else -> "demo"
    }
}

/** Resolves a requested External E-Finder transport against platform Bluetooth capabilities. */
fun PlatformCapabilities.resolveEfinderTransport(requested: String): String = when (requested) {
    SettingsManager.EFINDER_TRANSPORT_BLE ->
        if (supportsBluetoothLe) requested else SettingsManager.EFINDER_TRANSPORT_WIFI

    SettingsManager.EFINDER_TRANSPORT_SPP ->
        if (supportsBluetoothSpp) requested else SettingsManager.EFINDER_TRANSPORT_WIFI

    else -> SettingsManager.EFINDER_TRANSPORT_WIFI
}

val LocalPlatformCapabilities = staticCompositionLocalOf<PlatformCapabilities> {
    AndroidPlatformCapabilities
}
