// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.VertexMode
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.imageResource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private val SunDayCore = Color(0xFFFFFDF0)
private val SunDayMid = Color(0xFFFDE047)
private val SunDayLimb = Color(0xFFF59E0B)
private val SunDayHalo = Color(0xFFFBBF24)

private const val BELOW_HORIZON_DISC_ALPHA = 0.40f
private const val MOON_EARTHSHINE_DAY = 0.11f
private const val MOON_EARTHSHINE_NIGHT = 0.06f

// Strict pure-red Rec.709 luminance filter (G = 0, B = 0) to preserve OLED Night Vision.
private val MoonNightVisionFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.2126f, 0.7152f, 0.0722f, 0f, 0f,
            0f, 0f, 0f, 0f, 0f,
            0f, 0f, 0f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

// Pure-red Night Vision filter with extra blue-channel lift so Uranus & Neptune stay legible.
private val PlanetNightVisionFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.25f, 0.62f, 0.28f, 0f, 0f,
            0f, 0f, 0f, 0f, 0f,
            0f, 0f, 0f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

private const val PLANET_AMBIENT_FLOOR = 0.035f

// Calibrated to planet_saturn_ring.png: C-ring inner 1.24, B-ring 1.53..1.95, Cassini 1.95..2.03, A-ring 2.03..2.27, F-ring 2.32.
private const val SATURN_RING_INNER = 1.185f
private const val SATURN_RING_OUTER = 2.340f

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun buildGridIndices(rows: Int, cols: Int): List<Int> {
    val stride = cols + 1
    val idx = ArrayList<Int>(rows * cols * 6)
    for (r in 0 until rows) {
        val r0 = r * stride
        val r1 = (r + 1) * stride
        for (c in 0 until cols) {
            val i00 = r0 + c
            val i10 = i00 + 1
            val i01 = r1 + c
            val i11 = i01 + 1
            idx.add(i00); idx.add(i01); idx.add(i11)
            idx.add(i00); idx.add(i11); idx.add(i10)
        }
    }
    return idx
}

/**
 * Precomputed 3D unit-hemisphere polar mesh (`RINGS × SLICES`) for rendering the Moon texture with
 * physical Lommel-Seeliger + Lambertian spherical phase shading and cached vertex lighting.
 */
class MoonMeshState(moonBitmap: ImageBitmap) {
    private val vertCount = 1 + RINGS * SLICES
    private val positions: List<Offset>
    private val texCoords: List<Offset>
    private val indices: List<Int>
    private val normZ = FloatArray(vertCount)
    private val colors = ArrayList<Color>(vertCount)

    private var cachedVertices: Vertices? = null
    private var lastPhaseBucket = Int.MIN_VALUE
    private var lastSunLocalBucket = Int.MIN_VALUE
    private var lastNightVision = false
    private var lastAboveHorizon = true

    internal val clipPath = Path()
    internal val paint = Paint().apply {
        isAntiAlias = false
        filterQuality = FilterQuality.Medium
        blendMode = BlendMode.SrcOver
        shader = ImageShader(moonBitmap, TileMode.Clamp, TileMode.Clamp)
    }

    init {
        val bmpW = moonBitmap.width.toFloat()
        val bmpH = moonBitmap.height.toFloat()
        val pos = ArrayList<Offset>(vertCount)
        val tex = ArrayList<Offset>(vertCount)

        // Center vertex (sub-Earth point: normal = (0, 0, +1))
        pos.add(Offset.Zero)
        tex.add(Offset(bmpW * 0.5f, bmpH * 0.5f))
        normZ[0] = 1f
        colors.add(Color.White)

        // Polar rings spaced evenly in colatitude (0..pi/2) for dense sampling near the grazing limb
        for (ring in 1..RINGS) {
            val theta = (ring.toDouble() / RINGS.toDouble()) * (PI * 0.5)
            val sinT = sin(theta).toFloat()
            val cosT = cos(theta).coerceAtLeast(0.0).toFloat()
            for (slice in 0 until SLICES) {
                val phi = (slice.toDouble() / SLICES.toDouble()) * (2.0 * PI)
                val px = (sinT * cos(phi)).toFloat()
                val py = (sinT * sin(phi)).toFloat()
                val vIdx = 1 + (ring - 1) * SLICES + slice
                pos.add(Offset(px, py))
                tex.add(Offset((px * 0.5f + 0.5f) * bmpW, (py * 0.5f + 0.5f) * bmpH))
                normZ[vIdx] = cosT
                colors.add(Color.White)
            }
        }

        val idx = ArrayList<Int>(SLICES * 3 + (RINGS - 1) * SLICES * 6)
        for (slice in 0 until SLICES) {
            val next = (slice + 1) % SLICES
            idx.add(0)
            idx.add(1 + slice)
            idx.add(1 + next)
        }
        for (ring in 1 until RINGS) {
            val innerBase = 1 + (ring - 1) * SLICES
            val outerBase = 1 + ring * SLICES
            for (slice in 0 until SLICES) {
                val next = (slice + 1) % SLICES
                val i0 = innerBase + slice
                val i1 = innerBase + next
                val o0 = outerBase + slice
                val o1 = outerBase + next
                idx.add(i0)
                idx.add(o0)
                idx.add(o1)
                idx.add(i0)
                idx.add(o1)
                idx.add(i1)
            }
        }

        positions = pos
        texCoords = tex
        indices = idx
    }

