package com.nocturne.music.feature.lyrics

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import kotlin.math.abs

/**
 * Draws a text layout with a karaoke sweep: the unsung part in a dim ink, the sung part in full ink, with a soft edge
 * of [edgePx]. Works line by line for wrapped text and from the right for right-to-left text. Allocation free per
 * frame (one offscreen layer for the edge).
 */
class SweepPainter(private val edgePx: Float) {
    private val layerPaint = Paint()
    private val ltrEdge = Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX = 0f, endX = edgePx)
    private val rtlEdge = Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = 0f, endX = edgePx)
    private var bounds = Rect.Zero

    /** The layer bounds of one visual line: [Rect] has no setters, so a fresh one is built where it is used. */

    /** Room around the letters of a run, so a glyph that leans past its advance is not shaved (1 dp at a 14 dp edge). */
    private val runPad = edgePx / 6f

    /** Words whose heights differ by less than this share a run: below it the step is not visible, and above it is. */
    private val mergePx = edgePx / 18f

    /**
     * Draws [layout] swept to [along] px along the wrapped text (7D.5): the unsung text in [dim], the sung part in [full]
     * with the soft edge ending at the edge position; every visual line before it fully sung (the edge runs its width past
     * the end of a line, so the last letter is fully lit). Left-to-right lines.
     */
    fun DrawScope.drawAlong(layout: TextLayoutResult, along: Float, full: Color, dim: Color) {
        if (along <= 0f) {
            drawText(layout, color = dim)
            return
        }
        drawText(layout, color = dim)
        val w = layout.size.width.toFloat()
        val h = layout.size.height.toFloat()
        if (bounds.width != w + edgePx * 2 || bounds.height != h) bounds = Rect(-edgePx, 0f, w + edgePx, h)
        val canvas = drawContext.canvas
        canvas.saveLayer(bounds, layerPaint)
        var cum = 0f
        for (line in 0 until layout.lineCount) {
            val left = layout.getLineLeft(line)
            val right = layout.getLineRight(line)
            val top = layout.getLineTop(line)
            val bottom = layout.getLineBottom(line)
            val len = right - left + edgePx
            if (along >= cum + len) {
                clipRect(left = -edgePx, top = top, right = w + edgePx, bottom = bottom) { drawText(layout, color = full) }
                cum += len
                continue
            }
            val x = left + (along - cum)
            clipRect(left = -edgePx, top = top, right = x, bottom = bottom) { drawText(layout, color = full) }
            translate(left = x - edgePx, top = top) { drawRect(ltrEdge, size = Size(edgePx, bottom - top), blendMode = BlendMode.DstOut) }
            break
        }
        canvas.restore()
    }

    /** [filled] is the sung part in characters of the layout's text (fractional). */
    fun DrawScope.drawSwept(layout: TextLayoutResult, filled: Float, full: Color, dim: Color, hardEdge: Boolean = false) {
        val len = layout.layoutInput.text.length
        if (filled <= 0f || len == 0) {
            drawText(layout, color = dim)
            return
        }
        if (filled >= len) {
            drawText(layout, color = full)
            return
        }
        drawText(layout, color = dim)
        val w = layout.size.width.toFloat()
        val h = layout.size.height.toFloat()
        if (bounds.width != w + edgePx * 2 || bounds.height != h) bounds = Rect(-edgePx, 0f, w + edgePx, h)
        val canvas = drawContext.canvas
        canvas.saveLayer(bounds, layerPaint)
        for (line in 0 until layout.lineCount) {
            val start = layout.getLineStart(line)
            if (filled <= start) break
            val end = layout.getLineEnd(line, visibleEnd = true)
            val top = layout.getLineTop(line)
            val bottom = layout.getLineBottom(line)
            val left = layout.getLineLeft(line)
            val right = layout.getLineRight(line)
            val rtl = layout.getParagraphDirection(start) == ResolvedTextDirection.Rtl
            val whole = filled >= end
            val x =
                if (whole) {
                    if (rtl) left else right
                } else {
                    val ci = filled.toInt().coerceIn(start, end)
                    val frac = filled - ci
                    val x0 = layout.getHorizontalPosition(ci, usePrimaryDirection = true)
                    val x1 = if (ci + 1 >= end) (if (rtl) left else right) else layout.getHorizontalPosition(ci + 1, usePrimaryDirection = true)
                    x0 + (x1 - x0) * frac
                }
            // the soft edge: full ink at x - edge fading to nothing at the edge position x
            val soft = !(hardEdge || whole)
            if (!rtl) {
                clipRect(left = -edgePx, top = top, right = x, bottom = bottom) { drawText(layout, color = full) }
                if (soft) translate(left = x - edgePx, top = top) { drawRect(ltrEdge, size = Size(edgePx, bottom - top), blendMode = BlendMode.DstOut) }
            } else {
                clipRect(left = x, top = top, right = w + edgePx, bottom = bottom) { drawText(layout, color = full) }
                if (soft) translate(left = x, top = top) { drawRect(rtlEdge, size = Size(edgePx, bottom - top), blendMode = BlendMode.DstOut) }
            }
        }
        canvas.restore()
    }

    /**
     * The [LyricsStyle.RISE] style: [drawAlong] and then a soft halo of [glowShadow] over the sung part. The halo is one
     * blurred text pass per visual line, clipped to what has been sung, so it never runs ahead of the singing and an
     * unsung word stays flat and dim. The shadow and its radius are made once with the style, so a frame allocates
     * nothing and draws no layer of its own.
     */
    fun DrawScope.drawAlongGlowing(layout: TextLayoutResult, along: Float, full: Color, dim: Color, glowShadow: Shadow, glowAlpha: Float) {
        drawAlong(layout, along, full, dim)
        if (along <= 0f) return
        var cum = 0f
        for (line in 0 until layout.lineCount) {
            val left = layout.getLineLeft(line)
            val right = layout.getLineRight(line)
            val len = right - left + edgePx
            val x = if (along >= cum + len) right else left + (along - cum)
            cum += len
            if (x <= left) continue
            clipRect(left = -edgePx, top = layout.getLineTop(line), right = x, bottom = layout.getLineBottom(line)) {
                drawText(layout, color = full, alpha = glowAlpha, shadow = glowShadow)
            }
        }
    }

    /**
     * The [LyricsStyle.LIFT] and [LyricsStyle.WAVE] styles: the sweep of [drawAlong], with every word of the line drawn
     * at its own height ([styleWordOffset]): the dim ink under, the sung ink over, the same 14 dp soft edge at the
     * sweep position. Words at the same height are clipped together, so a line with nothing off the floor is still two
     * draws and a line with one word lifted is six. [words] holds the times of the line's words and costs nothing per
     * frame; [t] is the lyrics clock the view already has.
     *
     * A right-to-left or Indic line is left to the word plan of [drawWords] (which already lights word by word), so the
     * per-word split of the body is never replaced here.
     */
    internal fun DrawScope.drawWordStaggered(
        layout: TextLayoutResult,
        along: Float,
        words: StyleWords,
        style: LyricsStyle,
        t: Long,
        px: LyricsStylePx,
        lineStart: Long,
        lineEnd: Long,
        full: Color,
        dim: Color,
    ) {
        if (along <= 0f) {
            drawText(layout, color = dim)
            return
        }
        if (layout.lineCount == 0 || layout.getParagraphDirection(layout.getLineStart(0)) == ResolvedTextDirection.Rtl) {
            drawAlong(layout, along, full, dim)
            return
        }
        val w = layout.size.width.toFloat()
        val h = layout.size.height.toFloat()
        if (bounds.width != w + edgePx * 2 || bounds.height != h) bounds = Rect(-edgePx, 0f, w + edgePx, h)
        val canvas = drawContext.canvas
        // room for a lifted word above its line; the band opens upwards by exactly that much and no more
        val up = maxOf(px.lift, px.wave) + edgePx
        var cum = 0f
        for (line in 0 until layout.lineCount) {
            val left = layout.getLineLeft(line)
            val right = layout.getLineRight(line)
            val top = layout.getLineTop(line)
            val bottom = layout.getLineBottom(line)
            val len = right - left + edgePx
            val whole = along >= cum + len
            val x = if (whole) right else left + (along - cum)
            cum += len
            drawRuns(layout, words, style, t, px, line, lineStart, lineEnd, x, full, dim, lit = false)
            if (x <= left) continue
            // one small Rect per lit visual line - at most two are ever visible - because Compose's Rect has no setters
            canvas.saveLayer(Rect(-edgePx, top - up, right + edgePx, bottom), layerPaint)
            drawRuns(layout, words, style, t, px, line, lineStart, lineEnd, x, full, dim, lit = true)
            if (!whole) {
                translate(left = x - edgePx, top = top) { drawRect(ltrEdge, size = Size(edgePx, bottom - top), blendMode = BlendMode.DstOut) }
            }
            canvas.restore()
        }
    }

    /**
     * Draws one visual line of [layout] in runs of words that share a height: [lit] false is the unsung ink of the whole
     * line, [lit] true the sung ink, cut at the sweep position [x]. A run is clipped to its own band and its words are
     * drawn shifted up by the run's height, so nothing outside the run moves and the space between two words carries no
     * glyphs to be duplicated.
     */
    @Suppress("LongParameterList")
    private fun DrawScope.drawRuns(
        layout: TextLayoutResult,
        words: StyleWords,
        style: LyricsStyle,
        t: Long,
        px: LyricsStylePx,
        line: Int,
        lineStart: Long,
        lineEnd: Long,
        x: Float,
        full: Color,
        dim: Color,
        lit: Boolean,
    ) {
        val from = layout.getLineStart(line)
        val to = layout.getLineEnd(line, visibleEnd = true)
        val top = layout.getLineTop(line)
        val bottom = layout.getLineBottom(line)
        var runLeft = Float.NaN
        var runRight = 0f
        var runDy = 0f
        var covered = from
        for (k in words.items.indices) {
            val word = words.items[k]
            val a0 = maxOf(word.start, from)
            val b0 = minOf(word.end, to)
            if (a0 >= b0) continue
            val dy = styleWordOffset(style, px, word, k, t, lineStart, lineEnd)
            val a = layout.getHorizontalPosition(a0, usePrimaryDirection = true) - runPad
            val b = layout.getHorizontalPosition(b0, usePrimaryDirection = true) + runPad
            if (b <= a) continue
            if (!runLeft.isNaN() && abs(dy - runDy) < mergePx) {
                runRight = b
            } else {
                if (!runLeft.isNaN()) drawRun(layout, runLeft, runRight, runDy, top, bottom, x, full, dim, lit)
                runLeft = a
                runRight = b
                runDy = dy
            }
            if (b0 > covered) covered = b0
        }
        if (!runLeft.isNaN()) drawRun(layout, runLeft, runRight, runDy, top, bottom, x, full, dim, lit)
        // a mark the word plan does not carry (the end of a line wrapped between two words) stays flat
        if (covered < to) {
            val a = layout.getHorizontalPosition(covered, usePrimaryDirection = true) - runPad
            val b = layout.getLineRight(line) + runPad
            if (b > a) drawRun(layout, a, b, 0f, top, bottom, x, full, dim, lit)
        }
    }

    /** One run of words at [dy] px above its line: the ink up to [x] when [lit], the whole run otherwise. */
    @Suppress("LongParameterList")
    private fun DrawScope.drawRun(
        layout: TextLayoutResult,
        left: Float,
        right: Float,
        dy: Float,
        top: Float,
        bottom: Float,
        x: Float,
        full: Color,
        dim: Color,
        lit: Boolean,
    ) {
        // a run the sung ink covers whole, edge of the soft sweep included, needs no unsung copy under it
        if (!lit && right <= x - edgePx && full.alpha >= 1f) return
        val end = if (lit) minOf(right, x) else right
        if (end <= left) return
        clipRect(left = left, top = top - dy, right = end, bottom = bottom) {
            translate(top = -dy) { drawText(layout, color = if (lit) full else dim) }
        }
    }
}

