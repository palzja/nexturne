package com.nocturne.music.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Nocturne's Aperture Ring: three nested circles on a 108 x 108 grid that an even-odd fill turns into an outer band
 * (radii 17.231 to 28) and a solid centre dot (radius 9.692), with a horizontal tick from x 68 to x 82 across the band's
 * waist. The mark's box is 26..82 on both axes.
 *
 * These are the same three circles and the same tick the launcher drawables carry
 * (`res/drawable/ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`, `ic_notification.xml`), which
 * `tools/logo/make_icons.py` generates from the gradients mint #CBE4D8 to green #8FE3BC. `NocturneMarkTest` keeps the
 * two in step.
 */
object NocturneMark {
    const val CX = 54f
    const val CY = 54f

    /** The three circles of the aperture, outermost first. The even-odd fill leaves a band from [MID] to [OUTER]. */
    const val OUTER = 28f
    const val MID = 17.231f
    const val INNER = 9.692f

    /** The tick across the band's waist, from [TICK_LEFT] out to [TICK_RIGHT]. */
    const val TICK_LEFT = 68f
    const val TICK_RIGHT = 82f
    const val TICK_TOP = 51.846f
    const val TICK_BOTTOM = 56.154f

    /** The mark's box on the grid. */
    const val LEFT = CX - OUTER
    const val TOP = CY - OUTER
    const val RIGHT = CX + OUTER
    const val BOTTOM = CY + OUTER
    const val BOX_W = RIGHT - LEFT
    const val BOX_H = BOTTOM - TOP

    /** The middle of the box: callers place the mark by this point. */
    const val MID_X = (LEFT + RIGHT) / 2f
    const val MID_Y = (TOP + BOTTOM) / 2f

    /**
     * The mark's colour. The mark is one flat colour: the tick is a notch cut into the band, not a second shape, so it
     * cannot take a colour of its own.
     */
    class Look(val color: Color) {
        /** Kept so callers that used to pass a separate accent still compile; it is ignored. */
        @Suppress("UNUSED_PARAMETER")
        constructor(color: Color, accent: Color) : this(color)
    }

    /** The mark for a page: white on dark pages, dark ink on light ones. */
    fun forPage(dark: Boolean): Look = Look(if (dark) NocturneMarkLook.OnDark else NocturneMarkLook.OnLight)

    /**
     * The tick's length (fraction of the full one) for a loader at [phase] 0..1, breathing between [low] and 1 on a slow
     * sine. Three values come back so the callers that used to animate three bars keep one shared shape; the first one
     * drives the tick.
     */
    fun levels(phase: Float, low: Float, out: FloatArray = FloatArray(3)): FloatArray {
        val w = 0.5f - 0.5f * cos(2f * Math.PI.toFloat() * phase)
        val level = low + (1f - low) * w
        out[0] = level
        out[1] = level
        out[2] = level
        return out
    }

    /**
     * The whole mark as one even-odd path: the three nested circles leave a band plus a centre dot, and the tick
     * rectangle is subtracted where it crosses the band. That notch is what separates the tick from the ring.
     *
     * [tickLength] is how far the tick reaches, 0..1 of the way from [TICK_LEFT] to [TICK_RIGHT]; the loaders animate
     * it, which makes the notch grow across the band.
     */
    internal fun aperturePath(tickLength: Float = 1f): Path {
        val length = tickLength.coerceIn(0f, 1f)
        val right = TICK_LEFT + (TICK_RIGHT - TICK_LEFT) * length
        val path = Path()
        path.fillType = PathFillType.EvenOdd
        path.addOval(Rect(CX - OUTER, CY - OUTER, CX + OUTER, CY + OUTER))
        path.addOval(Rect(CX - MID, CY - MID, CX + MID, CY + MID))
        path.addOval(Rect(CX - INNER, CY - INNER, CX + INNER, CY + INNER))
        if (right > TICK_LEFT) path.addRect(Rect(TICK_LEFT, TICK_TOP, right, TICK_BOTTOM))
        return path
    }

    // ---- the app tile (the default launcher icon as one picture) -------------------------------------------------

