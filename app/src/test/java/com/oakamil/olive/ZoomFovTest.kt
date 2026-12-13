// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomFovTest {

    @Test
    fun testEngineStatsCameraViewAndTargetMatch() {
        val solved = EngineStats(
            ra = 100.0,
            dec = 20.0,
            centerRa = 100.0,
            centerDec = 20.0,
            fov = 10.0,
            solvedCrop = "Full",
            targetRa = 150.0,
            targetDec = -10.0,
        )
        // Any object within fov * 0.75 (7.5°) is in camera view, even if not the GoTo target
        assertTrue(solved.isCoordInCameraView(100.0, 25.0))
        assertFalse(solved.isCoordInCameraView(100.0, 28.0))
        assertFalse(solved.isTargetVisible)

        // IMU estimate after solve remains active and checks the camera cone around centerRa/centerDec (not offset ra/dec)
        val imuTracking = solved.copy(
            ra = 112.0,
            isImuEstimate = true,
            solvedCrop = EngineStats.CROP_FAILED
        )
        assertTrue(imuTracking.isCoordInCameraView(100.0, 25.0))
        assertFalse(imuTracking.isCoordInCameraView(112.0, 20.0))

        // Failed solve without IMU is stale -> not in camera view
        val stale = solved.copy(isImuEstimate = false, solvedCrop = EngineStats.CROP_FAILED)
        assertFalse(stale.isCoordInCameraView(100.0, 20.0))

        // Before first solve (null ra/dec or null fov) -> not in camera view
        assertFalse(EngineStats().isCoordInCameraView(100.0, 20.0))

        // Target match threshold (< 0.05°)
        assertTrue(solved.isTargetMatch(150.0, -10.0))
        assertTrue(solved.isTargetMatch(150.02, -10.02))
        assertFalse(solved.isTargetMatch(150.2, -10.0))
        assertFalse(EngineStats().isTargetMatch(150.0, -10.0))

        // Sync failure JSON contract (OUT_OF_BOUNDS, SOLVE_FAILED, and null/absent)
        val oob =
            EngineStats.fromJson(JSONObject("""{"sync_failure_seq":1,"sync_failure_reason":"OUT_OF_BOUNDS"}"""))
        assertEquals(1, oob.syncFailureSeq)
        assertEquals(SyncFailureReason.OUT_OF_BOUNDS, oob.syncFailureReason)
        val noSolve =
            EngineStats.fromJson(JSONObject("""{"sync_failure_seq":2,"sync_failure_reason":"SOLVE_FAILED"}"""))
        assertEquals(SyncFailureReason.SOLVE_FAILED, noSolve.syncFailureReason)
        assertNull(EngineStats.fromJson(JSONObject("""{"sync_failure_reason":null}""")).syncFailureReason)
    }

    @Test
    fun testStereographicFovCircleProjectionAndCsvNormalization() {
        val projection = SkyMapProjection(180.0, 30.0, 40.0, 1000f, 1000f)

        // Off-center (15° shift) and center-straddling (1° shift < 2° radius, signed rIn < 0)
        for (anchorAlt in listOf(45.0, 31.0)) {
            val projected = projection.projectAngularCircle(
                projection.toScreenOffset(180.0, anchorAlt),
                diameterDeg = 4.0
            )
            assertNotNull(projected)
            projected!!
            assertEquals(
                projection.toScreenOffset(180.0, anchorAlt + 2.0).y,
                projected.center.y - projected.radiusPx,
                1e-2f
            )
            assertEquals(
                projection.toScreenOffset(180.0, anchorAlt - 2.0).y,
                projected.center.y + projected.radiusPx,
                1e-2f
            )
        }
        assertNull(projection.projectAngularCircle(Offset(500f + 1e7f, 500f), 4.0))

        // CSV parse/format drops zeros & invalid tokens, deduplicates, sorts ascending, caps at 5
        val csv = SettingsManager.formatFovCirclesCsv(
            SettingsManager.parseFovCirclesCsv("6.0, 0.0, bad, 1.5, 0.5, 1.5, 4.0, 2.0, 8.0")
        )
        assertEquals("0.5,1.5,2.0,4.0,6.0", csv)

        for (preset in OliveTextSize.entries) {
            assertEquals(preset, OliveTextSize.fromKey(preset.key))
        }
        assertEquals(OliveTextSize.NORMAL, OliveTextSize.fromKey(null))
        assertEquals(OliveTextSize.NORMAL, OliveTextSize.fromKey("unknown"))
    }
}
