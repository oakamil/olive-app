// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreMotion.CMAttitudeReferenceFrameXTrueNorthZVertical
import platform.CoreMotion.CMMotionManager
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIInterfaceOrientationLandscapeLeft
import platform.UIKit.UIInterfaceOrientationLandscapeRight
import platform.UIKit.UIInterfaceOrientationPortraitUpsideDown
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIWindowScene

private val skyMapMotionManager by lazy { CMMotionManager() }

@Composable
actual fun rememberSkyMapMotionAvailable(): Boolean = remember {
    (CMMotionManager.availableAttitudeReferenceFrames() and CMAttitudeReferenceFrameXTrueNorthZVertical) != 0uL
}

actual fun needsLocationPermissionForExplore(): Boolean {
    val status = CLLocationManager().authorizationStatus
    return status != kCLAuthorizationStatusAuthorizedWhenInUse &&
            status != kCLAuthorizationStatusAuthorizedAlways
}

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun PlatformSkyMapMotionSensorEffect(
    active: Boolean,
    latDeg: Double,
    lonDeg: Double,
    onPose: (SkyMapPose) -> Unit,
    onUnavailable: () -> Unit
) {
    val currentOnPose by rememberUpdatedState(onPose)
    val currentOnUnavailable by rememberUpdatedState(onUnavailable)

    DisposableEffect(active) {
        if (!active) return@DisposableEffect onDispose {}
        if (needsLocationPermissionForExplore()) {
            currentOnUnavailable()
            return@DisposableEffect onDispose {}
        }
        var disposed = false
        skyMapMotionManager.deviceMotionUpdateInterval = 1.0 / 60.0
        skyMapMotionManager.startDeviceMotionUpdatesUsingReferenceFrame(
            referenceFrame = CMAttitudeReferenceFrameXTrueNorthZVertical,
            toQueue = NSOperationQueue.mainQueue
        ) { motion, error ->
            if (disposed) return@startDeviceMotionUpdatesUsingReferenceFrame
            if (error != null || motion == null) {
                if (error != null) {
                    skyMapMotionManager.stopDeviceMotionUpdates()
                    currentOnUnavailable()
                }
                return@startDeviceMotionUpdatesUsingReferenceFrame
            }
            var fallbackScene: UIWindowScene? = null
            var activeScene: UIWindowScene? = null
            for (s in UIApplication.sharedApplication.connectedScenes) {
                val ws = s as? UIWindowScene ?: continue
                if (fallbackScene == null) fallbackScene = ws
                if (ws.activationState == UISceneActivationStateForegroundActive) {
                    activeScene = ws
                    break
                }
            }
            val rotDeg =
                when ((activeScene ?: fallbackScene)?.effectiveGeometry?.interfaceOrientation) {
                    UIInterfaceOrientationLandscapeRight -> 90
                    UIInterfaceOrientationPortraitUpsideDown -> 180
                    UIInterfaceOrientationLandscapeLeft -> 270
                    else -> 0
                }
            // CoreMotion rotationMatrix maps V_dev = R * V_ref in (North, West, Up) -> rows are dev axes in (N, W, U).
            currentOnPose(
                motion.attitude.rotationMatrix.useContents {
                    deviceAxesEnuToSkyMapPose(
                        -m12, m11, m13,
                        -m22, m21, m23,
                        -m32, m31, m33,
                        rotDeg
                    )
                }
            )
        }
        onDispose {
            disposed = true
            skyMapMotionManager.stopDeviceMotionUpdates()
        }
    }
}