    fun getOrUpdateVertices(
        phaseAngleRad: Double,
        sunLocalAngleRad: Double,
        isNightVision: Boolean,
        isAboveHorizon: Boolean
    ): Vertices {
        // Quantize to 0.5-degree buckets so pan/zoom frames reuse the cached Vertices with zero CPU work.
        val phaseBucket = ((phaseAngleRad * 180.0 / PI) * 2.0).roundToInt()
        val sunBucket =
            (((sunLocalAngleRad * 180.0 / PI) % 360.0 + 360.0) % 360.0 * 2.0).roundToInt()
        val existing = cachedVertices
        if (existing != null &&
            phaseBucket == lastPhaseBucket &&
            sunBucket == lastSunLocalBucket &&
            isNightVision == lastNightVision &&
            isAboveHorizon == lastAboveHorizon
        ) {
            return existing
        }

        lastPhaseBucket = phaseBucket
        lastSunLocalBucket = sunBucket
        lastNightVision = isNightVision
        lastAboveHorizon = isAboveHorizon

        val sinI = sin(phaseAngleRad)
        val cosI = cos(phaseAngleRad)
        val sx = (sinI * cos(sunLocalAngleRad)).toFloat()
        val sy = (sinI * sin(sunLocalAngleRad)).toFloat()
        val sz = cosI.toFloat()

        val earthshine = if (isNightVision) MOON_EARTHSHINE_NIGHT else MOON_EARTHSHINE_DAY
        val alpha = if (isAboveHorizon) 1f else BELOW_HORIZON_DISC_ALPHA

        for (i in 0 until vertCount) {
            val p = positions[i]
            val mu0 = p.x * sx + p.y * sy + normZ[i] * sz
            val mu = normZ[i]
            val lit = if (mu0 <= -0.03f) {
                earthshine
            } else {
                // Lommel-Seeliger + Lambertian regolith reflectance: flat-bright at Full Moon (mu0 == mu)
                // with natural 3D spherical roll-off into the terminator and polar horns.
                val m0Pos = mu0.coerceAtLeast(0f)
                val ls = (2f * m0Pos) / (m0Pos + mu + 1e-4f)
                val raw = (0.70f * ls + 0.30f * sqrt(m0Pos)).coerceAtMost(1f)
                val termFade = smoothstep(-0.03f, 0.08f, mu0)
                (earthshine + (1f - earthshine) * raw * termFade).coerceIn(0f, 1f)
            }
            colors[i] = Color(lit, lit, lit, alpha)
        }

        return Vertices(
            vertexMode = VertexMode.Triangles,
            positions = positions,
            textureCoordinates = texCoords,
            colors = colors,
            indices = indices
        ).also { cachedVertices = it }
    }

    companion object {
        private const val RINGS = 24
        private const val SLICES = 64
    }
}

/**
 * Draws the Sun at its projected angular radius [radiusPx] with subtle solar limb darkening
 * and a soft translucent outer glow halo, respecting Day Vision, pure-red Night Vision, and
 * below-horizon dimming.
 */
fun DrawScope.drawSunDisc(
    center: Offset,
    radiusPx: Float,
    isNightVision: Boolean,
    isAboveHorizon: Boolean
) {
    if (!radiusPx.isFinite() || radiusPx <= 0f) return
    val alpha = if (isAboveHorizon) 1f else BELOW_HORIZON_DISC_ALPHA
    val haloRadius = radiusPx * 1.45f
    val haloColor = if (isNightVision) PureRed else SunDayHalo

    drawCircle(
        brush = Brush.radialGradient(
            0.60f to haloColor.copy(alpha = 0.32f * alpha),
            0.82f to haloColor.copy(alpha = 0.14f * alpha),
            1.00f to Color.Transparent,
            center = center,
            radius = haloRadius
        ),
        radius = haloRadius,
        center = center
    )

    val discBrush = if (isNightVision) {
        Brush.radialGradient(
            0.00f to PureRed.copy(alpha = alpha),
            0.78f to PureRed.copy(alpha = 0.92f * alpha),
            1.00f to DarkRed.copy(alpha = alpha),
            center = center,
            radius = radiusPx
        )
    } else {
        Brush.radialGradient(
            0.00f to SunDayCore.copy(alpha = alpha),
            0.74f to SunDayMid.copy(alpha = alpha),
            1.00f to SunDayLimb.copy(alpha = alpha),
            center = center,
            radius = radiusPx
        )
    }
    drawCircle(
        brush = discBrush,
        radius = radiusPx,
        center = center
    )
}

/**
 * Draws the Moon at its projected angular radius [radiusPx] using a 3D spherical Lommel-Seeliger
 * phase-lit NASA LRO mesh rotated to [lunarNorthAngleDeg] with sunlight from [brightLimbAngleDeg].
 */
