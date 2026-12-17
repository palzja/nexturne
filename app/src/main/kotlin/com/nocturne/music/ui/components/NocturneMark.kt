package com.nocturne.music.ui.components

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Nocturne's Aperture Ring: two concentric bands closing on a tick at the right, on a 108 x 108 grid.
 *
 * The ring is a band around (54, 54) between radii 23 and 33 (mean 28, stroke 10). The tick runs from x 68 to x 82
 * across the ring's waist, 4.308 tall, and is the one bright spot the eye lands on. The mark's box is 21..87 on both
 * axes, so it is square; white on dark grounds and on its tile (#1C1C1E to #0B0B0C with a light rim), dark ink #1A1A1A
 * on light pages.
 *
 * The launcher drawables in `res/drawable/ic_launcher_*.xml` are generated from the same geometry by
 * `tools/logo/make_icons.py`, and `NocturneMarkTest` holds the two together.
 */
object NocturneMark {
    const val CX = 54f
    const val CY = 54f
    const val RADIUS = 28f
    const val STROKE = 10f
    const val OUTER = RADIUS + STROKE / 2f
    const val INNER = RADIUS - STROKE / 2f

    /** The tick: from [TICK_LEFT] to [TICK_RIGHT], centred on the ring's waist. */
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

    /** The mark's colours: [color] for the ring, [tick] for the tick (the loader's accent; the same colour otherwise). */
    class Look(val color: Color, val tick: Color = color)

    /** The mark for a page: white on dark pages, dark ink on light ones. */
    fun forPage(dark: Boolean): Look = Look(if (dark) NocturneMarkLook.OnDark else NocturneMarkLook.OnLight)

    /**
     * The tick's lengths (fractions of the full one) for a loader at [phase] 0..1: it breathes between [low] and 1 on a
     * slow sine. Three values are returned so the callers that used to animate three bars keep one shared shape; the
     * first one drives the tick.
     */
    fun levels(phase: Float, low: Float, out: FloatArray = FloatArray(3)): FloatArray {
        val w = 0.5f - 0.5f * cos(2f * Math.PI.toFloat() * phase)
        val level = low + (1f - low) * w
        out[0] = level
        out[1] = level
        out[2] = level
        return out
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

    // ---- the shapes ----------------------------------------------------------------------------------------------

    private val RingRect = Rect(CX - RADIUS, CY - RADIUS, CX + RADIUS, CY + RADIUS)

    /**
     * The ring as an arc of [sweep] degrees centred on the top of the circle, drawn with a [STROKE] wide pen. A full
     * sweep is a closed band; anything less leaves the two flat ends the launcher icon has when it is half drawn.
     */
    internal fun addRing(path: Path, sweep: Float) {
        if (sweep >= 360f) {
            path.addOval(RingRect)
            return
        }
        path.addArc(RingRect, 270f - sweep / 2f, sweep)
    }

    /** The tick, [length] of the way out from [TICK_LEFT] to [TICK_RIGHT] (1 = the full tick). */
    internal fun addTick(path: Path, length: Float) {
        val right = TICK_LEFT + (TICK_RIGHT - TICK_LEFT) * length.coerceIn(0f, 1f)
        if (right <= TICK_LEFT) return
        path.addRect(Rect(TICK_LEFT, TICK_TOP, right, TICK_BOTTOM))
    }
}

/**
 * Draws the Nocturne mark with the middle of its box at [centre], [scale] px per grid unit (by default the 108 grid fills
 * the smaller side). [arc] 0..1: how much of the ring shows, growing from its top both ways; [bars]: the tick's length as
 * a fraction of the full one (the loaders pass `levels(...)[0]`), null = full; [alpha] the whole mark.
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
    withTransform({
        translate(centre.x - m.MID_X * scale, centre.y - m.MID_Y * scale)
        scale(scale, scale, pivot = Offset.Zero)
    }) {
        if (a > 0f) {
            val ringPath = Path()
            m.addRing(ringPath, 360f * a)
            drawPath(ringPath, look.color, alpha = alpha, style = Stroke(m.STROKE))
        }
        val tickPath = Path()
        m.addTick(tickPath, bars?.getOrNull(0) ?: 1f)
        drawPath(tickPath, look.tick, alpha = alpha)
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
        // the mark: its 66-unit box fills 620 of the 1024 tile px, centred slightly above the middle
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
