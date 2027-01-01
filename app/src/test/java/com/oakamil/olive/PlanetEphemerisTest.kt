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
        assertEquals(
            graphicToCentricDeg(-20.7964, PlanetBody.NEPTUNE),
            neptune.subEarthLatDeg,
            0.15
        )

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

    @Test
    fun all19MoonsMatchJplHorizonsMultiEpoch() {
        fun assertMoons(
            appearance: PlanetAppearance,
            expected: Map<String, Triple<Double, Double, Double>>,
            tolRp: Double = 0.15
        ) {
            val byName = appearance.moons.associateBy { it.name }
            assertEquals(expected.keys, byName.keys)
            for ([name, ref] in expected) {
                val m = byName.getValue(name)
                assertEquals("$name xRp", ref.first, m.xRp.toDouble(), tolRp)
                assertEquals("$name yRp", ref.second, m.yRp.toDouble(), tolRp)
                assertEquals("$name depthRp", ref.third, m.depthRp.toDouble(), tolRp)
            }
        }

        // Mars opposition 2025-01-16 00:00 UTC
        val mars2025Ms = 1_736_985_600_000L
        assertMoons(
            PlanetEphemeris.compute(PlanetBody.MARS, mars2025Ms, 118.76772, 25.17325, 0.6435869),
            mapOf(
                "Phobos" to Triple(1.81, -0.32, -2.00),
                "Deimos" to Triple(4.28, 0.72, 5.37)
            )
        )

        // 2026-01-01 00:00 UTC: Jupiter (5), Saturn (7), Uranus (4), Neptune (1)
        assertMoons(
            PlanetEphemeris.compute(
                PlanetBody.JUPITER,
                epoch2026Jan1Ms,
                112.72933,
                22.03458,
                4.2426657
            ),
            mapOf(
                "Ganymede" to Triple(11.29, 0.25, 9.80),
                "Io" to Triple(3.45, 0.12, 4.79),
                "Europa" to Triple(-2.66, 0.17, 9.06),
                "Callisto" to Triple(9.79, -0.47, -24.40),
                "Amalthea" to Triple(-2.45, 0.00, -0.63)
            ),
            tolRp = 0.10
        )
        assertMoons(
            PlanetEphemeris.compute(
                PlanetBody.SATURN,
                epoch2026Jan1Ms,
                357.04711,
                -3.74068,
                9.7152321
            ),
            mapOf(
                "Titan" to Triple(6.26, 0.40, -18.67),
                "Rhea" to Triple(7.39, -0.09, 4.68),
                "Tethys" to Triple(-4.39, -0.07, 2.15),
                "Dione" to Triple(4.41, -0.07, 4.46),
                "Iapetus" to Triple(-48.98, -16.62, 29.32),
                "Enceladus" to Triple(-0.42, -0.07, 3.93),
                "Mimas" to Triple(-2.57, 0.04, 1.64)
            )
        )
        assertMoons(
            PlanetEphemeris.compute(
                PlanetBody.URANUS,
                epoch2026Jan1Ms,
                55.35629,
                19.42464,
                18.7552917
            ),
            mapOf(
                "Titania" to Triple(12.10, -11.18, -4.37),
                "Oberon" to Triple(-15.94, -15.15, -6.01),
                "Ariel" to Triple(-2.42, -6.58, -2.58),
                "Umbriel" to Triple(-10.35, 0.53, 0.21)
            )
        )
        assertMoons(
            PlanetEphemeris.compute(
                PlanetBody.NEPTUNE,
                epoch2026Jan1Ms,
                359.74402,
                -1.56338,
                30.0579193
            ),
            mapOf("Triton" to Triple(1.12, -7.49, 12.15)),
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
        // Real Io transit & shadow transit on Jupiter: 2026-01-02 14:00 UTC
        val ioTransitMs = 1_767_362_400_000L
        val jup = PlanetEphemeris.compute(
            PlanetBody.JUPITER, ioTransitMs, 112.50821, 22.07020, 4.2389011
        )
        val io = jup.moons.first { it.name == "Io" }
        assertTrue("Io should be transiting Jupiter", io.isTransiting)
        val ioSh = io.shadowOnGlobe
        assertNotNull("Io shadow should be projected onto Jupiter's globe", ioSh)
        val bJup = (1.0 - PlanetBody.JUPITER.flattening).toFloat()
        assertTrue(ioSh!!.first * ioSh.first + (ioSh.second / bJup) * (ioSh.second / bJup) <= 1.01f)

        // Real Io eclipse behind Jupiter: 2026-01-01 17:00 UTC
        val ioEclipseMs = 1_767_286_800_000L
        val ioEcl = PlanetEphemeris.compute(
            PlanetBody.JUPITER, ioEclipseMs, 112.63070, 22.05052, 4.2408848
        ).moons.first { it.name == "Io" }
        assertTrue(
            "Io should be behind Jupiter and eclipsed",
            ioEcl.depthRp < 0f && ioEcl.isEclipsed
        )

        // Real Titan shadow transit on Saturn at opposition: 2025-09-20 07:00 UTC
        val titanShadowMs = 1_758_351_600_000L
        val sat = PlanetEphemeris.compute(
            PlanetBody.SATURN, titanShadowMs, 359.36292, -3.01119, 8.5469386
        )
        val titan = sat.moons.first { it.name == "Titan" }
        assertTrue("Titan should be in front of Saturn", titan.depthRp > 0f)
        val titSh = titan.shadowOnGlobe
        assertNotNull("Titan shadow should be projected onto Saturn's globe", titSh)
        val bSat = (1.0 - PlanetBody.SATURN.flattening).toFloat()
        assertTrue(titSh!!.first * titSh.first + (titSh.second / bSat) * (titSh.second / bSat) <= 1.01f)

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
    }
}
