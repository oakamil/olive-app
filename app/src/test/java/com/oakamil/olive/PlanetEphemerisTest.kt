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

    private fun assertPlanet(
        body: PlanetBody,
        epochMs: Long,
        raDeg: Double,
        decDeg: Double,
        distanceAu: Double,
        diamArcsec: Double,
        diamTol: Double = 0.05,
        illumPct: Double? = null,
        illumTol: Double = 0.15,
        phaseDeg: Double? = null,
        phaseTol: Double = 0.1,
        subEarthGraphicLatDeg: Double,
        latTol: Double = 0.1,
        subSolarGraphicLatDeg: Double? = null,
        subEarthLonWestDeg: Double? = null,
        subEarthLonEastDeg: Double? = null,
        lonTol: Double = 0.2
    ) {
        val p = PlanetEphemeris.compute(body, epochMs, raDeg, decDeg, distanceAu)
        assertEquals(diamArcsec, p.angularDiameterArcsec, diamTol)
        illumPct?.let { assertEquals(it, p.illuminationPercent, illumTol) }
        phaseDeg?.let { assertEquals(it, p.phaseAngleRad * 180.0 / PI, phaseTol) }
        assertEquals(graphicToCentricDeg(subEarthGraphicLatDeg, body), p.subEarthLatDeg, latTol)
        subSolarGraphicLatDeg?.let {
            assertEquals(graphicToCentricDeg(it, body), p.subSolarLatDeg, latTol)
        }
        subEarthLonWestDeg?.let {
            assertEquals(0.0, angularDiffDeg(-p.subEarthLonEastDeg, it), lonTol)
        }
        subEarthLonEastDeg?.let {
            assertEquals(0.0, angularDiffDeg(p.subEarthLonEastDeg, it), lonTol)
        }
    }

    @Test
    fun outerPlanetsMatchJplHorizons2026Jan1() {
        // JPL Horizons 2026-Jan-01 00:00 UTC geocentric ICRF reference values
        // Jupiter CM_II = (CM_III 336.67°W - (W_III - W_II) 247.71°) mod 360 = 88.96°W
        assertPlanet(
            PlanetBody.JUPITER, epoch2026Jan1Ms, 112.72933, 22.03458, 4.2426657,
            diamArcsec = 46.47, illumPct = 99.97, illumTol = 0.05, phaseDeg = 2.03,
            subEarthGraphicLatDeg = 1.5772, latTol = 0.05, subSolarGraphicLatDeg = 1.6883,
            subEarthLonWestDeg = 88.96, lonTol = 0.15
        )
        assertPlanet(
            PlanetBody.SATURN, epoch2026Jan1Ms, 357.04711, -3.74068, 9.7152321,
            diamArcsec = 17.11, phaseDeg = 5.74,
            subEarthGraphicLatDeg = -1.1702, latTol = 0.05, subSolarGraphicLatDeg = -4.3934
        )
        assertPlanet(
            PlanetBody.URANUS, epoch2026Jan1Ms, 55.35629, 19.42464, 18.7552917,
            diamArcsec = 3.76, phaseDeg = 1.95, subEarthGraphicLatDeg = 69.5160
        )
        assertPlanet(
            PlanetBody.NEPTUNE, epoch2026Jan1Ms, 359.74402, -1.56338, 30.0579193,
            diamArcsec = 2.27, subEarthGraphicLatDeg = -20.7964, latTol = 0.15
        )
        assertPlanet(
            PlanetBody.PLUTO, epoch2026Jan1Ms, 305.55591, -23.30163, 36.3280661,
            diamArcsec = 0.090, diamTol = 0.005, subEarthGraphicLatDeg = 59.65, latTol = 0.15,
            subEarthLonEastDeg = 246.00
        )
    }

    @Test
    fun innerPlanetsMatchJplHorizons2025Mar10() {
        assertPlanet(
            PlanetBody.VENUS, epoch2025Mar10Ms, 5.20981, 11.00869, 0.3033351,
            diamArcsec = 55.02, diamTol = 0.1, illumPct = 6.78, phaseDeg = 149.81, phaseTol = 0.15,
            subEarthGraphicLatDeg = -9.19, latTol = 0.15
        )
        assertPlanet(
            PlanetBody.MARS, epoch2025Mar10Ms, 109.75083, 25.49780, 0.9377673,
            diamArcsec = 9.99, illumPct = 92.51, illumTol = 0.1, phaseDeg = 31.76,
            subEarthGraphicLatDeg = 8.0410, subEarthLonWestDeg = 201.05
        )
        assertPlanet(
            PlanetBody.MERCURY, epoch2025Mar10Ms, 5.74913, 4.95333, 0.8702139,
            diamArcsec = 7.73, illumPct = 38.33, phaseDeg = 103.50, phaseTol = 0.15,
            subEarthGraphicLatDeg = -6.87, latTol = 0.15
        )
    }

    @Test
    fun jupiterGrsTransitStabilityAndCutoff() {
        fun jupAt(ms: Long) =
            PlanetEphemeris.compute(PlanetBody.JUPITER, ms, 112.72933, 22.03458, 4.2426657)

        // On 2026-01-01 00:00 UTC, CM_II ≈ 88.96°W and GRS ≈ 82.3°W -> GRS passed CM ~11 min ago (still visible now!)
        val jupJustPast = jupAt(epoch2026Jan1Ms)
        assertTrue("GRS should be visible right after CM transit", jupJustPast.isGrsVisible)
        val transitMs = jupJustPast.grsTransitMs
        assertNotNull(transitMs)
        val deltaMin = (transitMs!! - epoch2026Jan1Ms) / 60_000.0
        assertTrue("Expected recent transit around -11 min, got $deltaMin", deltaMin in -20.0..-2.0)

        // At transitMs, Jupiter's texture-shifted meridian must align the painted GRS (-46.55°E) at center
        assertEquals(0.0, angularDiffDeg(jupAt(transitMs).renderSubEarthLonEastDeg, -46.55), 0.15)

        // 4 hours later (~145° rotation), GRS is on the far side and next transit is ~5h 45m ahead
        val fourHoursLater = epoch2026Jan1Ms + 4L * 3_600_000L
        val jupFarSide = jupAt(fourHoursLater)
        assertFalse(jupFarSide.isGrsVisible)
        val nextDeltaHr = (jupFarSide.grsTransitMs!! - fourHoursLater) / 3_600_000.0
        assertTrue("Expected next transit ~5.7h ahead, got $nextDeltaHr", nextDeltaHr in 5.0..6.5)

        // Outside ±2 years from 2026-06-01 anchor, GRS transit readout is hidden
        assertNull(jupAt(epoch2026Jan1Ms - 4L * 365L * 86_400_000L).grsTransitMs)
    }

    @Test
    fun nearZenithOrientationDoesNotFlip() {
        // Near-zenith object (alt = 89.98°) stepping 0.05° across zenith must stay 0° (straight Up), not flip 180°
        val frame = SkyHorizontalFrame.unprecessed(latDeg = 20.0, lstDeg = 0.0)
        val stepOverZenith = AstrometryUtils.stepTowardRaDec(0.0, 19.98, 0.0, 90.0)
        val angleDeg = stepDirectionScreenAngleDeg(frame, 0.0, 19.98, stepOverZenith)
        assertEquals(0.0, angularDiffDeg(angleDeg.toDouble(), 0.0), 0.1)
    }

    @Test
    fun all19MoonsMatchJplHorizonsMultiEpoch() {
        fun assertMoons(
            body: PlanetBody,
            epochMs: Long,
            raDeg: Double,
            decDeg: Double,
            distanceAu: Double,
            vararg expected: Pair<String, Triple<Double, Double, Double>>,
            tolRp: Double = 0.15
        ) {
            val byName = PlanetEphemeris.compute(body, epochMs, raDeg, decDeg, distanceAu)
                .moons.associateBy { it.name }
            assertEquals(expected.map { it.first }.toSet(), byName.keys)
            for ([name, ref] in expected) {
                val m = byName.getValue(name)
                assertEquals("$name xRp", ref.first, m.xRp.toDouble(), tolRp)
                assertEquals("$name yRp", ref.second, m.yRp.toDouble(), tolRp)
                assertEquals("$name depthRp", ref.third, m.depthRp.toDouble(), tolRp)
            }
        }

        // Mars opposition 2025-01-16 00:00 UTC
        assertMoons(
            PlanetBody.MARS, 1_736_985_600_000L, 118.76772, 25.17325, 0.6435869,
            "Phobos" to Triple(1.81, -0.32, -2.00),
            "Deimos" to Triple(4.28, 0.72, 5.37)
        )

        // 2026-01-01 00:00 UTC: Jupiter (5), Saturn (7), Uranus (4), Neptune (1)
        assertMoons(
            PlanetBody.JUPITER, epoch2026Jan1Ms, 112.72933, 22.03458, 4.2426657,
            "Ganymede" to Triple(11.29, 0.25, 9.80),
            "Io" to Triple(3.45, 0.12, 4.79),
            "Europa" to Triple(-2.66, 0.17, 9.06),
            "Callisto" to Triple(9.79, -0.47, -24.40),
            "Amalthea" to Triple(-2.45, 0.00, -0.63),
            tolRp = 0.10
        )
        assertMoons(
            PlanetBody.SATURN, epoch2026Jan1Ms, 357.04711, -3.74068, 9.7152321,
            "Titan" to Triple(6.26, 0.40, -18.67),
            "Rhea" to Triple(7.39, -0.09, 4.68),
            "Tethys" to Triple(-4.39, -0.07, 2.15),
            "Dione" to Triple(4.41, -0.07, 4.46),
            "Iapetus" to Triple(-48.98, -16.62, 29.32),
            "Enceladus" to Triple(-0.42, -0.07, 3.93),
            "Mimas" to Triple(-2.57, 0.04, 1.64)
        )
        assertMoons(
            PlanetBody.URANUS, epoch2026Jan1Ms, 55.35629, 19.42464, 18.7552917,
            "Titania" to Triple(12.10, -11.18, -4.37),
            "Oberon" to Triple(-15.94, -15.15, -6.01),
            "Ariel" to Triple(-2.42, -6.58, -2.58),
            "Umbriel" to Triple(-10.35, 0.53, 0.21)
        )
        assertMoons(
            PlanetBody.NEPTUNE, epoch2026Jan1Ms, 359.74402, -1.56338, 30.0579193,
            "Triton" to Triple(1.12, -7.49, 12.15),
            tolRp = 0.05
        )

        // 2030-01-01 00:00 UTC: verify 4-year secular precession, Mimas libration, Iapetus, Uranus spin & Triton retrograde
        val epoch2030Jan1Ms = 1_893_456_000_000L
        val sat2030 = PlanetEphemeris.compute(
            PlanetBody.SATURN, epoch2030Jan1Ms, 46.18128, 14.94380, 8.4882759
        ).moons.associateBy { it.name }
        assertEquals(-8.41, sat2030.getValue("Titan").xRp.toDouble(), 0.10)
        assertEquals(-6.91, sat2030.getValue("Titan").yRp.toDouble(), 0.10)
        assertEquals(-0.39, sat2030.getValue("Mimas").xRp.toDouble(), 0.10)
        assertEquals(32.86, sat2030.getValue("Iapetus").xRp.toDouble(), 0.15)

        val nep2030 = PlanetEphemeris.compute(
            PlanetBody.NEPTUNE, epoch2030Jan1Ms, 7.89789, 1.77592, 29.8778838
        ).moons.single()
        assertEquals(8.84, nep2030.xRp.toDouble(), 0.05)
        assertEquals(7.86, nep2030.yRp.toDouble(), 0.05)
    }

    @Test
    fun jupiterAndSaturnShadowTransitsAndEclipseDetected() {
        fun assertShadowOnOblateDisc(body: PlanetBody, shadow: Pair<Float, Float>?) {
            assertNotNull("Expected shadow projected onto ${body.name}'s globe", shadow)
            val b = (1.0 - body.flattening).toFloat()
            assertTrue(shadow!!.first * shadow.first + (shadow.second / b) * (shadow.second / b) <= 1.01f)
        }

        // Real Io transit & shadow transit on Jupiter: 2026-01-02 14:00 UTC
        val io = PlanetEphemeris.compute(
            PlanetBody.JUPITER, 1_767_362_400_000L, 112.50821, 22.07020, 4.2389011
        ).moons.first { it.name == "Io" }
        assertTrue("Io should be transiting Jupiter", io.isTransiting)
        assertShadowOnOblateDisc(PlanetBody.JUPITER, io.shadowOnGlobe)

        // Real Io eclipse behind Jupiter: 2026-01-01 17:00 UTC
        val ioEcl = PlanetEphemeris.compute(
            PlanetBody.JUPITER, 1_767_286_800_000L, 112.63070, 22.05052, 4.2408848
        ).moons.first { it.name == "Io" }
        assertTrue(
            "Io should be behind Jupiter and eclipsed",
            ioEcl.depthRp < 0f && ioEcl.isEclipsed
        )

        // Real Titan shadow transit on Saturn at opposition: 2025-09-20 07:00 UTC
        val titan = PlanetEphemeris.compute(
            PlanetBody.SATURN, 1_758_351_600_000L, 359.36292, -3.01119, 8.5469386
        ).moons.first { it.name == "Titan" }
        assertTrue("Titan should be in front of Saturn", titan.depthRp > 0f)
        assertShadowOnOblateDisc(PlanetBody.SATURN, titan.shadowOnGlobe)

        // Verify apparent moon magnitudes track distance & phase (Phobos 11.9 at 2025 opp vs 14.5 at 2026 conj)
        val phobosOpp = PlanetEphemeris.compute(
            PlanetBody.MARS, 1_736_985_600_000L, 118.76772, 25.17325, 0.6435869
        ).moons.first { it.name == "Phobos" }.magnitude
        val phobosFar = PlanetEphemeris.compute(
            PlanetBody.MARS, epoch2026Jan1Ms, 280.0, -23.7, 2.4107431
        ).moons.first { it.name == "Phobos" }.magnitude
        assertEquals(11.9, phobosOpp, 0.2)
        assertEquals(14.5, phobosFar, 0.2)

        val titanMag = PlanetEphemeris.compute(
            PlanetBody.SATURN, epoch2026Jan1Ms, 357.04711, -3.74068, 9.7152321
        ).moons.first { it.name == "Titan" }.magnitude
        assertEquals(8.55, titanMag, 0.15)

        // Verify signed J2000 sky (raDeg, decDeg) against JPL Horizons (2026-01-01 00:00 UTC)
        val jupMoons = PlanetEphemeris.compute(
            PlanetBody.JUPITER, epoch2026Jan1Ms, 112.72933, 22.03458, 4.2426657
        ).moons.associateBy { it.name }
        assertEquals(112.65162, jupMoons.getValue("Ganymede").raDeg, 0.0005)
        assertEquals(22.04608, jupMoons.getValue("Ganymede").decDeg, 0.0005)
        assertEquals(112.70557, jupMoons.getValue("Io").raDeg, 0.0005)
        assertEquals(22.03783, jupMoons.getValue("Io").decDeg, 0.0005)

        val iapetus = PlanetEphemeris.compute(
            PlanetBody.SATURN, epoch2026Jan1Ms, 357.04711, -3.74068, 9.7152321
        ).moons.first { it.name == "Iapetus" }
        assertEquals(357.16658, iapetus.raDeg, 0.0005)
        assertEquals(-3.71029, iapetus.decDeg, 0.0005)
    }
}