fun DrawScope.drawMoonDisc(
    moonMesh: MoonMeshState,
    center: Offset,
    radiusPx: Float,
    phaseAngleRad: Double,
    lunarNorthAngleDeg: Float,
    brightLimbAngleDeg: Float,
    isNightVision: Boolean,
    isAboveHorizon: Boolean,
    skyBackground: Color
) {
    if (!radiusPx.isFinite() || radiusPx <= 0f) return
    val imageRotDeg = lunarNorthAngleDeg + 90f
    val sunLocalAngleRad = (brightLimbAngleDeg - imageRotDeg).toDouble() * PI / 180.0

    val vertices = moonMesh.getOrUpdateVertices(
        phaseAngleRad = phaseAngleRad,
        sunLocalAngleRad = sunLocalAngleRad,
        isNightVision = isNightVision,
        isAboveHorizon = isAboveHorizon
    )
    moonMesh.paint.colorFilter = if (isNightVision) MoonNightVisionFilter else null

    val clipPath = moonMesh.clipPath
    clipPath.reset()
    clipPath.addOval(
        Rect(
            center.x - radiusPx,
            center.y - radiusPx,
            center.x + radiusPx,
            center.y + radiusPx
        )
    )

    // Overscale unit mesh by 0.2% so clipPath trims the outer polygon chord cleanly to the circular bounds.
    val meshScale = radiusPx * 1.002f
    clipPath(clipPath) {
        if (isAboveHorizon) {
            drawCircle(color = skyBackground, radius = radiusPx, center = center)
        }
        withTransform({
            translate(left = center.x, top = center.y)
            rotate(degrees = imageRotDeg, pivot = Offset.Zero)
            scale(scaleX = meshScale, scaleY = meshScale, pivot = Offset.Zero)
        }) {
            drawIntoCanvas { canvas ->
                canvas.drawVertices(vertices, BlendMode.Modulate, moonMesh.paint)
            }
        }
    }
}

/**
 * 3D oblate spheroid mesh (`32 × 64` equirectangular grid) with exact oblate horizon triangle
 * clipping and softened Minnaert-like phase shading.
 */
private class PlanetSphereMesh(planetBitmap: ImageBitmap) {
    private val bmpW = planetBitmap.width.toFloat()
    private val bmpH = planetBitmap.height.toFloat()
    private val gridCount = (LAT_STEPS + 1) * (LON_STEPS + 1)
    private val gx = FloatArray(gridCount)
    private val gy = FloatArray(gridCount)
    private val gu = FloatArray(gridCount)
    private val gv = FloatArray(gridCount)
    private val gs = FloatArray(gridCount)
    private val glit = FloatArray(gridCount)

    private var cachedVertices: Vertices? = null
    private var lastKey: Long = Long.MIN_VALUE

    val clipPath = Path()
    val paint = Paint().apply {
        isAntiAlias = false
        filterQuality = FilterQuality.Medium
        blendMode = BlendMode.SrcOver
        shader = ImageShader(planetBitmap, TileMode.Clamp, TileMode.Clamp)
    }

