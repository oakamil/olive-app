// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.ui.geometry.Offset
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class AstrometryPrecessionTest {

    private fun utcEpochMs(
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 0,
        minute: Int = 0
    ): Long = LocalDateTime(year, month, day, hour, minute)
        .toInstant(TimeZone.UTC)
        .toEpochMilliseconds()

    private fun angularDiffDeg(a: Double, b: Double): Double =
        abs(((a - b) % 360.0 + 540.0) % 360.0 - 180.0)

    @Test
    fun skyHorizontalFrameMatchesUnprecessedAtJ2000() {
        val j2000Ms = utcEpochMs(2000, 1, 1, 12, 0)
        for ([lat, lon] in listOf(37.7749 to -122.4194, 0.0 to 0.0)) {
            val lst = AstrometryUtils.calculateLST(lon, j2000Ms)
            val precessed = AstrometryUtils.horizontalFrame(lat, lon, j2000Ms)
            val unprecessed = SkyHorizontalFrame.unprecessed(lat, lst)

            assertEquals(unprecessed, precessed)
            val [azP, altP] = precessed.raDecToAltAz(83.822, -5.391)
            val [azU, altU] = unprecessed.raDecToAltAz(83.822, -5.391)
            assertEquals(azU, azP, 1e-9)
            assertEquals(altU, altP, 1e-9)
        }
    }

    @Test
    fun skyHorizontalFrameBasisIsOrthonormalAcross1900To2050() {
        val epochs = listOf(
            utcEpochMs(1900, 1, 1),
            utcEpochMs(1950, 7, 1),
            utcEpochMs(2000, 1, 1, 12, 0),
            utcEpochMs(2026, 11, 22),
            utcEpochMs(2050, 12, 31, 23, 59)
        )
        for (epochMs in epochs) {
            val f = AstrometryUtils.horizontalFrame(37.7749, -122.4194, epochMs)
            assertEquals(1.0, f.nx * f.nx + f.ny * f.ny + f.nz * f.nz, 1e-12)
            assertEquals(1.0, f.ex * f.ex + f.ey * f.ey + f.ez * f.ez, 1e-12)
            assertEquals(1.0, f.ux * f.ux + f.uy * f.uy + f.uz * f.uz, 1e-12)
            assertEquals(0.0, f.nx * f.ex + f.ny * f.ey + f.nz * f.ez, 1e-12)
            assertEquals(0.0, f.nx * f.ux + f.ny * f.uy + f.nz * f.uz, 1e-12)
            assertEquals(0.0, f.ex * f.ux + f.ey * f.uy + f.ez * f.uz, 1e-12)
        }
    }

    @Test
    fun skyHorizontalFrameRoundTripsAcrossEpochsAndPoles() {
        val epochs = listOf(
            utcEpochMs(1900, 6, 15, 22, 0),
            utcEpochMs(2000, 1, 1, 12, 0),
            utcEpochMs(2026, 11, 22, 20, 0),
            utcEpochMs(2050, 12, 1, 4, 0)
        )
        val locations = listOf(
            37.7749 to -122.4194,
            -33.8688 to 151.2093,
            0.0 to 0.0,
            90.0 to 0.0,
            -90.0 to 45.0
        )
        val targets = listOf(
            10.6847 to 41.2687,
            37.9545 to 89.2641,
            266.4168 to -29.0078,
            180.0 to -85.0,
            0.0 to 0.0
        )
        for (epochMs in epochs) {
            for ([lat, lon] in locations) {
                val frame = AstrometryUtils.horizontalFrame(lat, lon, epochMs)
                for ([ra, dec] in targets) {
                    val [az, alt] = frame.raDecToAltAz(ra, dec)
                    assertFalse(az.isNaN())
                    assertFalse(alt.isNaN())
                    val [rtRa, rtDec] = frame.altAzToRaDec(az, alt)
                    assertFalse(rtRa.isNaN())
                    assertFalse(rtDec.isNaN())
                    assertEquals("Dec round-trip failed", dec, rtDec, 1e-7)
                    // Scale RA tolerance near celestial poles where cos(dec) is tiny
                    val raTol = 1e-6 / cos(dec * PI / 180.0).coerceAtLeast(1e-3)
                    assertTrue(
                        "RA round-trip failed: expected=$ra got=$rtRa",
                        angularDiffDeg(ra, rtRa) < raTol
                    )
                }
            }
        }
    }

    @Test
    fun polarisPrecessesCloserToTrueNorthCelestialPoleFrom1900To2100() {
        // At the North Pole (lat = +90), a star's altitude equals its exact declination of date.
        val polarisRa = 37.9545
        val polarisDec = 89.2641

        fun poleDistanceArcmin(year: Int): Double {
            val frame = AstrometryUtils.horizontalFrame(90.0, 0.0, utcEpochMs(year, 1, 1, 12, 0))
            val [_, altDeg] = frame.raDecToAltAz(polarisRa, polarisDec)
            return (90.0 - altDeg) * 60.0
        }

        val d1900 = poleDistanceArcmin(1900)
        val d2000 = poleDistanceArcmin(2000)
        val d2026 = poleDistanceArcmin(2026)
        val d2050 = poleDistanceArcmin(2050)
        val d2100 = poleDistanceArcmin(2100)

        assertEquals(73.5, d1900, 1.0)
        assertEquals(44.15, d2000, 0.05)
        assertEquals(37.6, d2026, 0.5)
        assertEquals(32.3, d2050, 0.5)
        assertEquals(27.6, d2100, 0.5)
        assertTrue(d1900 > d2000 && d2000 > d2026 && d2026 > d2050 && d2050 > d2100)
    }

    @Test
    fun vernalEquinoxShiftsByExpectedLieskeRates() {
        // Choose lon so observer LST == 0 at lat == 0 -> zenith is the mean vernal equinox of date.
        fun equinoxOfDateInJ2000(year: Int): Pair<Double, Double> {
            val epochMs = utcEpochMs(year, 1, 1, 12, 0)
            val gmst = AstrometryUtils.calculateLST(0.0, epochMs)
            val lon = if (gmst > 180.0) 360.0 - gmst else -gmst
            return AstrometryUtils.horizontalFrame(0.0, lon, epochMs).zenithRaDecJ2000()
        }

        val [ra2100, dec2100] = equinoxOfDateInJ2000(2100)
        val signedRa2100 = if (ra2100 > 180.0) ra2100 - 360.0 else ra2100
        assertEquals(-1.281, signedRa2100, 0.01)
        assertEquals(-0.557, dec2100, 0.01)

        val [ra1900, dec1900] = equinoxOfDateInJ2000(1900)
        val signedRa1900 = if (ra1900 > 180.0) ra1900 - 360.0 else ra1900
        assertEquals(1.281, signedRa1900, 0.01)
        assertEquals(0.557, dec1900, 0.01)
    }

    @Test
    fun getSunCoordinatesReturnsJ2000AlignedWithSolarEclipses() {
        // 2024-04-08 18:18 UTC total solar eclipse (geocentric Sun J2000: RA ~17.59 deg, Dec ~+7.46 deg;
        // of-date is ~17.91 deg, +7.59 deg — a ~0.34 deg shift).
        val [ra2024, dec2024] = AstrometryUtils.getSunCoordinates(utcEpochMs(2024, 4, 8, 18, 18))
        assertEquals(17.59, ra2024, 0.05)
        assertEquals(7.46, dec2024, 0.05)

        // 1900-05-28 14:50 UTC total solar eclipse (geocentric Sun J2000: RA ~66.41 deg, Dec ~+21.68 deg;
        // of-date is ~64.93 deg, +21.45 deg — a ~1.49 deg shift).
        val [ra1900, dec1900] = AstrometryUtils.getSunCoordinates(utcEpochMs(1900, 5, 28, 14, 50))
        assertEquals(66.41, ra1900, 0.05)
        assertEquals(21.68, dec1900, 0.05)
    }

    @Test
    fun eqToScreenProjectorMatchesSkyHorizontalFrameAcrossEpochs() {
        val j2000Ms = utcEpochMs(2000, 1, 1, 12, 0)
        val epochs = listOf(
            j2000Ms,
            utcEpochMs(1900, 1, 15, 4, 0),
            utcEpochMs(2050, 7, 15, 22, 0)
        )
        val samples = listOf(
            83.8 to -5.4,
            266.4 to -29.0,
            10.68 to 41.27,
            37.95 to 89.26,
            0.0 to 0.0,
            359.5 to -65.0
        )
        val width = 1080f
        val height = 2200f
        val fov = 55.0
        val coords = FloatArray(2)

        for (epochMs in epochs) {
            val frame = AstrometryUtils.horizontalFrame(37.3382, -121.8863, epochMs)
            if (epochMs != j2000Ms) {
                assertTrue("Expected non-zero precessed ez at $epochMs", abs(frame.ez) > 1e-4)
            }

            for ([centerAz, centerAlt] in listOf(35.0 to 25.0, 195.0 to 42.0, 290.0 to 65.0)) {
                val skyProj = SkyMapProjection(centerAz, centerAlt, fov, width, height)
                val eqProj = EqToScreenProjector().apply {
                    configure(centerAz, centerAlt, fov, width, height, frame)
                }

                for ([ra, dec] in samples) {
                    val [az, alt] = frame.raDecToAltAz(ra, dec)
                    val expected = skyProj.toScreenOffset(az, alt)
                    val raRad = ra * PI / 180.0
                    val decRad = dec * PI / 180.0
                    val qx = cos(decRad) * cos(raRad)
                    val qy = cos(decRad) * sin(raRad)
                    val qz = sin(decRad)
                    val sinAlt = eqProj.project(qx, qy, qz, coords, 0)
                    if (expected.x.isNaN()) {
                        assertTrue(sinAlt.isNaN())
                    } else {
                        assertFalse(sinAlt.isNaN())
                        assertEquals("X mismatch for ($ra,$dec)", expected.x, coords[0], 1e-2f)
                        assertEquals("Y mismatch for ($ra,$dec)", expected.y, coords[1], 1e-2f)
                        assertEquals(
                            "sinAlt mismatch for ($ra,$dec)",
                            sin(alt * PI / 180.0),
                            sinAlt,
                            1e-9
                        )
                    }
                }
            }
        }
    }

    @Test
    fun moonAppearanceCoversPhasesAndFlipsOrientationBetweenHemispheres() {
        val equinoxMs = utcEpochMs(2026, 3, 20, 14, 46)
        val [sunRa, sunDec] = AstrometryUtils.getSunCoordinates(equinoxMs)

        val full = AstrometryUtils.getMoonAppearance(equinoxMs, (sunRa + 180.0) % 360.0, -sunDec)
        assertEquals(0.0, full.phaseAngleRad, 1e-4)
        assertEquals(100.0, full.illuminationPercent, 1e-3)
        assertEquals(-12.73, full.magnitude, 0.01)
        assertEquals(MoonPhase.FULL_MOON, full.phase)

        val newMoon = AstrometryUtils.getMoonAppearance(equinoxMs, sunRa, sunDec)
        assertEquals(PI, newMoon.phaseAngleRad, 1e-4)
        assertEquals(0.0, newMoon.illuminationPercent, 1e-3)
        assertEquals(-3.85, newMoon.magnitude, 0.01)
        assertEquals(MoonPhase.NEW_MOON, newMoon.phase)

        val quarter = AstrometryUtils.getMoonAppearance(equinoxMs, 90.0, 0.0)
        assertEquals(PI * 0.5, quarter.phaseAngleRad, 0.02)
        assertEquals(50.0, quarter.illuminationPercent, 1.0)
        assertEquals(-10.13, quarter.magnitude, 0.05)
        assertEquals(MoonPhase.FIRST_QUARTER, quarter.phase)

        // Inclined orbit (beta = +5.14 deg) exercises J2000 obliquity rotation, 360-deg wrap, and 6.1-deg boundaries
        val eps = 23.4392911 * PI / 180.0
        val sunRaRad = sunRa * PI / 180.0
        val sunDecRad = sunDec * PI / 180.0
        val sunLonDeg = atan2(
            cos(sunDecRad) * sin(sunRaRad) * cos(eps) + sin(sunDecRad) * sin(eps),
            cos(sunDecRad) * cos(sunRaRad)
        ) * 180.0 / PI

        fun moonAtEcliptic(deltaLonDeg: Double, betaDeg: Double = 5.14): MoonAppearance {
            val l = (sunLonDeg + deltaLonDeg) * PI / 180.0
            val b = betaDeg * PI / 180.0
            val xEcl = cos(b) * cos(l)
            val yEcl = cos(b) * sin(l)
            val zEcl = sin(b)
            val raDeg =
                ((atan2(yEcl * cos(eps) - zEcl * sin(eps), xEcl) * 180.0 / PI) + 360.0) % 360.0
            val decDeg = asin((yEcl * sin(eps) + zEcl * cos(eps)).coerceIn(-1.0, 1.0)) * 180.0 / PI
            return AstrometryUtils.getMoonAppearance(equinoxMs, raDeg, decDeg)
        }

        val inclinedNew = moonAtEcliptic(0.0)
        assertEquals(MoonPhase.NEW_MOON, inclinedNew.phase)
        assertTrue(inclinedNew.illuminationPercent in 0.1..0.3)
        for ([deltaLon, expectedPhase] in listOf(
            6.5 to MoonPhase.WAXING_CRESCENT, // dRA is ~3.9 deg (< 6.1 deg), catching obliquity sign or dRA bugs
            135.0 to MoonPhase.WAXING_GIBBOUS,
            225.0 to MoonPhase.WANING_GIBBOUS,
            270.0 to MoonPhase.LAST_QUARTER,
            353.5 to MoonPhase.WANING_CRESCENT
        )) {
            assertEquals("deltaLon=$deltaLon", expectedPhase, moonAtEcliptic(deltaLon).phase)
        }

        val stepSun = quarter.sunStepRaDec
        val stepNorth = quarter.northStepRaDec
        assertNotNull(stepSun)
        assertNotNull(stepNorth)

        fun projectSteps(latDeg: Double): Pair<Offset, Offset> {
            val frame = SkyHorizontalFrame.unprecessed(latDeg = latDeg, lstDeg = 90.0)
            val [az, alt] = frame.raDecToAltAz(90.0, 0.0)
            val proj =
                SkyMapProjection(az, alt, fov = 10.0, viewportWidth = 1000f, viewportHeight = 1000f)
            val center = proj.toScreenRaDecOffset(90.0, 0.0, frame)
            return (proj.toScreenRaDecOffset(stepSun!!.first, stepSun.second, frame) - center) to
                    (proj.toScreenRaDecOffset(stepNorth!!.first, stepNorth.second, frame) - center)
        }

        val [northSunDelta, northPoleDelta] = projectSteps(latDeg = 40.0)
        assertTrue(northSunDelta.x > 0f && northPoleDelta.y < 0f)

        val [southSunDelta, southPoleDelta] = projectSteps(latDeg = -35.0)
        assertTrue(southSunDelta.x < 0f && southPoleDelta.y > 0f)
    }

    @Test
    fun celestialPolesAndAltAzGuidanceOffsets() {
        val epoch = utcEpochMs(2026, 12, 29, 8, 0)
        val [lat, lon] = 37.7749 to -122.4194
        val frame = AstrometryUtils.horizontalFrame(lat, lon, epoch)
        val [ncpRa, ncpDec] = AstrometryUtils.celestialPoleRaDecJ2000(epoch, isNorth = true)
        val [scpRa, scpDec] = AstrometryUtils.celestialPoleRaDecJ2000(epoch, isNorth = false)
        val [nAz, nAlt] = frame.raDecToAltAz(ncpRa, ncpDec)
        val [sAz, sAlt] = frame.raDecToAltAz(scpRa, scpDec)
        assertEquals(lat, nAlt, 1e-7)
        assertEquals(-lat, sAlt, 1e-7)
        assertTrue(angularDiffDeg(0.0, nAz) < 1e-6 && angularDiffDeg(180.0, sAz) < 1e-6)
        val [pRa, pDec] = AstrometryUtils.precessToJ2000(0.0, 90.0, 2000.0 + (epoch - 946_728_000_000L) / (365.25 * 86_400_000.0))
        assertTrue(angularDiffDeg(ncpRa, pRa) < 1e-6 && abs(ncpDec - pDec) < 1e-7)
        assertEquals(123.4 to -45.6, AstrometryUtils.precessToJ2000(123.4, -45.6, 2000.0))

        for (curAz in listOf(3.0, 357.0)) {
            val [curRa, curDec] = frame.altAzToRaDec(curAz, lat - 2.0)
            val [dAz, dAlt, angle] = AstrometryUtils.calculateAltAzGuidanceOffsets(
                curRa, curDec, ncpRa, ncpDec, lat, lon, epoch
            )
            val expectedDAz = if (curAz < 180.0) -3.0 else 3.0
            assertEquals(expectedDAz, dAz, 1e-5)
            assertEquals(2.0, dAlt, 1e-5)
            val expectedAngle = atan2(-expectedDAz * cos((lat - 2.0) * PI / 180.0), 2.0) * 180.0 / PI
            assertEquals(expectedAngle, angle, 1e-5)
        }
    }

    @Test
    fun deviceAxesEnuToSkyMapPoseMatchesRotatedProjectors() {
        // Portrait facing North with 90° CW roll: screen right = Down (0,0,-1), up = East (1,0,0), +Z = South (0,-1,0).
        val rolled = deviceAxesEnuToSkyMapPose(0.0, 0.0, -1.0, 1.0, 0.0, 0.0, 0.0, -1.0, 0.0, 0)
        assertEquals(0.0, rolled.azDeg, 1e-6)
        assertEquals(0.0, rolled.altDeg, 1e-6)
        assertEquals(-PI / 2.0, rolled.rollRad, 1e-6)

        // LandscapeRight (90° CCW physical turn) upright facing North: devX=Up, devY=West, devZ=South -> level North.
        val land = deviceAxesEnuToSkyMapPose(0.0, 0.0, 1.0, -1.0, 0.0, 0.0, 0.0, -1.0, 0.0, 90)
        assertEquals(0.0, land.azDeg, 1e-6)
        assertEquals(0.0, land.altDeg, 1e-6)
        assertEquals(0.0, land.rollRad, 1e-6)

        // Zenith pole guard stays finite; rolled SkyMapProjection and EqToScreenProjector match pixel-for-pixel.
        val zenith = deviceAxesEnuToSkyMapPose(-1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, -1.0, 0)
        assertEquals(90.0, zenith.altDeg, 1e-6)
        assertEquals(PI, abs(zenith.rollRad), 1e-6)

        val frame = SkyHorizontalFrame.unprecessed(37.7749, 120.0)
        val [zRa, zDec] = frame.altAzToRaDec(0.0, 90.0)
        val skyPt = SkyMapProjection(rolled.azDeg, rolled.altDeg, 60.0, 1000f, 1000f, rolled.rollRad)
            .toScreenOffset(0.0, 90.0)
        val eqProj = EqToScreenProjector().apply {
            configure(rolled.azDeg, rolled.altDeg, 60.0, 1000f, 1000f, frame, rolled.rollRad)
        }
        val out = FloatArray(2)
        val raRad = zRa * PI / 180.0; val decRad = zDec * PI / 180.0
        eqProj.project(cos(decRad) * cos(raRad), cos(decRad) * sin(raRad), sin(decRad), out, 0)
        assertTrue(skyPt.x < 500f && abs(skyPt.y - 500f) < 1e-2f)
        assertEquals(skyPt.x, out[0], 1e-2f)
        assertEquals(skyPt.y, out[1], 1e-2f)

        // Oblique pose (az=35°, alt=40°, roll=25°, rot=270°) exercises sinAz0*sinAlt0 cross-terms.
        val az = 35.0 * PI / 180.0; val al = 40.0 * PI / 180.0; val rl = 25.0 * PI / 180.0
        val fE = cos(al) * sin(az); val fN = cos(al) * cos(az); val fU = sin(al)
        val rE = cos(az) * cos(rl) - sin(al) * sin(az) * sin(rl)
        val rN = -sin(az) * cos(rl) - sin(al) * cos(az) * sin(rl)
        val rU = cos(al) * sin(rl)
        val uE = -cos(az) * sin(rl) - sin(al) * sin(az) * cos(rl)
        val uN = sin(az) * sin(rl) - sin(al) * cos(az) * cos(rl)
        val uU = cos(al) * cos(rl)
        // rot=270°: devX = -u, devY = r, devZ = -f
        val ob = deviceAxesEnuToSkyMapPose(-uE, -uN, -uU, rE, rN, rU, -fE, -fN, -fU, 270)
        assertEquals(35.0, ob.azDeg, 1e-5)
        assertEquals(40.0, ob.altDeg, 1e-5)
        assertEquals(rl, ob.rollRad, 1e-5)
        val obSky = SkyMapProjection(ob.azDeg, ob.altDeg, 60.0, 1000f, 1000f, ob.rollRad).toScreenOffset(0.0, 90.0)
        eqProj.configure(ob.azDeg, ob.altDeg, 60.0, 1000f, 1000f, frame, ob.rollRad)
        eqProj.project(cos(decRad) * cos(raRad), cos(decRad) * sin(raRad), sin(decRad), out, 0)
        assertEquals(obSky.x, out[0], 1e-2f)
        assertEquals(obSky.y, out[1], 1e-2f)
    }
}
