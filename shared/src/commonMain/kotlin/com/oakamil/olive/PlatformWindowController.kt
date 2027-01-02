// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.runtime.staticCompositionLocalOf

interface PlatformWindowController {
    val isLandscape: Boolean
    fun getScreenBrightness(): Float
    fun setScreenBrightness(brightness: Float)
    fun restoreScreenBrightness(): Float
    fun setPreferredRefreshRate(rate: Float)
    fun getDisplayRotationDegrees(): Int
    fun getCameraSensorOrientation(cameraId: String): Int
    fun setKeepScreenOn(keepOn: Boolean)
    fun getSystemBarsVerticalInsetPx(): Int = 0
    fun setManualSpeedVolumeHandler(handler: ((delta: Int) -> Int?)?) {}
}

val LocalPlatformWindowController = staticCompositionLocalOf<PlatformWindowController> {
    error("No PlatformWindowController provided")
}
