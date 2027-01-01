// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

private const val DEG_TO_RAD = PI / 180.0
private const val RAD_TO_DEG = 180.0 / PI
private const val RAD_TO_ARCSEC = (180.0 * 3600.0) / PI
private const val AU_KM = 149_597_870.7
private const val LIGHT_TIME_DAYS_PER_AU = 0.005775518331
private const val J2000_EPOCH_MS = 946_728_000_000L
private const val MS_PER_DAY = 86_400_000.0
private const val TT_MINUS_UTC_DAYS = 69.184 / 86_400.0
private const val J2000_JD = 2_451_545.0

// Bundled JUPOS / Sky & Telescope System II GRS anchor (updated on app releases; zero network calls).
private const val GRS_ANCHOR_JD = 2_461_192.5 // 2026-06-01 00:00 UTC
private const val GRS_ANCHOR_LON_SYS2_DEG = 91.0
private const val GRS_DRIFT_DEG_PER_DAY = 0.0575 // ~+1.75 deg/month westward in System II
private const val GRS_MAX_EXTRAPOLATION_DAYS = 730.0
private const val GRS_VISIBLE_HALF_WINDOW_DEG = 50.0
private const val JUPITER_SYS2_RATE_DEG_PER_DAY = 870.2700000

// Measured GRS core pixel column in bundled planet_jupiter.jpg (u = 0.3707 -> (0.5 - u) * 360 = 46.55°W).
private const val JUPITER_TEXTURE_GRS_SYS2_DEG = 46.55

