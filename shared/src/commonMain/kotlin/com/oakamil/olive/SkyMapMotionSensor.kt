// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

data class SkyMapPose(val azDeg: Double, val altDeg: Double, val rollRad: Double)

/**
 * Converts physical device axes `(devX, devY, devZ)` in True-North ENU `(East, North, Up)` and
 * CCW physical [screenRotationDeg] (`0`, `90`, `180`, `270`) into a 3-DOF [SkyMapPose] matching
 * [SkyMapProjection] and [EqToScreenProjector] (`r = r0*cosR + u0*sinR`, `u = -r0*sinR + u0*cosR`).
 */
fun deviceAxesEnuToSkyMapPose(
    xE: Double, xN: Double, xU: Double,
    yE: Double, yN: Double, yU: Double,
    zE: Double, zN: Double, zU: Double,
    screenRotationDeg: Int
): SkyMapPose {
    val rE: Double
    val rN: Double
    val rU: Double
    when (screenRotationDeg) {
        90 -> {
            rE = -yE; rN = -yN; rU = -yU
        }

        180 -> {
            rE = -xE; rN = -xN; rU = -xU
        }

        270 -> {
            rE = yE; rN = yN; rU = yU
        }

        else -> {
            rE = xE; rN = xN; rU = xU
        }
    }
    val fE = -zE
    val fN = -zN
    val fU = -zU
    val sinAlt0 = fU.coerceIn(-1.0, 1.0)
    val altRad = asin(sinAlt0)
    val cosAlt0 = cos(altRad)
    val horiz = hypot(fE, fN)
    val sinAz0 = if (horiz > 1e-5) fE / horiz else 0.0
    val cosAz0 = if (horiz > 1e-5) fN / horiz else 1.0
    val azDeg = (atan2(sinAz0, cosAz0) * (180.0 / PI) + 360.0) % 360.0
    val cosR = rE * cosAz0 - rN * sinAz0
    val sinR = rE * (-sinAlt0 * sinAz0) + rN * (-sinAlt0 * cosAz0) + rU * cosAlt0
    return SkyMapPose(azDeg, altRad * (180.0 / PI), atan2(sinR, cosR))
}

@Composable
expect fun rememberSkyMapMotionAvailable(): Boolean

expect fun needsLocationPermissionForExplore(): Boolean

@Composable
internal expect fun PlatformSkyMapMotionSensorEffect(
    active: Boolean,
    latDeg: Double,
    lonDeg: Double,
    onPose: (SkyMapPose) -> Unit,
    onUnavailable: () -> Unit
)

@Composable
fun SkyMapMotionSensorEffect(
    enabled: Boolean,
    latDeg: Double,
    lonDeg: Double,
    onPose: (SkyMapPose) -> Unit,
    onUnavailable: () -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) isResumed = true
            else if (event == Lifecycle.Event.ON_PAUSE) isResumed = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val active = enabled && isResumed
    val currentActive by rememberUpdatedState(active)
    val currentOnPose by rememberUpdatedState(onPose)
    val lastPose = remember { arrayOfNulls<SkyMapPose>(1) }
    DisposableEffect(active) {
        lastPose[0] = null
        onDispose { lastPose[0] = null }
    }

    PlatformSkyMapMotionSensorEffect(
        active = active,
        latDeg = latDeg,
        lonDeg = lonDeg,
        onPose = { pose ->
            if (!currentActive) return@PlatformSkyMapMotionSensorEffect
            val prev = lastPose[0]
            if (prev != null) {
                val dAzSigned = ((pose.azDeg - prev.azDeg) % 360.0 + 540.0) % 360.0 - 180.0
                val altRad = pose.altDeg * (PI / 180.0)
                val dTwist =
                    ((pose.rollRad - prev.rollRad + dAzSigned * (PI / 180.0) * sin(altRad) + PI) % (2 * PI) + 2 * PI) % (2 * PI) - PI
                if (abs(dAzSigned) * cos(altRad) < 0.04 &&
                    abs(pose.altDeg - prev.altDeg) < 0.04 &&
                    abs(dTwist) < 0.001
                ) return@PlatformSkyMapMotionSensorEffect
            }
            lastPose[0] = pose
            currentOnPose(pose)
        },
        onUnavailable = onUnavailable
    )
}
