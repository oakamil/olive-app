// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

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
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.VertexMode
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.PI
import kotlin.math.cos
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
                val t = ((mu0 + 0.03f) / 0.11f).coerceIn(0f, 1f)
                val termFade = t * t * (3f - 2f * t)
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
