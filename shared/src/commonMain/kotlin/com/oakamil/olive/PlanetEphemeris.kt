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
import kotlin.math.log10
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
    val showIllumination: Boolean,
    val primaryMoonOrbitRp: Float = 0f,
    val maxMoonOrbitRp: Float = primaryMoonOrbitRp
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
        showIllumination = true,
        primaryMoonOrbitRp = 7.2f
    ),
    JUPITER(
        equatorialRadiusKm = 71492.0,
        flattening = 0.06487,
        texturePrimeU = 0.5f,
        showIllumination = false,
        primaryMoonOrbitRp = 27.0f
    ),
    SATURN(
        equatorialRadiusKm = 60268.0,
        flattening = 0.09796,
        texturePrimeU = 0.5f,
        showIllumination = false,
        primaryMoonOrbitRp = 21.0f,
        maxMoonOrbitRp = 60.0f
    ),
    URANUS(
        equatorialRadiusKm = 25559.0,
        flattening = 0.0229,
        texturePrimeU = 0.5f,
        showIllumination = false,
        primaryMoonOrbitRp = 23.5f
    ),
    NEPTUNE(
        equatorialRadiusKm = 24764.0,
        flattening = 0.0171,
        texturePrimeU = 0.5f,
        showIllumination = false,
        primaryMoonOrbitRp = 15.0f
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
 * Projected 3D position of a regular planetary moon in camera-aligned planetary radii (`R_p`,
 * matching `PlanetSphereMesh` and `SaturnRingMesh`: `+x` right, `-y` north pole up, `+depth` in front).
 */
@Immutable
data class PlanetaryMoonPosition(
    val name: String,
    /** Current apparent visual magnitude (accounts for solar/Earth distance, phase, and Iapetus asymmetry). */
    val magnitude: Double,
    val xRp: Float,
    val yRp: Float,
    val depthRp: Float,
    val radiusRp: Float,
    val isEclipsed: Boolean,
    val isOcculted: Boolean,
    val isTransiting: Boolean,
    /** Projected `(xRp, yRp)` shadow umbra dot on the planet's visible front globe, if transiting. */
    val shadowOnGlobe: Pair<Float, Float>?
)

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
    val isGrsVisible: Boolean = false,
    /** Curated regular moons (mean opposition `V <= 15`) sorted brightest-first by current magnitude. */
    val moons: List<PlanetaryMoonPosition> = emptyList()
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

        val moons = if (body.maxMoonOrbitRp > 0f) {
            val psiE = atan2(ex * rpx + ey * rpy + ez * cosD0, ex * qx + ey * cosA0)
            computeMoons(
                body = body,
                dEmit = dEmit,
                sunDistAu = vsLen,
                earthDistAu = distanceAu,
                phaseDeg = phaseAngleRad * RAD_TO_DEG,
                qx = qx, qy = cosA0,
                rpx = rpx, rpy = rpy, rpz = cosD0,
                zpx = zpx, zpy = zpy, zpz = sinD0,
                cosPsiE = cos(psiE), sinPsiE = sin(psiE),
                cosPhiE = cos(subEarthLatDeg * DEG_TO_RAD),
                sinPhiE = sin(subEarthLatDeg * DEG_TO_RAD),
                subSolarLatRad = subSolarLatDeg * DEG_TO_RAD,
                subSolarLonDeltaRad = subSolarLonDeltaDeg * DEG_TO_RAD
            )
        } else {
            emptyList()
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
            isGrsVisible = isGrsVisible,
            moons = moons
        )
    }

    /**
     * J2000 (2000-01-01.5 TDB) mean Keplerian elements in the moon's Laplace/equatorial plane
     * (`refPoleRaDeg/DecDeg` overrides the parent planet's IAU pole when tilted or retrograde).
     */
    private class MoonElements(
        val name: String,
        val absMagH: Double,
        val radiusKm: Double,
        val aKm: Double,
        val e: Double,
        val iDeg: Double,
        val w0Deg: Double,
        pOmegaYr: Double,
        val om0Deg: Double,
        pNodeYr: Double,
        val m0Deg: Double,
        nSidDegPerDay: Double,
        val castShadow: Boolean = false,
        val refPoleRaDeg: Double? = null,
        val refPoleDecDeg: Double? = null
    ) {
        val omDotDegPerDay: Double = if (pNodeYr != 0.0) -360.0 / (pNodeYr * 365.25) else 0.0
        val wDotDegPerDay: Double = when {
            pOmegaYr != 0.0 -> 360.0 / (pOmegaYr * 365.25)
            iDeg < 90.0 -> -omDotDegPerDay
            else -> 0.0
        }
        val nAnomDegPerDay: Double =
            nSidDegPerDay - if (iDeg < 90.0) wDotDegPerDay + omDotDegPerDay else 0.0
    }

    // J2000 elements & H magnitudes calibrated against JPL Horizons (MAR099, JUP365, SAT441, URA182, NEP098).
    private val MOONS_BY_BODY: Map<PlanetBody, List<MoonElements>> = mapOf(
        PlanetBody.MARS to listOf(
            MoonElements(
                "Phobos",
                11.71,
                11.3,
                9378.5,
                0.0151,
                1.075,
                215.71,
                1.132,
                169.65,
                2.265,
                189.82,
                1128.84499
            ),
            MoonElements(
                "Deimos",
                12.80,
                6.2,
                23457.0,
                0.0002,
                1.79,
                0.0,
                0.0,
                54.3,
                56.2,
                205.0,
                285.161887,
                refPoleRaDeg = 316.6,
                refPoleDecDeg = 53.5
            )
        ),
        PlanetBody.JUPITER to listOf(
            MoonElements(
                "Ganymede",
                -2.09,
                2634.1,
                1070400.0,
                0.0013,
                0.177,
                198.3,
                68.301,
                58.5,
                137.812,
                324.8,
                50.31760922,
                castShadow = true,
                refPoleRaDeg = 268.2,
                refPoleDecDeg = 64.6
            ),
            MoonElements(
                "Io",
                -1.65,
                1821.6,
                421800.0,
                0.0,
                0.036,
                49.1,
                1.333,
                0.0,
                0.0,
                330.9,
                203.48895538,
                castShadow = true
            ),
            MoonElements(
                "Europa",
                -1.41,
                1560.8,
                671100.0,
                0.0,
                0.466,
                45.0,
                1.394,
                184.0,
                30.202,
                345.4,
                101.37472459,
                castShadow = true
            ),
            MoonElements(
                "Callisto",
                -0.96,
                2410.3,
                1882700.0,
                0.0074,
                0.192,
                43.8,
                277.921,
                309.1,
                577.264,
                87.4,
                21.57107095,
                castShadow = true,
                refPoleRaDeg = 268.7,
                refPoleDecDeg = 64.8
            ),
            MoonElements(
                "Amalthea",
                7.34,
                83.5,
                181400.0,
                0.0032,
                0.374,
                154.66,
                0.196,
                282.64,
                0.393,
                336.27,
                722.63172
            )
        ),
        PlanetBody.SATURN to listOf(
            MoonElements(
                "Titan",
                -1.45,
                2574.7,
                1221900.0,
                0.0288,
                0.349,
                183.01,
                346.68,
                25.40,
                687.37,
                163.31,
                22.5769768,
                castShadow = true,
                refPoleRaDeg = 36.4,
                refPoleDecDeg = 84.0
            ),
            MoonElements(
                "Rhea",
                -0.07,
                763.8,
                527200.0,
                0.0010,
                0.345,
                218.95,
                33.939,
                346.17,
                35.775,
                207.05,
                79.69004720,
                castShadow = true
            ),
            MoonElements(
                "Tethys",
                0.43,
                531.1,
                295000.0,
                0.0001,
                1.091,
                296.88,
                0.0,
                259.77,
                4.982,
                351.70,
                190.69791226,
                castShadow = true
            ),
            MoonElements(
                "Dione",
                0.63,
                561.4,
                377700.0,
                0.0022,
                0.028,
                276.69,
                11.698,
                288.14,
                0.0,
                332.08,
                131.53493193,
                castShadow = true
            ),
            MoonElements(
                "Iapetus",
                1.33,
                734.5,
                3561700.0,
                0.0283,
                7.570,
                277.59,
                1662.9,
                74.63,
                3130.3,
                208.02,
                4.53795125,
                refPoleRaDeg = 288.7,
                refPoleDecDeg = 78.9
            ),
            MoonElements(
                "Enceladus",
                1.93,
                252.1,
                238400.0,
                0.0047,
                0.009,
                226.35,
                2.916,
                309.08,
                0.0,
                6.95,
                262.7318996,
                castShadow = true
            ),
            MoonElements(
                "Mimas",
                3.13,
                198.2,
                186000.0,
                0.0196,
                1.574,
                337.94,
                0.493,
                173.00,
                0.986,
                9.98,
                381.994497,
                castShadow = true
            )
        ),
        // Uranus moons orbit prograde around Uranus's positive spin pole (77.311°, +15.175°), antipodal to IAU north.
        PlanetBody.URANUS to listOf(
            MoonElements(
                "Titania",
                0.96,
                788.4,
                436298.0,
                0.0011,
                0.079,
                184.0,
                579.928,
                29.5,
                1644.65,
                68.1,
                41.3514316,
                refPoleRaDeg = 77.311,
                refPoleDecDeg = 15.175
            ),
            MoonElements(
                "Oberon",
                1.17,
                761.4,
                583511.0,
                0.0014,
                0.068,
                132.2,
                158.604,
                76.8,
                192.798,
                143.6,
                26.7394932,
                refPoleRaDeg = 77.311,
                refPoleDecDeg = 15.175
            ),
            MoonElements(
                "Ariel",
                1.39,
                578.9,
                190929.0,
                0.0012,
                0.041,
                9.6,
                28.901,
                0.0,
                0.0,
                193.5,
                142.8356681,
                refPoleRaDeg = 77.311,
                refPoleDecDeg = 15.175
            ),
            MoonElements(
                "Umbriel",
                2.04,
                584.7,
                265986.0,
                0.0039,
                0.128,
                183.4,
                64.126,
                174.8,
                129.945,
                253.0,
                86.8688923,
                refPoleRaDeg = 77.311,
                refPoleDecDeg = 15.175
            )
        ),
        PlanetBody.NEPTUNE to listOf(
            MoonElements(
                "Triton",
                -1.30,
                1353.4,
                354800.0,
                0.0,
                156.83,
                0.0,
                0.0,
                177.87,
                -687.3,
                58.60,
                61.258695,
                refPoleRaDeg = 299.36,
                refPoleDecDeg = 43.46
            )
        )
    )

    internal fun moonNamesFor(body: PlanetBody): List<String> =
        MOONS_BY_BODY[body]?.map { it.name }.orEmpty()

    private fun computeMoons(
        body: PlanetBody,
        dEmit: Double,
        sunDistAu: Double,
        earthDistAu: Double,
        phaseDeg: Double,
        qx: Double, qy: Double,
        rpx: Double, rpy: Double, rpz: Double,
        zpx: Double, zpy: Double, zpz: Double,
        cosPsiE: Double, sinPsiE: Double,
        cosPhiE: Double, sinPhiE: Double,
        subSolarLatRad: Double,
        subSolarLonDeltaRad: Double
    ): List<PlanetaryMoonPosition> {
        val specs = MOONS_BY_BODY[body] ?: return emptyList()
        val rpKm = body.equatorialRadiusKm
        val b = 1.0 - body.flattening
        val invB = 1.0 / b
        val invBSq = invB * invB
        val bProj = sqrt(b * b * cosPhiE * cosPhiE + sinPhiE * sinPhiE)
        val distPhaseMag =
            5.0 * log10((sunDistAu * earthDistAu).coerceAtLeast(1e-6)) + 0.03 * phaseDeg

        val cosPhiS = cos(subSolarLatRad)
        val sbx = cosPhiS * sin(subSolarLonDeltaRad)
        val sby = sin(subSolarLatRad)
        val sbz = cosPhiS * cos(subSolarLonDeltaRad)
        val syScaled = sby * invB
        val sNormSq = (sbx * sbx + syScaled * syScaled + sbz * sbz).coerceAtLeast(1e-12)

        // Precompute resonance phases once for Jupiter (Io/Europa) and Saturn (Mimas/Tethys).
        var phiIoEu = 0.0
        var phiEuGa = 0.0
        if (body == PlanetBody.JUPITER) {
            val l1 = 380.0 + 203.48895538 * dEmit
            val l2 = 574.4 + 101.37472459 * dEmit
            val l3 = 581.6 + 50.31760922 * dEmit
            phiIoEu = normalizeDeg360(2.0 * (l1 - l2)) * DEG_TO_RAD
            phiEuGa = normalizeDeg360(2.0 * (l2 - l3)) * DEG_TO_RAD
        }
        val sinMimasTethys = if (body == PlanetBody.SATURN) {
            sin(normalizeDeg360(141.0 + 0.013926 * dEmit) * DEG_TO_RAD)
        } else {
            0.0
        }

        return specs.map { spec ->
            var dLonDeg = 0.0
            var drFrac = 0.0
            when (spec.name) {
                "Io" -> {
                    dLonDeg = 0.472 * sin(phiIoEu); drFrac = -0.0041 * cos(phiIoEu)
                }

                "Europa" -> {
                    dLonDeg = 1.065 * sin(phiEuGa); drFrac = -0.0094 * cos(phiEuGa)
                }

                "Mimas" -> dLonDeg = 43.57 * sinMimasTethys
                "Tethys" -> dLonDeg = -2.07 * sinMimasTethys
            }

            val mRad =
                normalizeDeg360(spec.m0Deg + spec.nAnomDegPerDay * dEmit + dLonDeg) * DEG_TO_RAD
            val wRad = normalizeDeg360(spec.w0Deg + spec.wDotDegPerDay * dEmit) * DEG_TO_RAD
            val omRad = normalizeDeg360(spec.om0Deg + spec.omDotDegPerDay * dEmit) * DEG_TO_RAD
            val incRad = spec.iDeg * DEG_TO_RAD

            // 2-step Newton-Raphson Kepler equation solve (exact to < 1e-8 for e <= 0.03).
            val e = spec.e
            var eccAnom = mRad + e * sin(mRad)
            if (e > 1e-6) {
                repeat(2) {
                    eccAnom -= (eccAnom - e * sin(eccAnom) - mRad) / (1.0 - e * cos(eccAnom))
                }
            }
            val aRp = (spec.aKm / rpKm) * (1.0 + drFrac)
            val xOrb = aRp * (cos(eccAnom) - e)
            val yOrb = aRp * sqrt((1.0 - e * e).coerceAtLeast(0.0)) * sin(eccAnom)

            val cw = cos(wRad)
            val sw = sin(wRad)
            val cO = cos(omRad)
            val sO = sin(omRad)
            val ci = cos(incRad)
            val si = sin(incRad)

            val qRef = (cO * cw - sO * sw * ci) * xOrb + (-cO * sw - sO * cw * ci) * yOrb
            val rRef = (sO * cw + cO * sw * ci) * xOrb + (-sO * sw + cO * cw * ci) * yOrb
            val zRef = (sw * si) * xOrb + (cw * si) * yOrb

            // Transform to parent planet's (Q, R, Z_p) equatorial basis when using a tilted/spin reference pole.
            val qp: Double
            val rp: Double
            val zp: Double
            if (spec.refPoleRaDeg != null && spec.refPoleDecDeg != null) {
                val raR = spec.refPoleRaDeg * DEG_TO_RAD
                val decR = spec.refPoleDecDeg * DEG_TO_RAD
                val caR = cos(raR)
                val saR = sin(raR)
                val cdR = cos(decR)
                val sdR = sin(decR)
                val mx = qRef * (-saR) + rRef * (-sdR * caR) + zRef * (cdR * caR)
                val my = qRef * caR + rRef * (-sdR * saR) + zRef * (cdR * saR)
                val mz = rRef * cdR + zRef * sdR
                qp = mx * qx + my * qy
                rp = mx * rpx + my * rpy + mz * rpz
                zp = mx * zpx + my * zpy + mz * zpz
            } else {
                qp = qRef; rp = rRef; zp = zRef
            }

            // Camera-aligned planet-local coordinates matching PlanetSphereMesh (+x right, +y north, +z Earthward).
            val zb = qp * cosPsiE + rp * sinPsiE
            val xb = -qp * sinPsiE + rp * cosPsiE

            val xRp = xb.toFloat()
            val yRp = (-(zp * cosPhiE - zb * sinPhiE)).toFloat()
            val depthRp = (zb * cosPhiE + zp * sinPhiE).toFloat()

            // Oblate 1/b cylindrical umbra check for eclipse and ray-ellipsoid intersection for shadow transit.
            val pyScaled = zp * invB
            val pDotS = xb * sbx + pyScaled * syScaled + zb * sbz
            val pNormSq = xb * xb + pyScaled * pyScaled + zb * zb
            val isEclipsed = pDotS < 0.0 && (pNormSq - (pDotS * pDotS) / sNormSq) < 1.0

            var shadowOnGlobe: Pair<Float, Float>? = null
            if (spec.castShadow && pDotS > 0.0) {
                val disc = pDotS * pDotS - sNormSq * (pNormSq - 1.0)
                if (disc >= 0.0) {
                    val tHit = (pDotS - sqrt(disc)) / sNormSq
                    val hx = xb - tHit * sbx
                    val hy = zp - tHit * sby
                    val hz = zb - tHit * sbz
                    val sEarth = hz * cosPhiE + (hy * invBSq) * sinPhiE
                    if (sEarth > 0.0) {
                        shadowOnGlobe = hx.toFloat() to (-(hy * cosPhiE - hz * sinPhiE)).toFloat()
                    }
                }
            }

            val nyDisc = (-(zp * cosPhiE - zb * sinPhiE)) / bProj
            val insideDisc = xb * xb + nyDisc * nyDisc <= 1.0
            val isOcculted = depthRp < 0f && insideDisc
            val isTransiting = depthRp >= 0f && insideDisc

            // Iapetus trailing (Western, +x) hemisphere is ~1.7 mag brighter than leading (Eastern, -x).
            val iapetusDelta = if (spec.name == "Iapetus") {
                -0.85 * (xb / aRp).coerceIn(-1.0, 1.0)
            } else {
                0.0
            }
            val apparentMag = spec.absMagH + distPhaseMag + iapetusDelta

            PlanetaryMoonPosition(
                name = spec.name,
                magnitude = apparentMag,
                xRp = xRp,
                yRp = yRp,
                depthRp = depthRp,
                radiusRp = (spec.radiusKm / rpKm).toFloat(),
                isEclipsed = isEclipsed,
                isOcculted = isOcculted,
                isTransiting = isTransiting,
                shadowOnGlobe = shadowOnGlobe
            )
        }.sortedBy { it.magnitude }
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