/**
 * The one renderer of a sung line: the sweep of [layout] up to [along] in [style]. [LyricsStyle.PLAIN] is exactly the
 * sweep the view drew before the setting existed. A line whose word plan is missing (a shown text that is not the
 * original, an unsynced line) and a line the body draws word by word (right to left, Indic, held syllables) fall back
 * to it, so no style can take the word-by-word lighting away.
 */
@Suppress("LongParameterList")
internal fun DrawScope.drawSungLine(
    painter: SweepPainter,
    layout: TextLayoutResult,
    words: StyleWords?,
    t: Long,
    along: Float,
    style: LyricsStyle,
    px: LyricsStylePx,
    lineStart: Long,
    lineEnd: Long,
    full: Color,
    dim: Color,
) {
    val glow = px.glowShadow
    when {
        style == LyricsStyle.RISE && glow != null -> with(painter) { drawAlongGlowing(layout, along, full, dim, glow, px.glowAlpha) }
        style == LyricsStyle.RISE -> with(painter) { drawAlong(layout, along, full, dim) }
        words != null && !words.empty && style != LyricsStyle.PLAIN ->
            with(painter) { drawWordStaggered(layout, along, words, style, t, px, lineStart, lineEnd, full, dim) }
        else -> with(painter) { drawAlong(layout, along, full, dim) }
    }
}

