// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.VertexMode
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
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
private val BelowHorizonLayerPaint by lazy(LazyThreadSafetyMode.NONE) {
    Paint().apply { alpha = BELOW_HORIZON_DISC_ALPHA }
}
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
internal const val SATURN_RING_OUTER = 2.340f

private fun PlanetBody.drawableRes() = when (this) {
    PlanetBody.MERCURY -> Res.drawable.planet_mercury
    PlanetBody.VENUS -> Res.drawable.planet_venus
    PlanetBody.MARS -> Res.drawable.planet_mars
    PlanetBody.JUPITER -> Res.drawable.planet_jupiter
    PlanetBody.SATURN -> Res.drawable.planet_saturn
    PlanetBody.URANUS -> Res.drawable.planet_uranus
    PlanetBody.NEPTUNE -> Res.drawable.planet_neptune
    PlanetBody.PLUTO -> Res.drawable.planet_pluto
}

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
internal class PlanetSphereMesh(planetBitmap: ImageBitmap) {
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
internal class SaturnRingMesh(ringBitmap: ImageBitmap) {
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
    fun toNeu(ra: Double, dec: Double): Triple<Double, Double, Double> {
        val raR = ra * (PI / 180.0)
        val decR = dec * (PI / 180.0)
        val c = cos(decR)
        val vx = c * cos(raR)
        val vy = c * sin(raR)
        val vz = sin(decR)
        return Triple(
            frame.nx * vx + frame.ny * vy + frame.nz * vz,
            frame.ex * vx + frame.ey * vy + frame.ez * vz,
            frame.ux * vx + frame.uy * vy + frame.uz * vz
        )
    }