    fun getOrUpdateVertices(appearance: PlanetAppearance): Vertices {
        val key = quantizeKey(appearance)
        val existing = cachedVertices
        if (existing != null && key == lastKey) return existing
        lastKey = key

        val body = appearance.body
        val b = (1.0 - body.flattening).toFloat()
        val invB = 1f / b
        val phiE = appearance.subEarthLatDeg * (PI / 180.0)
        val cosPhiE = cos(phiE).toFloat()
        val sinPhiE = sin(phiE).toFloat()
        val renderLonRad = appearance.renderSubEarthLonEastDeg * (PI / 180.0)

        val phiS = appearance.subSolarLatDeg * (PI / 180.0)
        val dLonS = appearance.subSolarLonDeltaDeg * (PI / 180.0)
        val sbx = (cos(phiS) * sin(dLonS)).toFloat()
        val sby = sin(phiS).toFloat()
        val sbz = (cos(phiS) * cos(dLonS)).toFloat()

        val cols = LON_STEPS + 1
        for (row in 0..LAT_STEPS) {
            val beta = (PI * 0.5) - (row.toDouble() / LAT_STEPS) * PI
            val sinB = sin(beta).toFloat()
            val cosB = cos(beta).toFloat()
            val phiLat = atan2((b * sinB).toDouble(), cosB.toDouble())
            val vPx = ((0.5 - phiLat / PI) * bmpH).toFloat()
            val yb = b * sinB
            val nyRaw = sinB * invB
            val rowOffset = row * cols

            for (col in 0..LON_STEPS) {
                val uFrac = col.toDouble() / LON_STEPS
                val lonEastRad = (uFrac - body.texturePrimeU.toDouble()) * (2.0 * PI)
                val dLon = lonEastRad - renderLonRad
                val xb = (cosB * sin(dLon)).toFloat()
                val zb = (cosB * cos(dLon)).toFloat()

                val idx = rowOffset + col
                gx[idx] = xb
                gy[idx] = -(yb * cosPhiE - zb * sinPhiE)
                gu[idx] = (uFrac * bmpW).toFloat()
                gv[idx] = vPx
                gs[idx] = zb * cosPhiE + nyRaw * sinPhiE

                val nLen = sqrt(xb * xb + nyRaw * nyRaw + zb * zb).coerceAtLeast(1e-6f)
                val nx = xb / nLen
                val ny = nyRaw / nLen
                val nz = zb / nLen
                val mu0 = nx * sbx + ny * sby + nz * sbz
                val mu = (ny * sinPhiE + nz * cosPhiE).coerceAtLeast(0f)

                glit[idx] = if (mu0 <= -0.02f) {
                    PLANET_AMBIENT_FLOOR
                } else {
                    val m0 = mu0.coerceAtLeast(0f)
                    val termFade = smoothstep(-0.02f, 0.08f, mu0)
                    val diff = (m0.pow(0.72f) * (0.85f + 0.15f * mu.pow(0.35f))).coerceAtMost(1f)
                    (PLANET_AMBIENT_FLOOR + (1f - PLANET_AMBIENT_FLOOR) * diff * termFade)
                        .coerceIn(0f, 1f)
                }
            }
        }

        val pos = ArrayList<Offset>(LAT_STEPS * LON_STEPS * 3)
        val tex = ArrayList<Offset>(LAT_STEPS * LON_STEPS * 3)
        val col = ArrayList<Color>(LAT_STEPS * LON_STEPS * 3)

        fun addVert(idx: Int) {
            pos.add(Offset(gx[idx], gy[idx]))
            tex.add(Offset(gu[idx], gv[idx]))
            val l = glit[idx]
            col.add(Color(l, l, l, 1f))
        }

        fun addEdgeClip(a: Int, bIdx: Int) {
            val sa = gs[a]
            val t = (sa / (sa - gs[bIdx])).coerceIn(0f, 1f)
            pos.add(Offset(gx[a] + (gx[bIdx] - gx[a]) * t, gy[a] + (gy[bIdx] - gy[a]) * t))
            tex.add(Offset(gu[a] + (gu[bIdx] - gu[a]) * t, gv[a] + (gv[bIdx] - gv[a]) * t))
            val l = (glit[a] + (glit[bIdx] - glit[a]) * t).coerceIn(0f, 1f)
            col.add(Color(l, l, l, 1f))
        }

        fun emitClip1(a: Int, bIdx: Int, c: Int) {
            addVert(a); addEdgeClip(a, bIdx); addEdgeClip(a, c)
        }

        fun emitClip2(a: Int, bIdx: Int, c: Int) {
            addVert(a); addVert(bIdx); addEdgeClip(bIdx, c)
            addVert(a); addEdgeClip(bIdx, c); addEdgeClip(a, c)
        }

        fun emitTri(i0: Int, i1: Int, i2: Int) {
            val in0 = gs[i0] >= 0f
            val in1 = gs[i1] >= 0f
            val in2 = gs[i2] >= 0f
            when ((if (in0) 1 else 0) + (if (in1) 1 else 0) + (if (in2) 1 else 0)) {
                0 -> return
                3 -> {
                    addVert(i0); addVert(i1); addVert(i2)
                }

                1 -> when {
                    in0 -> emitClip1(i0, i1, i2)
                    in1 -> emitClip1(i1, i2, i0)
                    else -> emitClip1(i2, i0, i1)
                }

                2 -> when {
                    !in0 -> emitClip2(i1, i2, i0)
                    !in1 -> emitClip2(i2, i0, i1)
                    else -> emitClip2(i0, i1, i2)
                }
            }
        }

        for (row in 0 until LAT_STEPS) {
            val r0 = row * cols
            val r1 = (row + 1) * cols
            for (c in 0 until LON_STEPS) {
                val i00 = r0 + c
                val i10 = i00 + 1
                val i01 = r1 + c
                val i11 = i01 + 1
                emitTri(i00, i01, i11)
                emitTri(i00, i11, i10)
            }
        }

        return Vertices(
            vertexMode = VertexMode.Triangles,
            positions = pos,
            textureCoordinates = tex,
            colors = col,
            indices = List(pos.size) { it }
        ).also { cachedVertices = it }
    }

    private fun quantizeKey(a: PlanetAppearance): Long {
        val b0 = a.body.ordinal.toLong()
        val b1 = ((a.subEarthLatDeg * 2.0).roundToInt() + 360).toLong() and 0x3FFL
        val b2 = ((a.renderSubEarthLonEastDeg * 2.0).roundToInt() + 720).toLong() and 0x7FFL
        val b3 = ((a.subSolarLatDeg * 2.0).roundToInt() + 360).toLong() and 0x3FFL
        val b4 = ((a.subSolarLonDeltaDeg * 2.0).roundToInt() + 720).toLong() and 0x7FFL
        return (b0 shl 44) or (b1 shl 33) or (b2 shl 22) or (b3 shl 11) or b4
    }

    companion object {
        private const val LAT_STEPS = 32
        private const val LON_STEPS = 64
    }
}

/**
 * Equatorial annulus mesh for Saturn's rings (`8 × 72` back half with oblate umbra + `1 × 72`
 * front half) plus a smooth `8 × 72` projected ring-shadow mesh cast along solar rays onto Saturn.
 */
private class SaturnRingMesh(ringBitmap: ImageBitmap) {
    private val bmpW = ringBitmap.width.toFloat()
    private val bmpMidY = ringBitmap.height * 0.5f

    private var cachedMeshes: Triple<Vertices, Vertices, Vertices?>? = null
    private var lastKey: Long = Long.MIN_VALUE

