// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.tan

class PlanetEphemerisTest {

    // 2026-01-01T00:00:00Z (JD 2461041.5)
    private val epoch2026Jan1Ms = 1_767_225_600_000L

    // 2025-03-10T00:00:00Z (JD 2460744.5) — Venus crescent & Mars quadrature
    private val epoch2025Mar10Ms = 1_741_564_800_000L

    private fun angularDiffDeg(a: Double, b: Double): Double =
        abs((((a - b + 180.0) % 360.0) + 360.0) % 360.0 - 180.0)

    /** Converts JPL Horizons planetographic latitude (Quantities 14/15) to planetocentric latitude. */
    private fun graphicToCentricDeg(graphicLatDeg: Double, body: PlanetBody): Double {
        val b = 1.0 - body.flattening
        return atan(tan(graphicLatDeg * PI / 180.0) * b * b) * 180.0 / PI
    }

    @Test
    fun outerPlanetsMatchJplHorizons2026Jan1() {
        // JPL Horizons 2026-Jan-01 00:00 UTC geocentric ICRF reference values
        val jupiter = PlanetEphemeris.compute(
            PlanetBody.JUPITER, epoch2026Jan1Ms,
            raDeg = 112.72933, decDeg = 22.03458, distanceAu = 4.2426657
        )
        assertEquals(46.47, jupiter.angularDiameterArcsec, 0.05)
        assertEquals(99.97, jupiter.illuminationPercent, 0.05)
        assertEquals(2.03, jupiter.phaseAngleRad * 180.0 / PI, 0.1)
        assertEquals(graphicToCentricDeg(1.5772, PlanetBody.JUPITER), jupiter.subEarthLatDeg, 0.05)
        assertEquals(graphicToCentricDeg(1.6883, PlanetBody.JUPITER), jupiter.subSolarLatDeg, 0.05)
        // Jupiter System III on 2026-01-01 00:00 UTC is 336.67°W;
        // System II differs from System III by (W_III - W_II) at d_emit = 9496.4763d:
        // (284.95 - 43.30) + (870.536 - 870.270) * 9496.4763 = 2767.71° -> 247.71°
        // => CM_II = (336.67 - 247.71) mod 360 = 88.96°W
        assertEquals(0.0, angularDiffDeg(-jupiter.subEarthLonEastDeg, 88.96), 0.15)

        val saturn = PlanetEphemeris.compute(
            PlanetBody.SATURN, epoch2026Jan1Ms,
            raDeg = 357.04711, decDeg = -3.74068, distanceAu = 9.7152321
        )
        assertEquals(17.11, saturn.angularDiameterArcsec, 0.05)
        assertEquals(5.74, saturn.phaseAngleRad * 180.0 / PI, 0.1)
        assertEquals(graphicToCentricDeg(-1.1702, PlanetBody.SATURN), saturn.subEarthLatDeg, 0.05)
        assertEquals(graphicToCentricDeg(-4.3934, PlanetBody.SATURN), saturn.subSolarLatDeg, 0.05)

        val uranus = PlanetEphemeris.compute(
            PlanetBody.URANUS, epoch2026Jan1Ms,
            raDeg = 55.35629, decDeg = 19.42464, distanceAu = 18.7552917
        )
        assertEquals(3.76, uranus.angularDiameterArcsec, 0.05)
        assertEquals(1.95, uranus.phaseAngleRad * 180.0 / PI, 0.1)
        assertEquals(graphicToCentricDeg(69.5160, PlanetBody.URANUS), uranus.subEarthLatDeg, 0.1)

        val neptune = PlanetEphemeris.compute(
            PlanetBody.NEPTUNE, epoch2026Jan1Ms,
            raDeg = 359.74402, decDeg = -1.56338, distanceAu = 30.0579193
        )
        assertEquals(2.27, neptune.angularDiameterArcsec, 0.05)
        assertEquals(graphicToCentricDeg(-20.7964, PlanetBody.NEPTUNE), neptune.subEarthLatDeg, 0.15)

        val pluto = PlanetEphemeris.compute(
            PlanetBody.PLUTO, epoch2026Jan1Ms,
            raDeg = 305.55591, decDeg = -23.30163, distanceAu = 36.3280661
        )
        assertEquals(0.090, pluto.angularDiameterArcsec, 0.005)
        assertEquals(59.65, pluto.subEarthLatDeg, 0.15)
        // Horizons Pluto ObsSub-LON is positive-East: 246.00°E (= -114.00°E)
        assertEquals(0.0, angularDiffDeg(pluto.subEarthLonEastDeg, 246.00), 0.2)
    }

