// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
actual fun rememberSkyMapMotionAvailable(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null
    }
}

actual fun needsLocationPermissionForExplore(): Boolean = false

@Composable
internal actual fun PlatformSkyMapMotionSensorEffect(
    active: Boolean,
    latDeg: Double,
    lonDeg: Double,
    onPose: (SkyMapPose) -> Unit,
    onUnavailable: () -> Unit
) {
    val context = LocalContext.current
    val currentOnPose by rememberUpdatedState(onPose)
    val currentOnUnavailable by rememberUpdatedState(onUnavailable)

    DisposableEffect(active, context, latDeg, lonDeg) {
        if (!active) return@DisposableEffect onDispose {}
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (sm == null || sensor == null) {
            currentOnUnavailable()
            return@DisposableEffect onDispose {}
        }
        val declRad = GeomagneticField(
            latDeg.toFloat(), lonDeg.toFloat(), 0f, System.currentTimeMillis()
        ).declination * (PI / 180.0)
        val cosD = cos(declRad)
        val sinD = sin(declRad)
        val rotMat = FloatArray(9)
        var disposed = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (disposed) return
                SensorManager.getRotationMatrixFromVector(rotMat, event.values)
                val rotDeg = when (ContextCompat.getDisplayOrDefault(context).rotation) {
                    Surface.ROTATION_90 -> 90
                    Surface.ROTATION_180 -> 180
                    Surface.ROTATION_270 -> 270
                    else -> 0
                }
                currentOnPose(
                    deviceAxesEnuToSkyMapPose(
                        rotMat[0] * cosD + rotMat[3] * sinD, -rotMat[0] * sinD + rotMat[3] * cosD, rotMat[6].toDouble(),
                        rotMat[1] * cosD + rotMat[4] * sinD, -rotMat[1] * sinD + rotMat[4] * cosD, rotMat[7].toDouble(),
                        rotMat[2] * cosD + rotMat[5] * sinD, -rotMat[2] * sinD + rotMat[5] * cosD, rotMat[8].toDouble(),
                        rotDeg
                    )
                )
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (!sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)) {
            currentOnUnavailable()
        }
        onDispose {
            disposed = true
            sm.unregisterListener(listener)
        }
    }
}