    /**
     * The corners of the tile: a continuous-curvature rounded square (corner radius 22.37 % of the side, smoothing 0.6),
     * as one list of path steps on a square of side [side]: per corner a cubic, an arc of the corner circle and a cubic.
     * Returned as (kind, values) pairs so the maths can be checked without Android: kind 0 = line to (x, y), 1 = cubic
     * (x1, y1, x2, y2, x, y), 2 = arc (left, top, right, bottom, startDeg, sweepDeg).
     */
    fun squircleSteps(side: Float): List<Pair<Int, FloatArray>> {
        val w = side
        val r = 0.2237f * side
        val s = 0.6f
        val p = (1f + s) * r
        val arcMeasure = Math.toRadians(90.0 * (1.0 - s))
        val arcLen = (sin(arcMeasure / 2.0) * r * sqrt(2.0)).toFloat()
        val alpha = Math.toRadians((90.0 - 90.0 * (1.0 - s)) / 2.0)
        val p3p4 = (r * tan(alpha / 2.0)).toFloat()
        val beta = Math.toRadians(45.0 * s)
        val c = (p3p4 * cos(beta)).toFloat()
        val d = (c * tan(beta)).toFloat()
        val b = (p - arcLen - c - d) / 3f
        val a = 2f * b
        val x0 = w - p
        val half = w / 2f
        // the top-right corner; the others are it turned by 90 degrees about the middle
        fun rot(x: Float, y: Float, k: Int): Pair<Float, Float> {
            var px = x
            var py = y
            repeat(k) {
                val nx = half - (py - half)
                val ny = half + (px - half)
                px = nx
                py = ny
            }
            return px to py
        }
        val out = ArrayList<Pair<Int, FloatArray>>()
        val qx = x0 + a + b + c + arcLen
        val qy = d + arcLen
        for (k in 0..3) {
            val (lx, ly) = rot(w - p, 0f, k)
            out += 0 to floatArrayOf(lx, ly)
            val (c1x, c1y) = rot(x0 + a, 0f, k)
            val (c2x, c2y) = rot(x0 + a + b, 0f, k)
            val (e1x, e1y) = rot(x0 + a + b + c, d, k)
            out += 1 to floatArrayOf(c1x, c1y, c2x, c2y, e1x, e1y)
            // the corner circle: centre (w - r, r) turned with the corner, the arc symmetric about its 45 degree line
            val (ccx, ccy) = rot(w - r, r, k)
            val start = -45f - 45f * (1f - s) + 90f * k
            out += 2 to floatArrayOf(ccx - r, ccy - r, ccx + r, ccy + r, start, 90f * (1f - s))
            val (d1x, d1y) = rot(qx + d, qy + c, k)
            val (d2x, d2y) = rot(qx + d, qy + b + c, k)
            val (e2x, e2y) = rot(qx + d, qy + a + b + c, k)
            out += 1 to floatArrayOf(d1x, d1y, d2x, d2y, e2x, e2y)
        }
        return out
    }

    fun squirclePath(side: Float, left: Float = 0f, top: Float = 0f): Path {
        val path = Path()
        var first = true
        for ((kind, v) in squircleSteps(side)) {
            when (kind) {
                0 -> if (first) {
                    path.moveTo(left + v[0], top + v[1])
                    first = false
                } else {
                    path.lineTo(left + v[0], top + v[1])
                }
                1 -> path.cubicTo(left + v[0], top + v[1], left + v[2], top + v[3], left + v[4], top + v[5])
                else -> path.arcTo(Rect(left + v[0], top + v[1], left + v[2], top + v[3]), v[4], v[5], false)
            }
        }
        path.close()
        return path
    }
}

/**
 * Draws the Nocturne mark with the middle of its box at [centre], [scale] px per grid unit (by default the 108 grid fills
 * the smaller side).
 *
 * [arc] 0..1 is the launch step: at 0 the aperture is 62 % of its size, turned 38 degrees back and invisible; at 1 it is
 * home and solid. [bars]: the tick's length as a fraction of the full one (the loaders pass `levels(...)[0]`), null =
 * full; [alpha] the whole mark.
 */
fun DrawScope.drawNocturneMark(
    look: NocturneMark.Look,
    scale: Float = size.minDimension / 108f,
    centre: Offset = center,
    arc: Float = 1f,
    bars: FloatArray? = null,
    alpha: Float = 1f,
) {
    if (alpha <= 0f) return
    val m = NocturneMark
    val a = arc.coerceIn(0f, 1f)
    val grow = 0.62f + 0.38f * a
    withTransform({
        translate(centre.x - m.MID_X * scale, centre.y - m.MID_Y * scale)
        scale(scale, scale, pivot = Offset.Zero)
    }) {
        if (a > 0f) {
            val pivot = Offset(m.CX, m.CY)
            val length = (bars?.getOrNull(0) ?: 1f).coerceIn(0f, 1f)
            withTransform({
                rotate(-38f * (1f - a), pivot = pivot)
                scale(grow, grow, pivot = pivot)
            }) {
                drawPath(m.aperturePath(length), look.color, alpha = alpha * a)
            }
        }
    }
}

/**
 * The app tile: the default launcher icon as one picture in the smaller square of the scope, centred: a dark squircle
 * (#1C1C1E to #0B0B0C) with a light rim and the white mark. [clip] false fills the whole square (for places that cut
 * their own shape).
 */
fun DrawScope.drawNocturneTile(clip: Boolean = true) {
    val side = size.minDimension
    val left = (size.width - side) / 2f
    val top = (size.height - side) / 2f
    val k = side / 1024f
    val body: DrawScope.() -> Unit = {
        drawRect(Brush.verticalGradient(0f to NocturneMarkLook.TileTop, 1f to NocturneMarkLook.TileBottom, startY = top, endY = top + side), Offset(left, top), Size(side, side))
        // the mark: its 56-unit box fills 620 of the 1024 tile px, centred slightly above the middle
        drawNocturneMark(
            NocturneMark.Look(NocturneMarkLook.OnDark),
            scale = 620f * k / NocturneMark.BOX_H,
            centre = Offset(left + 512f * k, top + 500f * k),
        )
    }
    if (!clip) {
        body()
        return
    }
    val shape = NocturneMark.squirclePath(side, left, top)
    clipPath(shape) { body() }
    // the rim: a light edge, strongest at the top (10 units wide on the 1024 tile, half of it inside)
    drawPath(
        shape,
        Brush.verticalGradient(*NocturneMarkLook.TileRim.toTypedArray(), startY = top, endY = top + side),
        style = Stroke(NocturneMarkLook.TILE_RIM_WIDTH * k),
    )
}