    @Test
    fun innerPlanetsMatchJplHorizons2025Mar10() {
        val venus = PlanetEphemeris.compute(
            PlanetBody.VENUS, epoch2025Mar10Ms,
            raDeg = 5.20981, decDeg = 11.00869, distanceAu = 0.3033351
        )
        assertEquals(55.02, venus.angularDiameterArcsec, 0.1)
        assertEquals(6.78, venus.illuminationPercent, 0.15)
        assertEquals(149.81, venus.phaseAngleRad * 180.0 / PI, 0.15)
        assertEquals(-9.19, venus.subEarthLatDeg, 0.15)

        val mars = PlanetEphemeris.compute(
            PlanetBody.MARS, epoch2025Mar10Ms,
            raDeg = 109.75083, decDeg = 25.49780, distanceAu = 0.9377673
        )
        assertEquals(9.99, mars.angularDiameterArcsec, 0.05)
        assertEquals(92.51, mars.illuminationPercent, 0.1)
        assertEquals(31.76, mars.phaseAngleRad * 180.0 / PI, 0.1)
        assertEquals(graphicToCentricDeg(8.0410, PlanetBody.MARS), mars.subEarthLatDeg, 0.1)
        // Horizons Mars ObsSub-LON is planetographic West (201.05°W -> 158.95°E)
        assertEquals(0.0, angularDiffDeg(-mars.subEarthLonEastDeg, 201.05), 0.2)

        val mercury = PlanetEphemeris.compute(
            PlanetBody.MERCURY, epoch2025Mar10Ms,
            raDeg = 5.74913, decDeg = 4.95333, distanceAu = 0.8702139
        )
        assertEquals(7.73, mercury.angularDiameterArcsec, 0.05)
        assertEquals(38.33, mercury.illuminationPercent, 0.15)
        assertEquals(103.50, mercury.phaseAngleRad * 180.0 / PI, 0.15)
        assertEquals(-6.87, mercury.subEarthLatDeg, 0.15)
    }

    @Test
    fun jupiterGrsTransitStabilityAndCutoff() {
        // On 2026-01-01 00:00 UTC, CM_II ≈ 88.96°W and GRS ≈ 82.3°W -> GRS passed CM ~11 min ago (still visible now!)
        val jupJustPast = PlanetEphemeris.compute(
            PlanetBody.JUPITER, epoch2026Jan1Ms,
            raDeg = 112.72933, decDeg = 22.03458, distanceAu = 4.2426657
        )
        assertTrue("GRS should be visible right after CM transit", jupJustPast.isGrsVisible)
        val transitMs = jupJustPast.grsTransitMs
        assertNotNull(transitMs)
        // Nearest transit was ~11 minutes ago (not +9h 45m in the future!)
        val deltaMin = (transitMs!! - epoch2026Jan1Ms) / 60_000.0
        assertTrue("Expected recent transit around -11 min, got $deltaMin", deltaMin in -20.0..-2.0)

        // At transitMs, Jupiter's texture-shifted meridian must align the painted GRS (-46.55°E) at center
        val jupAtTransit = PlanetEphemeris.compute(
            PlanetBody.JUPITER, transitMs,
            raDeg = 112.72933, decDeg = 22.03458, distanceAu = 4.2426657
        )
        assertEquals(0.0, angularDiffDeg(jupAtTransit.renderSubEarthLonEastDeg, -46.55), 0.15)

        // 4 hours later (~145° rotation), GRS is on the far side and next transit is ~5h 45m ahead
        val fourHoursLater = epoch2026Jan1Ms + 4L * 3_600_000L
        val jupFarSide = PlanetEphemeris.compute(
            PlanetBody.JUPITER, fourHoursLater,
            raDeg = 112.72933, decDeg = 22.03458, distanceAu = 4.2426657
        )
        assertFalse(jupFarSide.isGrsVisible)
        val nextDeltaHr = (jupFarSide.grsTransitMs!! - fourHoursLater) / 3_600_000.0
        assertTrue("Expected next transit ~5.7h ahead, got $nextDeltaHr", nextDeltaHr in 5.0..6.5)

        // Outside ±2 years from 2026-06-01 anchor, GRS transit readout is hidden
        val farPastMs = epoch2026Jan1Ms - 4L * 365L * 86_400_000L
        val jupOld = PlanetEphemeris.compute(
            PlanetBody.JUPITER, farPastMs,
            raDeg = 112.72933, decDeg = 22.03458, distanceAu = 4.2426657
        )
        assertNull(jupOld.grsTransitMs)
    }

    @Test
    fun nearZenithOrientationDoesNotFlip() {
        // Near-zenith object (alt = 89.98°) stepping 0.05° across zenith must stay 0° (straight Up), not flip 180°
        val frame = SkyHorizontalFrame.unprecessed(latDeg = 20.0, lstDeg = 0.0)
        val stepOverZenith = AstrometryUtils.stepTowardRaDec(0.0, 19.98, 0.0, 90.0)
        val angleDeg = stepDirectionScreenAngleDeg(frame, 0.0, 19.98, stepOverZenith)
        assertEquals(0.0, angularDiffDeg(angleDeg.toDouble(), 0.0), 0.1)
    }
}