    val [n0, e0, u0] = toNeu(raDeg, decDeg)
    val [n1, e1, u1] = toNeu(stepRaDec.first, stepRaDec.second)
    val right = n0 * e1 - e0 * n1
    val up = (n0 * n0 + e0 * e0) * u1 - u0 * (n0 * n1 + e0 * e1)
    if (hypot(right, up) < 1e-12) return 0f
    return (atan2(right, up) * (180.0 / PI)).toFloat()
}

private data class PreviewZoomConfig(
    val minZoom: Float,
    val maxZoom: Float,
    val presetZoomOut: Float,
    val baseRadiusPx: Float,
    val poleAngleDeg: Float,
    val maxPanRp: Float,
    val fovAt1xArcsec: Double
)

@Composable
private fun formatPreviewScale(arcsec: Double): String = when {
    arcsec < 120.0 -> stringResource(
        Res.string.format_arcsec,
        String.format(if (arcsec < 1.0) "%.2f" else if (arcsec < 10.0) "%.1f" else "%.0f", arcsec)
    )

    arcsec < 3600.0 -> stringResource(
        Res.string.format_arcmin,
        String.format(if (arcsec < 600.0) "%.1f" else "%.0f", arcsec / 60.0)
    )

    else -> stringResource(Res.string.format_degree, String.format("%.1f", arcsec / 3600.0))
}

/**
 * Shared `184.dp` rounded dark preview card with Horizon-Up (or North-Up) sky frame,
 * optional pinch-to-zoom / 1-finger pan + `TopEnd` zoom-out/reset button, `"Zenith ↑"` / `"North ↑"`
 * orientation (+ live FOV scale) pill, and 2-axis Celestial `N`/`E` reticle.
 */
@Composable
private fun SolarSystemPreviewBox(
    raDeg: Double,
    decDeg: Double,
    viewModel: MainViewModel,
    timeMs: Long,
    modifier: Modifier = Modifier,
    resetKey: Any? = null,
    zoomConfigProvider: ((previewFrame: SkyHorizontalFrame, wPx: Float, hPx: Float) -> PreviewZoomConfig)? = null,
    content: DrawScope.(previewFrame: SkyHorizontalFrame, zoomConfig: PreviewZoomConfig?, zoom: Float, panOffsetRp: Offset, isNightVision: Boolean, skyBackground: Color) -> Unit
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
    val northLabel = stringResource(Res.string.label_north_compact)
    val eastLabel = stringResource(Res.string.label_east_compact)
    val northMeasured = remember(textMeasurer, northLabel) {
        textMeasurer.measure(northLabel, ReticleTextStyle)
    }
    val eastMeasured = remember(textMeasurer, eastLabel) {
        textMeasurer.measure(eastLabel, ReticleTextStyle)
    }
    val shape = RoundedCornerShape(12.dp)
    var zoom by remember(resetKey) { mutableFloatStateOf(1f) }
    var panOffsetRp by remember(resetKey) { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(184.dp)
            .clip(shape)
            .background(extColors.skyBackground)
            .border(1.dp, extColors.subtleBorder, shape)
    ) {
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        val zoomConfig = remember(previewFrame, wPx, hPx, zoomConfigProvider) {
            if (wPx > 0f && hPx > 0f) zoomConfigProvider?.invoke(previewFrame, wPx, hPx) else null
        }
        val clampedZoom = if (zoomConfig != null) {
            zoom.coerceIn(zoomConfig.minZoom, zoomConfig.maxZoom)
        } else {
            1f
        }
        val latestZoomConfig by rememberUpdatedState(zoomConfig)

        val pinchModifier = if (zoomConfigProvider != null) {
            Modifier.pointerInput(resetKey) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var pastSlop = false
                    var zoomAcc = 1f
                    var panAcc = Offset.Zero
                    do {
                        val event = awaitPointerEvent()
                        val canceled = event.changes.any { it.isConsumed }
                        if (!canceled) {
                            val cfg = latestZoomConfig
                            if (cfg != null) {
                                val pressedCount = event.changes.count { it.pressed }
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                if (!pastSlop) {
                                    zoomAcc *= zoomChange
                                    panAcc += panChange
                                    val centroidSize =
                                        event.calculateCentroidSize(useCurrent = false)
                                    val zoomMotion = abs(1f - zoomAcc) * centroidSize
                                    if (pressedCount >= 2 || zoomMotion > slop || panAcc.getDistance() > slop) {
                                        pastSlop = true
                                    }
                                }
                                if (pastSlop) {
                                    var nextZoom = zoom.coerceIn(cfg.minZoom, cfg.maxZoom)
                                    if (zoomChange.isFinite() && zoomChange > 0f && zoomChange != 1f) {
                                        nextZoom = (nextZoom * zoomChange).coerceIn(
                                            cfg.minZoom,
                                            cfg.maxZoom
                                        )
                                        zoom = nextZoom
                                    }
                                    if (panChange != Offset.Zero) {
                                        val effR = (cfg.baseRadiusPx * nextZoom).coerceAtLeast(1f)
                                        val maxP = cfg.maxPanRp
                                        panOffsetRp = Offset(
                                            (panOffsetRp.x + panChange.x / effR).coerceIn(
                                                -maxP,
                                                maxP
                                            ),
                                            (panOffsetRp.y + panChange.y / effR).coerceIn(
                                                -maxP,
                                                maxP
                                            )
                                        )
                                    }
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) change.consume()
                                    }
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
        } else {
            Modifier
        }

        Canvas(modifier = Modifier.fillMaxSize().then(pinchModifier)) {
            content(
                previewFrame,
                zoomConfig,
                clampedZoom,
                panOffsetRp,
                isNightVision,
                extColors.skyBackground
            )

            // Compact 2-axis Celestial N / E orientation reticle in BottomEnd.
            val armPx = 12.dp.toPx()
            val labelPadPx = 6.dp.toPx()
            val reticleCenter = Offset(size.width - 26.dp.toPx(), size.height - 26.dp.toPx())
            val strokePx = 1.25.dp.toPx()

            fun drawAxis(angleDeg: Float, measured: TextLayoutResult) {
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
                    color = reticleColor,
                    topLeft = Offset(
                        reticleCenter.x + dx * (armPx + labelPadPx) - measured.size.width * 0.5f,
                        reticleCenter.y + dy * (armPx + labelPadPx) - measured.size.height * 0.5f
                    )
                )
            }

            drawAxis(celestialNorthAngleDeg, northMeasured)
            drawAxis(celestialNorthAngleDeg - 90f, eastMeasured)
        }

        val orientationLabel = stringResource(
            if (useTopocentric) Res.string.planet_orientation_zenith_up
            else Res.string.planet_orientation_north_up
        )
        val badgeText = if (zoomConfig != null) {
            "$orientationLabel · ${formatPreviewScale(zoomConfig.fovAt1xArcsec / clampedZoom)}"
        } else {
            orientationLabel
        }
        Text(
            text = badgeText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
            maxLines = 1,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp)
                .background(extColors.mapOverlaySurface, RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )

        if (zoomConfig != null) {
            val isTransformed =
                abs(clampedZoom - 1f) > 0.02f || panOffsetRp.getDistance() > 0.05f
            val showPresetZoomOut = !isTransformed && zoomConfig.presetZoomOut < 0.98f
            if (isTransformed || showPresetZoomOut) {
                IconButton(
                    onClick = {
                        zoom = if (isTransformed) 1f else zoomConfig.presetZoomOut
                        panOffsetRp = Offset.Zero
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(32.dp)
                        .background(extColors.mapOverlaySurface, CircleShape)
                ) {
                    Icon(
                        imageVector = if (isTransformed) Icons.Default.Refresh else Icons.Default.ZoomOut,
                        contentDescription = stringResource(
                            if (isTransformed) Res.string.cd_reset_view else Res.string.cd_zoom_out
                        ),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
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
    ) { previewFrame, _, _, _, isNightVision, skyBackground ->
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

internal class PlanetMeshCache(
    private val planetBitmaps: Array<ImageBitmap>,
    private val saturnRingBitmap: ImageBitmap
) {
    private val sphereMeshes = arrayOfNulls<PlanetSphereMesh>(planetBitmaps.size)
    private var saturnRingMesh: SaturnRingMesh? = null

    internal fun sphere(body: PlanetBody): PlanetSphereMesh =
        sphereMeshes[body.ordinal] ?: PlanetSphereMesh(planetBitmaps[body.ordinal]).also {
            sphereMeshes[body.ordinal] = it
        }

    internal fun ring(body: PlanetBody): SaturnRingMesh? =
        if (body == PlanetBody.SATURN) {
            saturnRingMesh ?: SaturnRingMesh(saturnRingBitmap).also { saturnRingMesh = it }
        } else {
            null
        }
}

@Composable
internal fun rememberPlanetMeshCache(): PlanetMeshCache {
    val bitmaps = PlanetBody.entries.map { imageResource(it.drawableRes()) }
    val saturnRing = imageResource(Res.drawable.planet_saturn_ring)
    return remember(bitmaps, saturnRing) {
        PlanetMeshCache(bitmaps.toTypedArray(), saturnRing)
    }
}

internal fun DrawScope.drawPlanetDisc(
    appearance: PlanetAppearance,
    sphereMesh: PlanetSphereMesh,
    ringMesh: SaturnRingMesh?,
    center: Offset,
    equatorialRadiusPx: Float,
    northPoleAngleDeg: Float,
    isNightVision: Boolean,
    isAboveHorizon: Boolean = true
) {
    if (!equatorialRadiusPx.isFinite() || equatorialRadiusPx <= 0f) return
    if (equatorialRadiusPx < 1.6.dp.toPx()) {
        val discAlpha = if (isAboveHorizon) 1f else BELOW_HORIZON_DISC_ALPHA
        drawCircle(
            color = (if (isNightVision) PureRed else Color(0xFFE8D8B0)).copy(alpha = discAlpha),
            radius = max(equatorialRadiusPx, 1.8.dp.toPx()),
            center = center
        )
        return
    }

    val planetVertices = sphereMesh.getOrUpdateVertices(appearance)
    val colorFilter = if (isNightVision) PlanetNightVisionFilter else null
    sphereMesh.paint.colorFilter = colorFilter

    val ringMeshes = ringMesh?.let { mesh ->
        mesh.paint.colorFilter = colorFilter
        mesh.getOrUpdateMeshes(appearance)
    }

    val bProj = appearance.projectedPolarRatio
    val meshScale = equatorialRadiusPx * 1.003f
    val layerPad = (if (appearance.body == PlanetBody.SATURN) {
        equatorialRadiusPx * SATURN_RING_OUTER
    } else {
        equatorialRadiusPx
    }) + 2f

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
        if (!isAboveHorizon) {
            drawContext.canvas.saveLayer(
                Rect(-layerPad, -layerPad, layerPad, layerPad),
                BelowHorizonLayerPaint
            )
        }
        try {
            if (ringMesh != null && ringMeshes != null) {
                drawScaledVertices(ringMeshes.first, equatorialRadiusPx, ringMesh.paint)
            }

            val clip = sphereMesh.clipPath
            clip.reset()
            clip.addOval(
                Rect(
                    left = -equatorialRadiusPx,
                    top = -equatorialRadiusPx * bProj,
                    right = equatorialRadiusPx,
                    bottom = equatorialRadiusPx * bProj
                )
            )
            clipPath(clip) {
                drawScaledVertices(planetVertices, meshScale, sphereMesh.paint)
                val globeShadow = ringMeshes?.third
                if (ringMesh != null && globeShadow != null) {
                    drawScaledVertices(globeShadow, equatorialRadiusPx, ringMesh.paint)
                }
                val shadowColor = if (isNightVision) {
                    PureBlack.copy(alpha = 0.92f)
                } else {
                    ShadowDayColor.copy(alpha = 0.88f)
                }
                val minShadowR = 1.3.dp.toPx()
                val maxShadowR = 2.8.dp.toPx()
                for (moon in appearance.moons) {
                    val sh = moon.shadowOnGlobe ?: continue
                    val shR = (moon.radiusRp * equatorialRadiusPx).coerceIn(minShadowR, maxShadowR)
                    drawCircle(
                        color = shadowColor,
                        radius = shR,
                        center = Offset(
                            sh.first * equatorialRadiusPx,
                            sh.second * equatorialRadiusPx
                        )
                    )
                }
            }

            if (ringMesh != null && ringMeshes != null) {
                drawScaledVertices(ringMeshes.second, equatorialRadiusPx, ringMesh.paint)
            }
        } finally {
            if (!isAboveHorizon) {
                drawContext.canvas.restore()
            }
        }
    }
}

private val ReticleTextStyle = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
private val MoonDayDotColor = Color(0xFFFFF8E7)
private val ShadowDayColor = Color(0xFF060608)
private val MoonLabelStyle = TextStyle(
    fontSize = 9.sp,
    fontWeight = FontWeight.Medium,
    shadow = Shadow(PureBlack.copy(alpha = 0.85f), blurRadius = 4f)
)

/**
 * Compact 3D planetary preview card for `ObjectInfoPopup`, rendering true axial tilt,
 * Horizon-Up (or North-Up) sky orientation, visible face (including Jupiter's GRS), phase
 * shading, oblateness, Saturn's rings + shadows, pinch-to-zoom / pan, and curated regular moons
 * with occultations, eclipses, and Jupiter/Saturn shadow transits.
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
    val planetBitmap = imageResource(body.drawableRes())
    val ringBitmap = if (body == PlanetBody.SATURN) {
        imageResource(Res.drawable.planet_saturn_ring)
    } else {
        null
    }

    val sphereMesh = remember(planetBitmap) { PlanetSphereMesh(planetBitmap) }
    val ringMesh = remember(ringBitmap) { ringBitmap?.let { SaturnRingMesh(it) } }

    val textMeasurer = rememberTextMeasurer()
    val moonLabelLayouts = remember(textMeasurer, body) {
        appearance.moons.associate { moon ->
            moon.name to textMeasurer.measure(moon.name, MoonLabelStyle)
        }
    }

    val bProj = appearance.projectedPolarRatio
    val absSinE = abs(sin(appearance.subEarthLatDeg * (PI / 180.0))).toFloat()

    fun rotatedSpan(hx: Float, hy: Float, absCos: Float, absSin: Float): Pair<Float, Float> =
        (hx * absCos + hy * absSin) to (hx * absSin + hy * absCos)

    fun fitOrbitZoom(
        orbitRp: Float,
        baseR: Float,
        wPx: Float,
        hPx: Float,
        absCos: Float,
        absSin: Float
    ): Float {
        if (orbitRp <= 0f || baseR <= 1f) return 1f
        // Account for inclined orbits (Triton, Iapetus, Uranus polar views) in bounding envelope.
        val polarFactor = when (body) {
            PlanetBody.NEPTUNE -> 1f
            PlanetBody.SATURN -> if (orbitRp > 30f) 0.45f else max(absSinE, 0.22f)
            else -> max(absSinE, 0.22f)
        }
        val [spanX, spanY] = rotatedSpan(orbitRp, orbitRp * polarFactor, absCos, absSin)
        val targetR = min((wPx * 0.44f) / spanX, (hPx * 0.43f) / spanY)
        return (targetR / baseR).coerceIn(0.01f, 1f)
    }

    val density = LocalDensity.current
    val eclipsedStroke = remember(density) { Stroke(with(density) { 0.9.dp.toPx() }) }
    val placedRects = remember { ArrayList<Rect>(24) }
    val zoomConfigProvider = remember(appearance, raDeg, decDeg) {
        { previewFrame: SkyHorizontalFrame, wPx: Float, hPx: Float ->
            val poleDeg = stepDirectionScreenAngleDeg(
                previewFrame, raDeg, decDeg, appearance.northPoleStepRaDec
            )
            val rotRad = poleDeg * (PI / 180.0)
            val absCos = abs(cos(rotRad)).toFloat()
            val absSin = abs(sin(rotRad)).toFloat()
            val maxGlobeRadius = hPx * 0.325f
            val baseR = if (body == PlanetBody.SATURN) {
                val [spanX, spanY] = rotatedSpan(
                    SATURN_RING_OUTER, max(bProj, SATURN_RING_OUTER * absSinE), absCos, absSin
                )
                min(maxGlobeRadius, min((wPx * 0.44f) / spanX, (hPx * 0.43f) / spanY))
            } else {
                maxGlobeRadius
            }.coerceAtLeast(1f)
            PreviewZoomConfig(
                minZoom = fitOrbitZoom(body.maxMoonOrbitRp, baseR, wPx, hPx, absCos, absSin),
                maxZoom = if (body == PlanetBody.SATURN) 2.2f else 1.8f,
                presetZoomOut = fitOrbitZoom(
                    body.primaryMoonOrbitRp,
                    baseR,
                    wPx,
                    hPx,
                    absCos,
                    absSin
                ),
                baseRadiusPx = baseR,
                poleAngleDeg = poleDeg,
                maxPanRp = max(body.maxMoonOrbitRp, 1.2f),
                fovAt1xArcsec = appearance.angularDiameterArcsec * (hPx / (2.0 * baseR))
            )
        }
    }

    SolarSystemPreviewBox(
        raDeg = raDeg,
        decDeg = decDeg,
        viewModel = viewModel,
        timeMs = timeMs,
        modifier = modifier,
        resetKey = body,
        zoomConfigProvider = zoomConfigProvider
    ) { _, zoomCfg, zoom, panOffsetRp, nightVision, _ ->
        val cfg = zoomCfg ?: return@SolarSystemPreviewBox
        val northPoleAngleDeg = cfg.poleAngleDeg
        val rotRad = northPoleAngleDeg * (PI / 180.0)
        val cosRot = cos(rotRad).toFloat()
        val sinRot = sin(rotRad).toFloat()
        val absCos = abs(cosRot)
        val absSin = abs(sinRot)
        val effectiveRadiusPx = cfg.baseRadiusPx * zoom
        val center = Offset(
            size.width * 0.5f + panOffsetRp.x * effectiveRadiusPx,
            size.height * 0.5f + panOffsetRp.y * effectiveRadiusPx
        )
        val moons = appearance.moons
        val moonBaseColor = if (nightVision) PureRed else MoonDayDotColor
        val minEclipsedR = 2.0.dp.toPx()

        fun moonScreenPos(moon: PlanetaryMoonPosition): Offset = Offset(
            center.x + (moon.xRp * cosRot - moon.yRp * sinRot) * effectiveRadiusPx,
            center.y + (moon.xRp * sinRot + moon.yRp * cosRot) * effectiveRadiusPx
        )

        fun moonDotRadiusPx(moon: PlanetaryMoonPosition): Float =
            (2.3f - ((moon.magnitude - 4.6) / 10.2).toFloat().coerceIn(0f, 1f)).dp.toPx()

        fun drawMoonDot(moon: PlanetaryMoonPosition, pt: Offset, dotR: Float) {
            if (pt.x < -8f || pt.x > size.width + 8f || pt.y < -8f || pt.y > size.height + 8f) return
            if (moon.isEclipsed) {
                drawCircle(
                    color = moonBaseColor.copy(alpha = 0.55f),
                    radius = max(dotR, minEclipsedR),
                    center = pt,
                    style = eclipsedStroke
                )
            } else {
                val dotAlpha = if (moon.magnitude <= 8.5) {
                    1f
                } else {
                    (1f - 0.35f * ((moon.magnitude - 8.5) / 6.3).toFloat().coerceIn(0f, 1f))
                }
                drawCircle(
                    color = moonBaseColor.copy(alpha = dotAlpha),
                    radius = dotR,
                    center = pt
                )
            }
        }

        // 1. Behind-planet moons (skipping those occulted behind the oblate silhouette).
        for (moon in moons) {
            if (moon.depthRp >= 0f || moon.isOcculted) continue
            drawMoonDot(moon, moonScreenPos(moon), moonDotRadiusPx(moon))
        }

        // 2. Planet globe, Saturn rings, and Jupiter/Saturn moon shadow transits.
        drawPlanetDisc(
            appearance = appearance,
            sphereMesh = sphereMesh,
            ringMesh = ringMesh,
            center = center,
            equatorialRadiusPx = effectiveRadiusPx,
            northPoleAngleDeg = northPoleAngleDeg,
            isNightVision = nightVision
        )

        // 3. In-front moons + 4. Upright full-name labels (brightest-first with 4-slot collision avoidance).
        if (moons.isNotEmpty()) {
            val canvasW = size.width
            val canvasH = size.height
            val edgePad = 4.dp.toPx()
            val labelGap = 3.5.dp.toPx()
            val fontScale = density.fontScale.coerceAtLeast(1f)
            placedRects.clear()
            // Exclude BottomStart orientation/scale pill, BottomEnd N/E reticle, and TopEnd button.
            placedRects.add(
                Rect(
                    0f,
                    canvasH - (30.dp.toPx() * fontScale),
                    140.dp.toPx() * fontScale,
                    canvasH
                )
            )
            placedRects.add(Rect(canvasW - 54.dp.toPx(), canvasH - 54.dp.toPx(), canvasW, canvasH))
            placedRects.add(Rect(canvasW - 44.dp.toPx(), 0f, canvasW, 44.dp.toPx()))

            val [avoidHx, avoidHy] = rotatedSpan(1.05f, 1.05f * bProj, absCos, absSin)
            val globeAvoidRect = Rect(
                center.x - avoidHx * effectiveRadiusPx, center.y - avoidHy * effectiveRadiusPx,
                center.x + avoidHx * effectiveRadiusPx, center.y + avoidHy * effectiveRadiusPx
            )

            for (moon in moons) {
                if (moon.isOcculted) continue

                val pt = moonScreenPos(moon)
                val sx = pt.x
                val sy = pt.y
                val dotR = moonDotRadiusPx(moon)
                if (moon.depthRp >= 0f) drawMoonDot(moon, pt, dotR)

                if (sx < edgePad || sx > canvasW - edgePad || sy < edgePad || sy > canvasH - edgePad) continue
                val layout = moonLabelLayouts[moon.name] ?: continue
                val lw = layout.size.width.toFloat()
                val lh = layout.size.height.toFloat()
                val visualR = if (moon.isEclipsed) max(dotR, minEclipsedR) else dotR

                val maxLeft = (canvasW - edgePad - lw).coerceAtLeast(edgePad)
                var chosen: Rect? = null
                var fallbackOverGlobe: Rect? = null
                // Try 4 upright slots (below, above, right, left), preferring slots clear of the planet globe.
                for (slot in 0..3) {
                    val candLeft = when (slot) {
                        0, 1 -> (sx - lw * 0.5f).coerceIn(edgePad, maxLeft)
                        2 -> sx + visualR + labelGap
                        else -> sx - visualR - labelGap - lw
                    }
                    val candTop = when (slot) {
                        0 -> sy + visualR + labelGap
                        1 -> sy - visualR - labelGap - lh
                        else -> sy - lh * 0.5f
                    }
                    if (candLeft < edgePad || candLeft + lw > canvasW - edgePad ||
                        candTop < edgePad || candTop + lh > canvasH - edgePad
                    ) continue
                    val rect = Rect(candLeft, candTop, candLeft + lw, candTop + lh)
                    if (placedRects.any { it.overlaps(rect) }) continue
                    if (!rect.overlaps(globeAvoidRect)) {
                        chosen = rect
                        break
                    } else if (fallbackOverGlobe == null) {
                        fallbackOverGlobe = rect
                    }
                }
                val placed = chosen ?: fallbackOverGlobe ?: continue
                placedRects.add(placed)
                val labelAlpha = when {
                    moon.isEclipsed -> 0.45f
                    moon.magnitude <= 11.5 -> 0.85f
                    else -> 0.70f
                }
                drawText(
                    layout,
                    color = moonBaseColor.copy(alpha = labelAlpha),
                    topLeft = Offset(placed.left, placed.top)
                )
            }
        }
    }
}