    val paint = Paint().apply {
        // Keep isAntiAlias = false on drawVertices so Skia does not draw hairline AA cracks between
        // internal mesh triangles; the ring PNG's feathered alpha provides smooth edge antialiasing.
        isAntiAlias = false
        filterQuality = FilterQuality.High
        blendMode = BlendMode.SrcOver
        shader = ImageShader(ringBitmap, TileMode.Clamp, TileMode.Clamp)
    }

    fun getOrUpdateMeshes(appearance: PlanetAppearance): Triple<Vertices, Vertices, Vertices?> {
        val b1 = ((appearance.subEarthLatDeg * 4.0).roundToInt() + 720).toLong() and 0x7FFL
        val b2 = ((appearance.subSolarLatDeg * 4.0).roundToInt() + 720).toLong() and 0x7FFL
        val b3 = ((appearance.subSolarLonDeltaDeg * 2.0).roundToInt() + 720).toLong() and 0x7FFL
        val key = (b1 shl 22) or (b2 shl 11) or b3
        val existing = cachedMeshes
        if (existing != null && key == lastKey) return existing
        lastKey = key

        val b = (1.0 - PlanetBody.SATURN.flattening).toFloat()
        val phiE = appearance.subEarthLatDeg * (PI / 180.0)
        val cosPhiE = cos(phiE).toFloat()
        // Small floor prevents degenerate zero-area triangles on exact ring-plane crossings.
        val rawSinE = sin(phiE).toFloat()
        val sinPhiE = if (abs(rawSinE) < 0.004f) {
            if (rawSinE < 0f) -0.004f else 0.004f
        } else {
            rawSinE
        }

        val phiS = appearance.subSolarLatDeg * (PI / 180.0)
        val dLonS = appearance.subSolarLonDeltaDeg * (PI / 180.0)
        val sbx = (cos(phiS) * sin(dLonS)).toFloat()
        val sby = sin(phiS).toFloat()
        val sbz = (cos(phiS) * cos(dLonS)).toFloat()
        val sScaledY = sby / b
        val sNormSq = (sbx * sbx + sScaledY * sScaledY + sbz * sbz).coerceAtLeast(1e-6f)

        // Dim rings when viewing the unlit underside (Earth and Sun on opposite sides of ring plane).
        val sameSide = appearance.subEarthLatDeg * appearance.subSolarLatDeg > 0.0
        val solarElev = abs(appearance.subSolarLatDeg).toFloat()
        val baseLit = if (sameSide) {
            (0.32f + 0.68f * (solarElev / 4f).coerceIn(0f, 1f))
        } else {
            0.24f
        }

        fun buildHalf(
            thetaStart: Double,
            thetaEnd: Double,
            radialBands: Int,
            castUmbra: Boolean,
            indices: List<Int>
        ): Vertices {
            val count = (radialBands + 1) * (HALF_SLICES + 1)
            val pos = ArrayList<Offset>(count)
            val tex = ArrayList<Offset>(count)
            val colors = ArrayList<Color>(count)

            for (rIdx in 0..radialBands) {
                val uFrac = rIdx.toFloat() / radialBands
                val r = SATURN_RING_INNER + (SATURN_RING_OUTER - SATURN_RING_INNER) * uFrac
                val uPx = uFrac * bmpW
                for (sIdx in 0..HALF_SLICES) {
                    val theta =
                        thetaStart + (thetaEnd - thetaStart) * (sIdx.toDouble() / HALF_SLICES)
                    val xb = (r * sin(theta)).toFloat()
                    val zb = (r * cos(theta)).toFloat()
                    pos.add(Offset(xb, zb * sinPhiE))
                    tex.add(Offset(uPx, bmpMidY))

                    var lit = baseLit
                    if (castUmbra) {
                        // Exact oblate spheroid umbra cast by Saturn onto the ring plane (Y = 0).
                        val pDotS = xb * sbx + zb * sbz
                        if (pDotS < 0f) {
                            val dPerp = sqrt(
                                ((xb * xb + zb * zb) - (pDotS * pDotS) / sNormSq).coerceAtLeast(0f)
                            )
                            val penumbra = smoothstep(0.97f, 1.03f, dPerp)
                            lit =
                                (PLANET_AMBIENT_FLOOR + (baseLit - PLANET_AMBIENT_FLOOR) * penumbra)
                                    .coerceIn(0f, 1f)
                        }
                    }
                    colors.add(Color(lit, lit, lit, 1f))
                }
            }

            return Vertices(
                vertexMode = VertexMode.Triangles,
                positions = pos,
                textureCoordinates = tex,
                colors = colors,
                indices = indices
            )
        }

        // Project the ring annulus along -S onto Saturn's oblate ellipsoid for a smooth globe shadow.
        fun buildGlobeShadow(): Vertices? {
            val sHoriz = hypot(sbx.toDouble(), sbz.toDouble())
            if (sHoriz < 1e-4 || abs(sScaledY) < 1e-4f) return null
            val rOuter = min(SATURN_RING_OUTER, (sqrt(sNormSq) / abs(sScaledY)) * 0.996f)
            if (rOuter <= SATURN_RING_INNER + 0.02f) return null

            val sunAz = atan2(sbx.toDouble(), sbz.toDouble())
            val invBSq = 1f / (b * b)
            val count = (RADIAL_BANDS + 1) * (HALF_SLICES + 1)
            val pos = ArrayList<Offset>(count)
            val tex = ArrayList<Offset>(count)
            val colors = ArrayList<Color>(count)

            for (rIdx in 0..RADIAL_BANDS) {
                val r =
                    SATURN_RING_INNER + (rOuter - SATURN_RING_INNER) * (rIdx.toFloat() / RADIAL_BANDS)
                val uFrac = ((r - SATURN_RING_INNER) / (SATURN_RING_OUTER - SATURN_RING_INNER))
                    .coerceIn(0f, 1f)
                val uPx = uFrac * bmpW
                val cosLim = (sqrt(sNormSq.toDouble() * (r * r - 1.0)) / (r * sHoriz))
                    .coerceIn(0.0, 0.99999)
                val maxDelta = acos(cosLim)

                for (sIdx in 0..HALF_SLICES) {
                    val alpha = sunAz + ((sIdx.toDouble() / HALF_SLICES) * 2.0 - 1.0) * maxDelta
                    val px = (r * sin(alpha)).toFloat()
                    val pz = (r * cos(alpha)).toFloat()
                    val bTerm = px * sbx + pz * sbz
                    val disc = (bTerm * bTerm - sNormSq * (r * r - 1f)).coerceAtLeast(0f)
                    val t = (bTerm - sqrt(disc)) / sNormSq
                    val qx = px - t * sbx
                    val qy = -t * sby
                    val qz = pz - t * sbz

                    pos.add(Offset(qx, -(qy * cosPhiE - qz * sinPhiE)))
                    tex.add(Offset(uPx, bmpMidY))

                    // Fade smoothly near the visible limb so back-side shadow rays never wrap over.
                    val sEarth = qz * cosPhiE + (qy * invBSq) * sinPhiE
                    colors.add(Color(0f, 0f, 0f, 0.62f * smoothstep(-0.02f, 0.08f, sEarth)))
                }
            }

            return Vertices(
                vertexMode = VertexMode.Triangles,
                positions = pos,
                textureCoordinates = tex,
                colors = colors,
                indices = MULTI_BAND_INDICES
            )
        }

        val back = buildHalf(PI * 0.5, PI * 1.5, RADIAL_BANDS, castUmbra = true, MULTI_BAND_INDICES)
        val front = buildHalf(-PI * 0.5, PI * 0.5, 1, castUmbra = false, SINGLE_BAND_INDICES)
        val shadow = buildGlobeShadow()
        return Triple(back, front, shadow).also { cachedMeshes = it }
    }