/** Total sweep length of [layout] in px: every visual line counts as its width plus [edgePx] (7D.5). */
internal fun sweepLength(layout: TextLayoutResult, edgePx: Float): Float {
    var sum = 0f
    for (line in 0 until layout.lineCount) sum += layout.getLineRight(line) - layout.getLineLeft(line) + edgePx
    return sum
}

/** Distance along the wrapped text (px, each visual line = width + [edgePx]) of the left edge of character [ci]. */
internal fun alongOfChar(layout: TextLayoutResult, ci: Int, edgePx: Float): Float {
    val len = layout.layoutInput.text.length
    val c = ci.coerceIn(0, len)
    val target = if (c >= len) layout.lineCount - 1 else layout.getLineForOffset(c)
    var sum = 0f
    for (line in 0 until target) sum += layout.getLineRight(line) - layout.getLineLeft(line) + edgePx
    val x = if (c >= len) layout.getLineRight(target) else layout.getHorizontalPosition(c, usePrimaryDirection = true)
    return sum + (x - layout.getLineLeft(target)).coerceAtLeast(0f)
}

/** What the phone can afford for lyrics effects (16.9: blur off on low-RAM phones, in battery saver, without animations). */
object LyricsDevice {
    fun animationsOn(context: Context): Boolean =
        try {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        } catch (_: RuntimeException) {
            true
        }

    fun lowRam(context: Context): Boolean = context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true

    fun powerSave(context: Context): Boolean = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true

    /** Blurring other lines is possible (Android 12+, enough memory, no battery saver, animations on). */
    fun canBlur(context: Context): Boolean = Build.VERSION.SDK_INT >= 31 && !lowRam(context) && !powerSave(context) && animationsOn(context) && com.nocturne.music.feature.performance.PerfMode.current.lyricBlur
}
