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
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

private const val DEG_TO_RAD = PI / 180.0
private const val RAD_TO_DEG = 180.0 / PI
private const val ARCSEC_TO_RAD = PI / (180.0 * 3600.0)
private const val J2000_EPOCH_MS = 946_728_000_000L
private const val OBLIQUITY_J2000_RAD = 23.4392911 * DEG_TO_RAD
private val COS_OBLIQUITY_J2000 = cos(OBLIQUITY_J2000_RAD)
private val SIN_OBLIQUITY_J2000 = sin(OBLIQUITY_J2000_RAD)
private const val PRINCIPAL_PHASE_HALF_WINDOW_DEG = 6.1

private fun normalizeDeg360(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0

private fun raDecToVector(raDeg: Double, decDeg: Double): Triple<Double, Double, Double> {
    val raRad = raDeg * DEG_TO_RAD
    val decRad = decDeg * DEG_TO_RAD
    val cosDec = cos(decRad)
    return Triple(cosDec * cos(raRad), cosDec * sin(raRad), sin(decRad))
}

private fun vectorToRaDec(x: Double, y: Double, z: Double): Pair<Double, Double> {
    val decDeg = (asin(z.coerceIn(-1.0, 1.0)) * RAD_TO_DEG).coerceIn(-90.0, 90.0)
    val raDeg = normalizeDeg360(atan2(y, x) * RAD_TO_DEG)
    return Pair(raDeg, decDeg)
}

data class AltAz(val alt: Double, val az: Double)

/** Eight standard astronomical lunar phases ordered across a synodic cycle. */
enum class MoonPhase {
    NEW_MOON,
    WAXING_CRESCENT,
    FIRST_QUARTER,
    WAXING_GIBBOUS,
    FULL_MOON,
    WANING_GIBBOUS,
    LAST_QUARTER,
    WANING_CRESCENT
}

/** Ephemeris geometry needed to render the Moon's phase, orientation, and brightness. */
data class MoonAppearance(
    val phaseAngleRad: Double,
    val elongationDeg: Double,
    val northStepRaDec: Pair<Double, Double>?,
    val sunStepRaDec: Pair<Double, Double>?
) {
    /** Illuminated disc fraction in percent (`0.0..100.0`). */
    val illuminationPercent: Double
        get() = (50.0 * (1.0 + cos(phaseAngleRad))).coerceIn(0.0, 100.0)

    /** Apparent visual magnitude via Allen / Krisciunas-Schaefer lunar phase curve. */
    val magnitude: Double
        get() {
            val g = (phaseAngleRad * RAD_TO_DEG).coerceIn(0.0, 180.0)
            val g2 = g * g
            return -12.73 + 0.026 * g + 4.0e-9 * g2 * g2
        }

    /** Astronomical lunar phase derived from ecliptic longitude elongation (`0°..360°`). */
    val phase: MoonPhase
        get() {
            val e = normalizeDeg360(elongationDeg)
            val w = PRINCIPAL_PHASE_HALF_WINDOW_DEG
            return when {
                e <= w || e >= 360.0 - w -> MoonPhase.NEW_MOON
                e < 90.0 - w -> MoonPhase.WAXING_CRESCENT
                e <= 90.0 + w -> MoonPhase.FIRST_QUARTER
                e < 180.0 - w -> MoonPhase.WAXING_GIBBOUS
                e <= 180.0 + w -> MoonPhase.FULL_MOON
                e < 270.0 - w -> MoonPhase.WANING_GIBBOUS
                e <= 270.0 + w -> MoonPhase.LAST_QUARTER
                else -> MoonPhase.WANING_CRESCENT
            }
        }
}

/**
 * Orthogonal 3x3 IAU 1976 / Lieske (Meeus Ch. 21) equatorial precession matrix `P`
 * mapping J2000/ICRS unit vectors to Mean Equator and Equinox of Date (`v_date = P * v_J2000`).
 * Inverse (`date -> J2000`) is the exact transpose `P^T`.
 */
private class PrecessionMatrix(
    private val m00: Double, private val m01: Double, private val m02: Double,
    private val m10: Double, private val m11: Double, private val m12: Double,
    private val m20: Double, private val m21: Double, private val m22: Double
) {
    fun dateToJ2000(x: Double, y: Double, z: Double): Triple<Double, Double, Double> {
        if (this === IDENTITY) return Triple(x, y, z)
        return Triple(
            m00 * x + m10 * y + m20 * z,
            m01 * x + m11 * y + m21 * z,
            m02 * x + m12 * y + m22 * z
        )
    }

    companion object {
        val IDENTITY = PrecessionMatrix(
            1.0, 0.0, 0.0,
            0.0, 1.0, 0.0,
            0.0, 0.0, 1.0
        )

        fun forEpochMs(utcTimeMs: Long): PrecessionMatrix {
            if (utcTimeMs == J2000_EPOCH_MS) return IDENTITY
            val t = (utcTimeMs - J2000_EPOCH_MS) / (36525.0 * 86_400_000.0)
            val t2 = t * t
            val t3 = t2 * t
            val zeta = (2306.2181 * t + 0.30188 * t2 + 0.017998 * t3) * ARCSEC_TO_RAD
            val z = (2306.2181 * t + 1.09468 * t2 + 0.018203 * t3) * ARCSEC_TO_RAD
            val theta = (2004.3109 * t - 0.42665 * t2 - 0.041833 * t3) * ARCSEC_TO_RAD

            val cz = cos(z)
            val sz = sin(z)
            val ct = cos(theta)
            val st = sin(theta)
            val czeta = cos(zeta)
            val szeta = sin(zeta)

            return PrecessionMatrix(
                m00 = cz * ct * czeta - sz * szeta,
                m01 = -cz * ct * szeta - sz * czeta,
                m02 = -cz * st,
                m10 = sz * ct * czeta + cz * szeta,
                m11 = -sz * ct * szeta + cz * czeta,
                m12 = -sz * st,
                m20 = st * czeta,
                m21 = -st * szeta,
                m22 = ct
            )
        }
    }
}

/**
 * Observer's local horizontal `(North, East, Up)` orthonormal basis expressed directly
 * in J2000/ICRS equatorial coordinates, pre-rotated by `P^T` for the observer's epoch.
 */
@Immutable
data class SkyHorizontalFrame(
    val nx: Double, val ny: Double, val nz: Double,
    val ex: Double, val ey: Double, val ez: Double,
    val ux: Double, val uy: Double, val uz: Double
) {
    /** Converts J2000 `(raDeg, decDeg)` to precessed horizontal `(azDeg, altDeg)`. */
    fun raDecToAltAz(raDeg: Double, decDeg: Double): Pair<Double, Double> {
        val raRad = raDeg * DEG_TO_RAD
        val decRad = decDeg * DEG_TO_RAD
        val cosDec = cos(decRad)
        val vx = cosDec * cos(raRad)
        val vy = cosDec * sin(raRad)
        val vz = sin(decRad)

        val n = nx * vx + ny * vy + nz * vz
        val e = ex * vx + ey * vy + ez * vz
        val u = ux * vx + uy * vy + uz * vz

        val altDeg = (asin(u.coerceIn(-1.0, 1.0)) * RAD_TO_DEG).coerceIn(-90.0, 90.0)
        val azDeg = normalizeDeg360(atan2(e, n) * RAD_TO_DEG)
        return Pair(azDeg, altDeg)
    }

    /** Converts J2000 `(raDeg, decDeg)` to precessed horizontal [AltAz]. */
    fun calculateAltAz(raDeg: Double, decDeg: Double): AltAz {
        val [az, alt] = raDecToAltAz(raDeg, decDeg)
        return AltAz(alt = alt, az = az)
    }

    /** Converts horizontal `(azDeg, altDeg)` to J2000 `(raDeg, decDeg)`. */
    fun altAzToRaDec(azDeg: Double, altDeg: Double): Pair<Double, Double> {
        val azRad = azDeg * DEG_TO_RAD
        val altRad = altDeg * DEG_TO_RAD
        val cosAlt = cos(altRad)
        val fn = cosAlt * cos(azRad)
        val fe = cosAlt * sin(azRad)
        val fu = sin(altRad)

        val vx = fn * nx + fe * ex + fu * ux
        val vy = fn * ny + fe * ey + fu * uy
        val vz = fn * nz + fe * ez + fu * uz
        return vectorToRaDec(vx, vy, vz)
    }

    /** Fast altitude-sign check (`sin(alt) > 0`) for J2000 `(raDeg, decDeg)`. */
    fun isAboveHorizon(raDeg: Double, decDeg: Double): Boolean {
        val raRad = raDeg * DEG_TO_RAD
        val decRad = decDeg * DEG_TO_RAD
        val cosDec = cos(decRad)
        return ux * cosDec * cos(raRad) + uy * cosDec * sin(raRad) + uz * sin(decRad) > 0.0
    }

    /** Returns the observer's zenith expressed in J2000 `(raDeg, decDeg)`. */
    fun zenithRaDecJ2000(): Pair<Double, Double> = vectorToRaDec(ux, uy, uz)

    companion object {
        fun unprecessed(latDeg: Double, lstDeg: Double): SkyHorizontalFrame {
            val latRad = latDeg * DEG_TO_RAD
            val lstRad = lstDeg * DEG_TO_RAD
            val sinLat = sin(latRad)
            val cosLat = cos(latRad)
            val sinLst = sin(lstRad)
            val cosLst = cos(lstRad)
            return SkyHorizontalFrame(
                nx = -sinLat * cosLst,
                ny = -sinLat * sinLst,
                nz = cosLat,
                ex = -sinLst,
                ey = cosLst,
                ez = 0.0,
                ux = cosLat * cosLst,
                uy = cosLat * sinLst,
                uz = sinLat
            )
        }
    }
}

/**
 * Core astrometry utilities: coordinate formatting, J2000-to-horizontal precession and frame
 * conversion, Gnomonic camera-overlay projection with radial distortion, and low-precision solar
 * ephemeris. Equatorial coordinates are J2000/ICRS degrees unless noted otherwise; horizontal
 * coordinates are degrees (Azimuth clockwise from North, Altitude in `[-90°, +90°]`).
 */
object AstrometryUtils {
    /** Formats RA in degrees (wrapping outside [0, 360)) as `HHh MMm SSs`. */
    fun formatRa(raDegrees: Double): String {
        if (!raDegrees.isFinite()) return ""
        val normalizedRa = ((raDegrees % 360.0) + 360.0) % 360.0
        val totalSeconds = round(normalizedRa * 240.0).toInt() % 86400
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return String.format("%02dh %02dm %02ds", h, m, s)
    }

    /** Formats Dec in degrees as `±DD° MM' SS"`. */
    fun formatDec(decDegrees: Double): String {
        if (!decDegrees.isFinite()) return ""
        val totalArcseconds = round(abs(decDegrees) * 3600.0).toLong()
        val sign = if (decDegrees < 0 && totalArcseconds > 0L) "-" else "+"
        val d = totalArcseconds / 3600L
        val m = (totalArcseconds % 3600L) / 60L
        val s = totalArcseconds % 60L
        return String.format("%s%02d° %02d' %02d\"", sign, d, m, s)
    }

    /**
     * Projects RA/Dec to screen X/Y coordinates using Gnomonic (tangent-plane) projection,
     * optionally applying Tetra3's radial lens distortion model.
     */
    fun projectToScreen(
        ra: Double,
        dec: Double,
        centerRa: Double,
        centerDec: Double,
        roll: Double,
        fov: Double,
        screenWidth: Float,
        screenHeight: Float,
        imageWidth: Int,
        imageHeight: Int,
        centerPixelX: Float = screenWidth / 2f,
        centerPixelY: Float = screenHeight / 2f,
        distortion: Double? = null
    ): Pair<Float, Float>? {
        if (
            imageWidth <= 0 || imageHeight <= 0 ||
            screenWidth <= 0f || screenHeight <= 0f ||
            !fov.isFinite() || fov <= 0.0 || fov >= 180.0
        ) {
            return null
        }

        val raRad = Math.toRadians(ra)
        val decRad = Math.toRadians(dec)
        val ra0 = Math.toRadians(centerRa)
        val dec0 = Math.toRadians(centerDec)

        val cosc = sin(dec0) * sin(decRad) + cos(dec0) * cos(decRad) * cos(raRad - ra0)

        // If cosc <= 0, the object is behind the focal plane
        if (cosc <= 0) return null

        val xRad = (cos(decRad) * sin(raRad - ra0)) / cosc
        val yRad = (cos(dec0) * sin(decRad) - sin(dec0) * cos(decRad) * cos(raRad - ra0)) / cosc

        // Calculate scale factor (pixels per radian) based on FOV.
        val fovRad = Math.toRadians(fov)
        val tanHalfFov = tan(fovRad / 2.0)
        if (!tanHalfFov.isFinite() || tanHalfFov <= 1e-9) return null

        val imageAspect = imageWidth.toDouble() / imageHeight.toDouble()

        // Plate-solver FOV spans the shorter sensor axis (vertical in landscape, horizontal in portrait).
        val effectiveImageWidth = if (imageAspect > 1.0) {
            screenHeight * imageAspect
        } else {
            screenWidth.toDouble()
        }

        val scale = if (imageAspect > 1.0) {
            (screenHeight / 2.0) / tanHalfFov
        } else {
            (screenWidth / 2.0) / tanHalfFov
        }

        val xPx = -xRad * scale // RA increases East, East is Left
        val yPx = -yRad * scale // y is flipped in screen coordinates

        val rollRad = Math.toRadians(-roll) // Tetra3 roll is CCW, Android Canvas is CW
        val xRot = xPx * cos(rollRad) - yPx * sin(rollRad)
        val yRot = xPx * sin(rollRad) + yPx * cos(rollRad)

        var finalX = centerPixelX + xRot.toFloat()
        var finalY = centerPixelY + yRot.toFloat()

        // Invert Tetra3 radial distortion: r_undist = r_dist * (1 - k_p * r_dist^2) / (1 - k) via Newton-Raphson.
        if (distortion != null && distortion != 0.0 && abs(1.0 - distortion) > 1e-9) {
            val cx = screenWidth / 2f
            val cy = screenHeight / 2f
            val dx = finalX - cx
            val dy = finalY - cy
            val rRundist = hypot(dx, dy)
            if (rRundist > 1e-8) {
                val kp = distortion * (2.0 / effectiveImageWidth).pow(2)
                val inv1K = 1.0 / (1.0 - distortion)
                var rDist = rRundist.toDouble()
                var converged = true
                @Suppress("unused")
                for (i in 0 until 10) {
                    val rRundistEst = rDist * (1.0 - kp * rDist.pow(2)) * inv1K
                    val druDrd = (1.0 - 3.0 * kp * rDist.pow(2)) * inv1K
                    if (!druDrd.isFinite() || abs(druDrd) <= 1e-12) {
                        converged = false
                        break
                    }
                    val error = rRundist - rRundistEst
                    rDist += error / druDrd
                    if (!rDist.isFinite()) {
                        converged = false
                        break
                    }
                    if (abs(error) < 1e-4) break
                }
                if (converged) {
                    val distScale = (rDist / rRundist).toFloat()
                    if (distScale.isFinite()) {
                        finalX = cx + dx * distScale
                        finalY = cy + dy * distScale
                    }
                }
            }
        }

        return Pair(finalX, finalY)
    }

    fun angularDistance(ra1: Double, dec1: Double, ra2: Double, dec2: Double): Double {
        val d1 = Math.toRadians(dec1)
        val d2 = Math.toRadians(dec2)
        val dRa = Math.toRadians(ra2 - ra1)
        val c = sin(d1) * sin(d2) + cos(d1) * cos(d2) * cos(dRa)
        return Math.toDegrees(acos(c.coerceIn(-1.0, 1.0)))
    }

    /** Computes approximate Local Sidereal Time in degrees `[0, 360)` from East longitude and UTC ms. */
    fun calculateLST(lon: Double, utcTimeMs: Long): Double {
        val jd = (utcTimeMs / 86400000.0) + 2440587.5
        val d = jd - 2451545.0
        var lst = 280.46061837 + 360.98564736629 * d + lon
        lst %= 360.0
        if (lst < 0) lst += 360.0
        return lst
    }

    /** Builds the precessed J2000-to-horizontal orthonormal basis for an observer and UTC epoch. */
    fun horizontalFrame(latDeg: Double, lonDeg: Double, utcTimeMs: Long): SkyHorizontalFrame {
        val lstDeg = calculateLST(lonDeg, utcTimeMs)
        val date = SkyHorizontalFrame.unprecessed(latDeg, lstDeg)
        val precession = PrecessionMatrix.forEpochMs(utcTimeMs)
        if (precession === PrecessionMatrix.IDENTITY) return date

        val [nx, ny, nz] = precession.dateToJ2000(date.nx, date.ny, date.nz)
        val [ex, ey, ez] = precession.dateToJ2000(date.ex, date.ey, date.ez)
        val [ux, uy, uz] = precession.dateToJ2000(date.ux, date.uy, date.uz)
        return SkyHorizontalFrame(
            nx = nx, ny = ny, nz = nz,
            ex = ex, ey = ey, ez = ez,
            ux = ux, uy = uy, uz = uz
        )
    }

    /**
     * Converts celestial coordinates (RA, Dec in degrees) to horizontal coordinates (Azimuth, Altitude in degrees)
     * without precession (for epoch-independent or J2000-aligned calls).
     * Azimuth: North = 0°, East = 90°, South = 180°, West = 270°.
     * Altitude: -90° (Nadir) to +90° (Zenith).
     */
    fun raDecToAltAz(ra: Double, dec: Double, lat: Double, lst: Double): Pair<Double, Double> =
        SkyHorizontalFrame.unprecessed(lat, lst).raDecToAltAz(ra, dec)

    /**
     * Converts celestial coordinates (RA, Dec in degrees J2000) to precessed horizontal [AltAz]
     * for an observer at [lat], [lon] (degrees) and timestamp [timeMs] (UTC ms).
     */
    fun calculateAltAz(
        ra: Double,
        dec: Double,
        lat: Double,
        lon: Double,
        timeMs: Long
    ): AltAz = horizontalFrame(lat, lon, timeMs).calculateAltAz(ra, dec)

    /**
     * Returns the 16-point compass sector index (`0..15`, starting at North `0°` clockwise in `22.5°` steps).
     */
    fun azimuthSectorIndex16(azimuthDeg: Double): Int {
        val normalized = ((azimuthDeg % 360.0) + 360.0) % 360.0
        return (((normalized + 11.25) / 22.5).toInt()) and 0x0F
    }

    /**
     * Converts horizontal coordinates (Azimuth, Altitude in degrees) to unprecessed equatorial coordinates (RA, Dec in degrees).
     */
    fun altAzToRaDec(az: Double, alt: Double, lat: Double, lst: Double): Pair<Double, Double> =
        SkyHorizontalFrame.unprecessed(lat, lst).altAzToRaDec(az, alt)

    /**
     * Computes the Sun's geocentric J2000 equatorial coordinates (RA, Dec in degrees)
     * using the Astronomical Almanac low-precision algorithm (~0.01° accuracy) precessed
     * from mean equinox of date back to J2000 so it aligns with J2000 stars, HiPS, and DE421 Moon/planets.
     */
    fun getSunCoordinates(epochMs: Long): Pair<Double, Double> {
        val jd = 2440587.5 + epochMs / 86400000.0
        val n = jd - 2451545.0
        val l = (280.460 + 0.9856474 * n) % 360.0
        val gRad = ((357.528 + 0.9856003 * n) % 360.0) * DEG_TO_RAD
        val lambdaRad = ((l + 1.915 * sin(gRad) + 0.020 * sin(2 * gRad)) % 360.0) * DEG_TO_RAD
        val epsRad = (23.439 - 0.0000004 * n) * DEG_TO_RAD

        // Unit vector in Mean Equator & Equinox of Date
        val sinLambda = sin(lambdaRad)
        val xDate = cos(lambdaRad)
        val yDate = cos(epsRad) * sinLambda
        val zDate = sin(epsRad) * sinLambda

        val [xJ2000, yJ2000, zJ2000] = PrecessionMatrix.forEpochMs(epochMs)
            .dateToJ2000(xDate, yDate, zDate)
        return vectorToRaDec(xJ2000, yJ2000, zJ2000)
    }

    /** Mean apparent angular diameter of the Sun at 1 AU (~32.0 arcminutes). */
    const val SUN_MEAN_DIAMETER_DEG = 0.533

    /** Mean apparent angular diameter of the Moon (~31.1 arcminutes). */
    const val MOON_MEAN_DIAMETER_DEG = 0.518

    /**
     * Computes the Moon's phase angle and precomputed tangent steps toward the IAU 2015 lunar
     * North Pole and Sun in J2000 coordinates at [epochMs].
     */
    fun getMoonAppearance(
        epochMs: Long,
        moonRaDeg: Double,
        moonDecDeg: Double
    ): MoonAppearance {
        val d = (2440587.5 + epochMs / 86400000.0) - 2451545.0
        val [sunRa, sunDec] = getSunCoordinates(epochMs)
        val [mx, my, mz] = raDecToVector(moonRaDeg, moonDecDeg)
        val [sx, sy, sz] = raDecToVector(sunRa, sunDec)
        val cosPsi = (mx * sx + my * sy + mz * sz).coerceIn(-1.0, 1.0)
        val phaseAngleRad = PI - acos(cosPsi)
        val sunLonDeg = atan2(sy * COS_OBLIQUITY_J2000 + sz * SIN_OBLIQUITY_J2000, sx) * RAD_TO_DEG
        val moonLonDeg = atan2(my * COS_OBLIQUITY_J2000 + mz * SIN_OBLIQUITY_J2000, mx) * RAD_TO_DEG
        val elongationDeg = normalizeDeg360(moonLonDeg - sunLonDeg)

        // IAU 2015 J2000 lunar North Pole with primary 18.6-year nodal precession term.
        val omegaRad = normalizeDeg360(125.045 - 0.0529538083 * d) * DEG_TO_RAD
        val poleRaDeg = normalizeDeg360(269.9949 - 3.8787 * sin(omegaRad))
        val poleDecDeg = 66.5392 + 1.5419 * cos(omegaRad)

        return MoonAppearance(
            phaseAngleRad = phaseAngleRad,
            elongationDeg = elongationDeg,
            northStepRaDec = stepTowardRaDec(moonRaDeg, moonDecDeg, poleRaDeg, poleDecDeg),
            sunStepRaDec = stepTowardRaDec(moonRaDeg, moonDecDeg, sunRa, sunDec)
        )
    }

    /**
     * Steps [stepDeg] degrees along the great circle from `(fromRaDeg, fromDecDeg)` toward
     * `(towardRaDeg, towardDecDeg)`, returning `null` if the two directions are collinear.
     */
    fun stepTowardRaDec(
        fromRaDeg: Double,
        fromDecDeg: Double,
        towardRaDeg: Double,
        towardDecDeg: Double,
        stepDeg: Double = 0.05
    ): Pair<Double, Double>? {
        val [fx, fy, fz] = raDecToVector(fromRaDeg, fromDecDeg)
        val [tx, ty, tz] = raDecToVector(towardRaDeg, towardDecDeg)
        val dot = fx * tx + fy * ty + fz * tz
        val gx = tx - dot * fx
        val gy = ty - dot * fy
        val gz = tz - dot * fz
        val len = sqrt(gx * gx + gy * gy + gz * gz)
        if (len < 1e-7) return null
        val stepRad = stepDeg * DEG_TO_RAD
        val cosS = cos(stepRad)
        val sinS = sin(stepRad) / len
        return vectorToRaDec(
            fx * cosS + gx * sinS,
            fy * cosS + gy * sinS,
            fz * cosS + gz * sinS
        )
    }

    /**
     * Precesses equatorial `(raDeg, decDeg)` from Julian year [epochYear] to J2000/ICRS.
     */
    fun precessToJ2000(raDeg: Double, decDeg: Double, epochYear: Double): Pair<Double, Double> {
        if (abs(epochYear - 2000.0) <= 1e-3) return raDeg to decDeg
        val epochMs = J2000_EPOCH_MS + ((epochYear - 2000.0) * 365.25 * 86_400_000.0).toLong()
        val [vx, vy, vz] = raDecToVector(raDeg, decDeg)
        val [x, y, z] = PrecessionMatrix.forEpochMs(epochMs).dateToJ2000(vx, vy, vz)
        return vectorToRaDec(x, y, z)
    }

    /**
     * Returns the J2000/ICRS `(raDeg, decDeg)` of the true North or South Celestial Pole of date
     * at [epochMs] (`v_J2000 = P^T * (0, 0, ±1)`).
     */
    fun celestialPoleRaDecJ2000(epochMs: Long, isNorth: Boolean): Pair<Double, Double> {
        val [x, y, z] = PrecessionMatrix.forEpochMs(epochMs)
            .dateToJ2000(0.0, 0.0, if (isNorth) 1.0 else -1.0)
        return vectorToRaDec(x, y, z)
    }

    /**
     * Computes Alt/Az Push-To guidance offsets `(offsetAzDeg, offsetAltDeg, offsetAngleDeg)`
     * from J2000 `(curRaDeg, curDecDeg)` to J2000 `(targetRaDeg, targetDecDeg)`, matching
     * `olive-engine`'s `GuidanceDisplay` sign convention.
     */
    fun calculateAltAzGuidanceOffsets(
        curRaDeg: Double,
        curDecDeg: Double,
        targetRaDeg: Double,
        targetDecDeg: Double,
        latDeg: Double,
        lonDeg: Double,
        epochMs: Long
    ): Triple<Double, Double, Double> {
        val frame = horizontalFrame(latDeg, lonDeg, epochMs)
        val [curAz, curAlt] = frame.raDecToAltAz(curRaDeg, curDecDeg)
        val [tAz, tAlt] = frame.raDecToAltAz(targetRaDeg, targetDecDeg)
        val dAlt = tAlt - curAlt
        val dAz = normalizeDeg360(tAz - curAz).let { if (it > 180.0) it - 360.0 else it }
        return Triple(dAz, dAlt, atan2(-dAz * cos(curAlt * DEG_TO_RAD), dAlt) * RAD_TO_DEG)
    }

    /**
     * Creates a CatalogObject representing the Sun at the given epoch timestamp.
     */
    fun getSun(epochMs: Long): CatalogObject {
        val [ra, dec] = getSunCoordinates(epochMs)
        return CatalogObject(
            id = -10,
            catalogLabel = "Solar System",
            catalogEntry = "Sun",
            ra = ra,
            dec = dec,
            constellation = null,
            objectType = "Sun",
            broadCategory = "Sun",
            magnitude = -26.74,
            surfaceBrightness = null,
            angularSize = "32'",
            commonName = "Sun",
            description = "The Sun",
            copyright = null
        )
    }
}