    companion object {
        private const val RADIAL_BANDS = 8
        private const val HALF_SLICES = 72
        private val MULTI_BAND_INDICES = buildGridIndices(RADIAL_BANDS, HALF_SLICES)
        private val SINGLE_BAND_INDICES = buildGridIndices(1, HALF_SLICES)
    }
}

/**
 * Returns the screen angle (degrees clockwise from Zenith/Up) of the tangent direction from
 * `(raDeg, decDeg)` toward [stepRaDec] in [frame], computed directly in the 3D `(N, E, U)` basis
 * so near-zenith observations never suffer azimuth wraparound flips.
 */
fun stepDirectionScreenAngleDeg(
    frame: SkyHorizontalFrame,
    raDeg: Double,
    decDeg: Double,
    stepRaDec: Pair<Double, Double>?
): Float {
    if (stepRaDec == null) return 0f
    val ra0 = raDeg * (PI / 180.0)
    val dec0 = decDeg * (PI / 180.0)
    val c0 = cos(dec0)
    val v0x = c0 * cos(ra0)
    val v0y = c0 * sin(ra0)
    val v0z = sin(dec0)

    val ra1 = stepRaDec.first * (PI / 180.0)
    val dec1 = stepRaDec.second * (PI / 180.0)
    val c1 = cos(dec1)
    val v1x = c1 * cos(ra1)
    val v1y = c1 * sin(ra1)
    val v1z = sin(dec1)

    val n0 = frame.nx * v0x + frame.ny * v0y + frame.nz * v0z
    val e0 = frame.ex * v0x + frame.ey * v0y + frame.ez * v0z
    val u0 = frame.ux * v0x + frame.uy * v0y + frame.uz * v0z
    val n1 = frame.nx * v1x + frame.ny * v1y + frame.nz * v1z
    val e1 = frame.ex * v1x + frame.ey * v1y + frame.ez * v1z
    val u1 = frame.ux * v1x + frame.uy * v1y + frame.uz * v1z

    val right = n0 * e1 - e0 * n1
    val up = (n0 * n0 + e0 * e0) * u1 - u0 * (n0 * n1 + e0 * e1)
    if (hypot(right, up) < 1e-12) return 0f
    return (atan2(right, up) * (180.0 / PI)).toFloat()
}

/**
 * Shared `184.dp` rounded dark preview card with Horizon-Up (or North-Up) sky frame,
 * `"Zenith ↑"` / `"North ↑"` orientation pill, and 2-axis Celestial `N`/`E` reticle.
 */