private fun normalizeDeg360(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0

private fun normalizeDegSigned(deg: Double): Double =
    (((deg + 180.0) % 360.0) + 360.0) % 360.0 - 180.0

/** Major planets and Pluto supported by [PlanetEphemeris] and `PlanetPreviewCard`. */
enum class PlanetBody(
    val equatorialRadiusKm: Double,
    val flattening: Double,
    val texturePrimeU: Float,
    val showIllumination: Boolean
) {
    MERCURY(
        equatorialRadiusKm = 2439.7,
        flattening = 0.0,
        texturePrimeU = 0.5f,
        showIllumination = true
    ),
    VENUS(
        equatorialRadiusKm = 6051.8,
        flattening = 0.0,
        texturePrimeU = 0.5f,
        showIllumination = true
    ),
    MARS(
        equatorialRadiusKm = 3396.19,
        flattening = 0.00589,
        texturePrimeU = 0.5f,
        showIllumination = true
    ),
    JUPITER(
        equatorialRadiusKm = 71492.0,
        flattening = 0.06487,
        texturePrimeU = 0.5f,
        showIllumination = false
    ),
    SATURN(
        equatorialRadiusKm = 60268.0,
        flattening = 0.09796,
        texturePrimeU = 0.5f,
        showIllumination = false
    ),
    URANUS(
        equatorialRadiusKm = 25559.0,
        flattening = 0.0229,
        texturePrimeU = 0.5f,
        showIllumination = false
    ),
    NEPTUNE(
        equatorialRadiusKm = 24764.0,
        flattening = 0.0171,
        texturePrimeU = 0.5f,
        showIllumination = false
    ),
    PLUTO(
        equatorialRadiusKm = 1188.3,
        flattening = 0.0,
        texturePrimeU = 0.0f,
        showIllumination = false
    );

    companion object {
        fun fromCatalogObject(obj: CatalogObject): PlanetBody? =
            if (obj.catalogLabel == "Planet") {
                entries.firstOrNull { it.name.equals(obj.catalogEntry, ignoreCase = true) }
            } else {
                null
            }
    }
}

/**
 * Physical appearance and orientation geometry of a planet at a given instant, computed from
 * IAU WGCCRE rotational elements and DE421 topocentric `(ra, dec, distanceAu)`.
 */
@Immutable
data class PlanetAppearance(
    val body: PlanetBody,
    val distanceAu: Double,
    val angularDiameterArcsec: Double,
    val phaseAngleRad: Double,
    val subEarthLatDeg: Double,
    val subEarthLonEastDeg: Double,
    /** Texture-lookup sub-Earth East longitude (shifted on Jupiter so the texture's GRS matches JUPOS). */
    val renderSubEarthLonEastDeg: Double,
    val subSolarLatDeg: Double,
    /** Planetocentric East longitude of the Sun relative to the sub-Earth meridian (`λ_S - λ_E`). */
    val subSolarLonDeltaDeg: Double,
    val northPoleStepRaDec: Pair<Double, Double>?,
    /** Nearest (when [isGrsVisible]) or next System II GRS transit UTC ms; `null` if non-Jupiter or outside ±2 yr. */
    val grsTransitMs: Long? = null,
    val isGrsVisible: Boolean = false
) {
    /** Illuminated disc fraction in percent (`0.0..100.0`). */
    val illuminationPercent: Double
        get() = (50.0 * (1.0 + cos(phaseAngleRad))).coerceIn(0.0, 100.0)
}

/**
 * Self-contained IAU WGCCRE physical ephemeris calculator for planets (Mercury–Pluto),
 * including TT + light-time correction, 3D solar illumination geometry, and Jupiter GRS transit tracking.
 */
object PlanetEphemeris {

    /**
     * Computes [PlanetAppearance] at [epochMs] UTC from J2000 topocentric `(raDeg, decDeg, distanceAu)`.
     */
    fun compute(
        body: PlanetBody,
        epochMs: Long,
        raDeg: Double,
        decDeg: Double,
        distanceAu: Double
    ): PlanetAppearance {
        val dObs = (epochMs - J2000_EPOCH_MS) / MS_PER_DAY + TT_MINUS_UTC_DAYS
        val dEmit = dObs - distanceAu * LIGHT_TIME_DAYS_PER_AU
        val tCenturies = dEmit / 36525.0

        val [poleRaDeg, poleDecDeg, wDeg] = rotationalElements(body, dEmit, tCenturies)

        // Observer-to-planet unit vector in J2000/ICRS
        val raRad = raDeg * DEG_TO_RAD
        val decRad = decDeg * DEG_TO_RAD
        val cosDec = cos(decRad)
        val rx = cosDec * cos(raRad)
        val ry = cosDec * sin(raRad)
        val rz = sin(decRad)

        // Planet-to-Earth unit vector
        val ex = -rx
        val ey = -ry
        val ez = -rz

        // Observer-to-Sun vector in AU (Almanac low-precision Earth radius vector + J2000 Sun RA/Dec)
        val [sunRaDeg, sunDecDeg] = AstrometryUtils.getSunCoordinates(epochMs)
        val gSunRad = normalizeDeg360(357.528 + 0.9856003 * dObs) * DEG_TO_RAD
        val rSunAu = 1.00014 - 0.01671 * cos(gSunRad) - 0.00014 * cos(2.0 * gSunRad)
        val sunRaRad = sunRaDeg * DEG_TO_RAD
        val sunDecRad = sunDecDeg * DEG_TO_RAD
        val cosSunDec = cos(sunDecRad)
        val sxObs = rSunAu * cosSunDec * cos(sunRaRad)
        val syObs = rSunAu * cosSunDec * sin(sunRaRad)
        val szObs = rSunAu * sin(sunDecRad)

        // Planet-to-Sun unit vector: v_S = r_Sun - distanceAu * r_Planet
        val vsx = sxObs - distanceAu * rx
        val vsy = syObs - distanceAu * ry
        val vsz = szObs - distanceAu * rz
        val vsLen = sqrt(vsx * vsx + vsy * vsy + vsz * vsz).coerceAtLeast(1e-12)
        val uxS = vsx / vsLen
        val uyS = vsy / vsLen
        val uzS = vsz / vsLen

        val phaseAngleRad = acos((ex * uxS + ey * uyS + ez * uzS).coerceIn(-1.0, 1.0))

        // Right-handed IAU body-fixed orthonormal basis (X_p, Y_p, Z_p) in J2000/ICRS
        val a0 = poleRaDeg * DEG_TO_RAD
        val d0 = poleDecDeg * DEG_TO_RAD
        val wRad = normalizeDeg360(wDeg) * DEG_TO_RAD
        val cosA0 = cos(a0)
        val sinA0 = sin(a0)
        val cosD0 = cos(d0)
        val sinD0 = sin(d0)
        val cosW = cos(wRad)
        val sinW = sin(wRad)

        val zpx = cosD0 * cosA0
        val zpy = cosD0 * sinA0

        val qx = -sinA0
        // qz = 0

        val rpx = -sinD0 * cosA0
        val rpy = -sinD0 * sinA0

        val xpx = cosW * qx + sinW * rpx
        val xpy = cosW * cosA0 + sinW * rpy
        val xpz = sinW * cosD0

        val ypx = -sinW * qx + cosW * rpx
        val ypy = -sinW * cosA0 + cosW * rpy
        val ypz = cosW * cosD0

        // Planetocentric (latitude, East longitude) for sub-Earth and sub-Solar directions
        val subEarthLatDeg =
            asin((ex * zpx + ey * zpy + ez * sinD0).coerceIn(-1.0, 1.0)) * RAD_TO_DEG
        val subEarthLonEastDeg = normalizeDegSigned(
            atan2(ex * ypx + ey * ypy + ez * ypz, ex * xpx + ey * xpy + ez * xpz) * RAD_TO_DEG
        )

        val subSolarLatDeg =
            asin((uxS * zpx + uyS * zpy + uzS * sinD0).coerceIn(-1.0, 1.0)) * RAD_TO_DEG
        val subSolarLonEastDeg = normalizeDegSigned(
            atan2(uxS * ypx + uyS * ypy + uzS * ypz, uxS * xpx + uyS * xpy + uzS * xpz) * RAD_TO_DEG
        )
        val subSolarLonDeltaDeg = normalizeDegSigned(subSolarLonEastDeg - subEarthLonEastDeg)

        val angularDiameterArcsec = 2.0 * asin(
            (body.equatorialRadiusKm / (distanceAu * AU_KM)).coerceIn(0.0, 1.0)
        ) * RAD_TO_ARCSEC

        val northPoleStepRaDec =
            AstrometryUtils.stepTowardRaDec(raDeg, decDeg, poleRaDeg, poleDecDeg)

        // Jupiter GRS drift projection & transit calculation
        var renderSubEarthLonEastDeg = subEarthLonEastDeg
        var grsTransitMs: Long? = null
        var isGrsVisible = false
        if (body == PlanetBody.JUPITER) {
            val jd = J2000_JD + dObs
            val daysFromAnchor = jd - GRS_ANCHOR_JD
            val grsLonSys2 = normalizeDeg360(
                GRS_ANCHOR_LON_SYS2_DEG + GRS_DRIFT_DEG_PER_DAY * daysFromAnchor
            )
            // Shift Jupiter's texture lookup so the texture's painted GRS lands at grsLonSys2.
            renderSubEarthLonEastDeg = normalizeDegSigned(
                subEarthLonEastDeg + (grsLonSys2 - JUPITER_TEXTURE_GRS_SYS2_DEG)
            )
            if (abs(daysFromAnchor) <= GRS_MAX_EXTRAPOLATION_DAYS) {
                val cmSys2 = normalizeDeg360(-subEarthLonEastDeg)
                val deltaSigned = normalizeDegSigned(grsLonSys2 - cmSys2)
                isGrsVisible = abs(deltaSigned) <= GRS_VISIBLE_HALF_WINDOW_DEG
                val effectiveRate = JUPITER_SYS2_RATE_DEG_PER_DAY - GRS_DRIFT_DEG_PER_DAY
                val deltaToReport = if (isGrsVisible) {
                    deltaSigned
                } else {
                    normalizeDeg360(deltaSigned)
                }
                grsTransitMs =
                    epochMs + ((deltaToReport / effectiveRate) * MS_PER_DAY).roundToLong()
            }
        }

        return PlanetAppearance(
            body = body,
            distanceAu = distanceAu,
            angularDiameterArcsec = angularDiameterArcsec,
            phaseAngleRad = phaseAngleRad,
            subEarthLatDeg = subEarthLatDeg,
            subEarthLonEastDeg = subEarthLonEastDeg,
            renderSubEarthLonEastDeg = renderSubEarthLonEastDeg,
            subSolarLatDeg = subSolarLatDeg,
            subSolarLonDeltaDeg = subSolarLonDeltaDeg,
            northPoleStepRaDec = northPoleStepRaDec,
            grsTransitMs = grsTransitMs,
            isGrsVisible = isGrsVisible
        )
    }

    /**
     * Returns IAU WGCCRE J2000 `(poleRaDeg, poleDecDeg, primeMeridianWDeg)` at light-time-corrected
     * TT days [d] and Julian centuries [t] from J2000.0.
     */
    private fun rotationalElements(
        body: PlanetBody,
        d: Double,
        t: Double
    ): Triple<Double, Double, Double> = when (body) {
        PlanetBody.MERCURY -> Triple(
            281.0103 - 0.0328 * t,
            61.4155 - 0.0049 * t,
            329.5988 + 6.1385108 * d
        )

        PlanetBody.VENUS -> Triple(
            272.76,
            67.16,
            160.20 - 1.4813688 * d
        )

        PlanetBody.MARS -> Triple(
            317.68143 - 0.1061 * t,
            52.88650 - 0.0609 * t,
            176.630 + 350.89198226 * d
        )

        PlanetBody.JUPITER -> Triple(
            268.056595 - 0.006499 * t,
            64.495303 + 0.002413 * t,
            43.30 + JUPITER_SYS2_RATE_DEG_PER_DAY * d
        )

        PlanetBody.SATURN -> Triple(
            40.589 - 0.036 * t,
            83.537 - 0.004 * t,
            38.90 + 810.7939024 * d
        )

        PlanetBody.URANUS -> Triple(
            257.311,
            -15.175,
            203.81 - 501.1600928 * d
        )

        PlanetBody.NEPTUNE -> {
            val nRad = (357.85 + 52.316 * t) * DEG_TO_RAD
            Triple(
                299.36 + 0.70 * sin(nRad),
                43.46 - 0.51 * cos(nRad),
                249.978 + 541.1397757 * d - 0.48 * sin(nRad)
            )
        }
        // IAU 2009/2015 dwarf-planet positive right-hand pole (matches NASA New Horizons maps).
        PlanetBody.PLUTO -> Triple(
            132.993,
            -6.163,
            302.695 + 56.3625225 * d
        )
    }
}