@Composable
private fun SolarSystemPreviewBox(
    raDeg: Double,
    decDeg: Double,
    viewModel: MainViewModel,
    timeMs: Long,
    modifier: Modifier = Modifier,
    content: DrawScope.(previewFrame: SkyHorizontalFrame, isNightVision: Boolean, skyBackground: Color) -> Unit
) {
    val rawLat = viewModel.currentLat
    val rawLon = viewModel.currentLon
    val useTopocentric = viewModel.hasValidLocation && rawLat != null && rawLon != null
    val timeMinuteBucket = timeMs / 60_000L
    val previewFrame = remember(useTopocentric, rawLat, rawLon, timeMinuteBucket) {
        if (useTopocentric) {
            AstrometryUtils.horizontalFrame(rawLat, rawLon, timeMs)
        } else {
            SkyHorizontalFrame.unprecessed(90.0, 0.0)
        }
    }
    val celestialNorthAngleDeg = remember(previewFrame, raDeg, decDeg, timeMinuteBucket) {
        val [ncpRa, ncpDec] = AstrometryUtils.celestialPoleRaDecJ2000(timeMs, isNorth = true)
        val ncpStep = AstrometryUtils.stepTowardRaDec(raDeg, decDeg, ncpRa, ncpDec)
        stepDirectionScreenAngleDeg(previewFrame, raDeg, decDeg, ncpStep)
    }

    val extColors = LocalOliveExtendedColors.current
    val isNightVision = viewModel.currentTheme != "blue"
    val reticleColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
    val textMeasurer = rememberTextMeasurer()
    val reticleTextStyle = remember(reticleColor) {
        TextStyle(
            color = reticleColor,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
    val northLabel = stringResource(Res.string.label_north_compact)
    val eastLabel = stringResource(Res.string.label_east_compact)
    val northMeasured = remember(textMeasurer, reticleTextStyle, northLabel) {
        textMeasurer.measure(northLabel, reticleTextStyle)
    }
    val eastMeasured = remember(textMeasurer, reticleTextStyle, eastLabel) {
        textMeasurer.measure(eastLabel, reticleTextStyle)
    }
    val shape = RoundedCornerShape(12.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(184.dp)
            .clip(shape)
            .background(extColors.skyBackground)
            .border(1.dp, extColors.subtleBorder, shape)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            content(previewFrame, isNightVision, extColors.skyBackground)

            // Compact 2-axis Celestial N / E orientation reticle in BottomEnd.
            val armPx = 12.dp.toPx()
            val labelPadPx = 6.dp.toPx()
            val reticleCenter = Offset(size.width - 26.dp.toPx(), size.height - 26.dp.toPx())
            val strokePx = 1.25.dp.toPx()

            fun drawAxis(angleDeg: Float, measured: androidx.compose.ui.text.TextLayoutResult) {
                val rad = angleDeg * (PI / 180.0)
                val dx = sin(rad).toFloat()
                val dy = -cos(rad).toFloat()
                drawLine(
                    color = reticleColor,
                    start = reticleCenter,
                    end = Offset(reticleCenter.x + dx * armPx, reticleCenter.y + dy * armPx),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round
                )
                drawText(
                    measured,
                    topLeft = Offset(
                        reticleCenter.x + dx * (armPx + labelPadPx) - measured.size.width * 0.5f,
                        reticleCenter.y + dy * (armPx + labelPadPx) - measured.size.height * 0.5f
                    )
                )
            }

            drawAxis(celestialNorthAngleDeg, northMeasured)
            drawAxis(celestialNorthAngleDeg - 90f, eastMeasured)
        }

        Text(
            text = stringResource(
                if (useTopocentric) Res.string.planet_orientation_zenith_up
                else Res.string.planet_orientation_north_up
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp)
                .background(extColors.mapOverlaySurface, RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

/**
 * Compact 3D lunar preview card for `ObjectInfoPopup`, matching `SkyMapView`'s `drawMoonDisc`
 * (NASA LRO spherical Lommel-Seeliger phase shading, earthshine, and pure-red Night Vision).
 */
@Composable
fun MoonPreviewCard(
    appearance: MoonAppearance,
    raDeg: Double,
    decDeg: Double,
    viewModel: MainViewModel,
    timeMs: Long,
    modifier: Modifier = Modifier
) {
    val moonBitmap = imageResource(Res.drawable.moon_full)
    val moonMesh = remember(moonBitmap) { MoonMeshState(moonBitmap) }

    SolarSystemPreviewBox(
        raDeg = raDeg,
        decDeg = decDeg,
        viewModel = viewModel,
        timeMs = timeMs,
        modifier = modifier
    ) { previewFrame, isNightVision, skyBackground ->
        val radiusPx = size.height * 0.34f
        val lunarNorthAngleDeg =
            stepDirectionScreenAngleDeg(
                previewFrame,
                raDeg,
                decDeg,
                appearance.northStepRaDec
            ) - 90f
        val brightLimbAngleDeg =
            stepDirectionScreenAngleDeg(previewFrame, raDeg, decDeg, appearance.sunStepRaDec) - 90f
        drawMoonDisc(
            moonMesh = moonMesh,
            center = Offset(size.width * 0.5f, size.height * 0.5f),
            radiusPx = radiusPx,
            phaseAngleRad = appearance.phaseAngleRad,
            lunarNorthAngleDeg = lunarNorthAngleDeg,
            brightLimbAngleDeg = brightLimbAngleDeg,
            isNightVision = isNightVision,
            isAboveHorizon = true,
            skyBackground = skyBackground
        )
    }
}

/**
 * Compact 3D planetary preview card for `ObjectInfoPopup`, rendering true axial tilt,
 * Horizon-Up (or North-Up) sky orientation, visible face (including Jupiter's GRS), phase
 * shading, oblateness, Saturn's rings + shadows, and a 2-axis Celestial `N`/`E` reticle.
 */
@Composable
fun PlanetPreviewCard(
    appearance: PlanetAppearance,
    raDeg: Double,
    decDeg: Double,
    viewModel: MainViewModel,
    timeMs: Long,
    modifier: Modifier = Modifier
) {
    val body = appearance.body
    val planetBitmap = when (body) {
        PlanetBody.MERCURY -> imageResource(Res.drawable.planet_mercury)
        PlanetBody.VENUS -> imageResource(Res.drawable.planet_venus)
        PlanetBody.MARS -> imageResource(Res.drawable.planet_mars)
        PlanetBody.JUPITER -> imageResource(Res.drawable.planet_jupiter)
        PlanetBody.SATURN -> imageResource(Res.drawable.planet_saturn)
        PlanetBody.URANUS -> imageResource(Res.drawable.planet_uranus)
        PlanetBody.NEPTUNE -> imageResource(Res.drawable.planet_neptune)
        PlanetBody.PLUTO -> imageResource(Res.drawable.planet_pluto)
    }
    val ringBitmap = if (body == PlanetBody.SATURN) {
        imageResource(Res.drawable.planet_saturn_ring)
    } else {
        null
    }

    val sphereMesh = remember(planetBitmap) { PlanetSphereMesh(planetBitmap) }
    val ringMesh = remember(ringBitmap) { ringBitmap?.let { SaturnRingMesh(it) } }

    SolarSystemPreviewBox(
        raDeg = raDeg,
        decDeg = decDeg,
        viewModel = viewModel,
        timeMs = timeMs,
        modifier = modifier
    ) { previewFrame, isNightVision, _ ->
        val northPoleAngleDeg =
            stepDirectionScreenAngleDeg(previewFrame, raDeg, decDeg, appearance.northPoleStepRaDec)

        val b = (1.0 - body.flattening).toFloat()
        val phiE = appearance.subEarthLatDeg * (PI / 180.0)
        val cosE = cos(phiE).toFloat()
        val sinE = sin(phiE).toFloat()
        val bProj = sqrt(b * b * cosE * cosE + sinE * sinE)

        val maxGlobeRadius = size.height * 0.325f
        val radiusPx = if (body == PlanetBody.SATURN) {
            val rotRad = northPoleAngleDeg * (PI / 180.0)
            val cosR = abs(cos(rotRad)).toFloat()
            val sinR = abs(sin(rotRad)).toFloat()
            val hx = SATURN_RING_OUTER
            val hy = max(bProj, SATURN_RING_OUTER * abs(sinE))
            val spanX = hx * cosR + hy * sinR
            val spanY = hx * sinR + hy * cosR
            val availW = size.width * 0.88f
            val availH = size.height * 0.86f
            min(maxGlobeRadius, min((availW * 0.5f) / spanX, (availH * 0.5f) / spanY))
        } else {
            maxGlobeRadius
        }

        if (radiusPx > 1f) {
            val planetVertices = sphereMesh.getOrUpdateVertices(appearance)
            val colorFilter = if (isNightVision) PlanetNightVisionFilter else null
            sphereMesh.paint.colorFilter = colorFilter

            val ringMeshes = ringMesh?.let { mesh ->
                mesh.paint.colorFilter = colorFilter
                mesh.getOrUpdateMeshes(appearance)
            }

            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val meshScale = radiusPx * 1.003f

            fun DrawScope.drawScaledVertices(vertices: Vertices, scale: Float, paint: Paint) {
                withTransform({ scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero) }) {
                    drawIntoCanvas { canvas ->
                        canvas.drawVertices(vertices, BlendMode.Modulate, paint)
                    }
                }
            }

            withTransform({
                translate(left = center.x, top = center.y)
                rotate(degrees = northPoleAngleDeg, pivot = Offset.Zero)
            }) {
                if (ringMesh != null && ringMeshes != null) {
                    drawScaledVertices(ringMeshes.first, radiusPx, ringMesh.paint)
                }

                val clip = sphereMesh.clipPath
                clip.reset()
                clip.addOval(
                    Rect(
                        left = -radiusPx,
                        top = -radiusPx * bProj,
                        right = radiusPx,
                        bottom = radiusPx * bProj
                    )
                )
                clipPath(clip) {
                    drawScaledVertices(planetVertices, meshScale, sphereMesh.paint)
                    val globeShadow = ringMeshes?.third
                    if (ringMesh != null && globeShadow != null) {
                        drawScaledVertices(globeShadow, radiusPx, ringMesh.paint)
                    }
                }

                if (ringMesh != null && ringMeshes != null) {
                    drawScaledVertices(ringMeshes.second, radiusPx, ringMesh.paint)
                }
            }
        }
    }
}
