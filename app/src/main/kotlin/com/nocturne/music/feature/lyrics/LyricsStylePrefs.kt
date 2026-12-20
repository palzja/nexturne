package com.nocturne.music.feature.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nocturne.engine.lyrics.LyricLine
import com.nocturne.engine.lyrics.LyricsTimeline
import com.nocturne.music.core.settings.Pref
import com.nocturne.music.graph
import kotlin.math.PI
import kotlin.math.sin

/**
 * How the lyrics view animates ("Tampilan lirik" > "Gaya animasi lirik"). The karaoke sweep runs in every style and a
 * style never changes whether the text can be read: it only changes how the sweep edge, the sung line and the words at
 * that edge move. [PLAIN] is the behaviour of the view before this setting, so an untouched setting changes nothing.
 */
enum class LyricsStyle(
    /** How far the sung line rises into place, in dp; 0 = the rows do not move. */
    val riseDp: Float,
    /** How far a word being sung is lifted out of its line, in dp; 0 = the line stays flat. */
    val liftDp: Float,
    /** Height of the wave the words of the sung line ride, in dp; 0 = no wave. */
    val waveDp: Float,
    /** A soft halo of ink off the sung part, following the sweep edge. */
    val glow: Boolean,
) {
    /** Today's behaviour: the sung line lights up word by word and the rows around it step back in depth. */
    PLAIN(0f, 0f, 0f, false),

    /** The sung line rises into place and a halo of its own ink follows the sweep edge until the line is sung. */
    RISE(9f, 0f, 0f, true),

    /** Every word is lifted out of its line while it is sung, then settles back as the next one starts. */
    LIFT(0f, 6f, 0f, false),

    /** The words of the sung line ride a slow wave that travels along it. */
    WAVE(0f, 0f, 3.2f, false),
}

/** The lyrics animation style. The key is permanent (a restore writes it, see RestorableSettings). */
object LyricsStylePrefs {
    /**
     * Stored by name. A name this build does not know (a style of a newer build) reads as [LyricsStyle.PLAIN], the
     * behaviour of the view before the setting existed.
     */
    val Style = Pref.enum("lyrics_style", LyricsStyle.PLAIN)
}

/** The one read of the lyrics style. The body, the lock screen, the player panel and the picker all go through it. */
@Composable
internal fun rememberLyricsStyle(): LyricsStyle {
    val prefs = LocalContext.current.graph.prefs
    return prefs.state(LyricsStylePrefs.Style).value
}

/**
 * The px sizes of one style, worked out once when a view is built, so that a frame reads no dp and allocates nothing.
 * [glowShadow] is null for a style without a halo and when the phone cannot afford the blur behind it.
 */
internal class LyricsStylePx(
    /** How far the sung line rises, px (>= 0). */
    val rise: Float,
    /** How far a sung word is lifted, px (>= 0). */
    val lift: Float,
    /** Height of the word wave, px (>= 0). */
    val wave: Float,
    /** The halo's shadow, or null. */
    val glowShadow: Shadow?,
    /** Alpha of the halo pass over the sung part. */
    val glowAlpha: Float,
) {
    companion object {
        val NONE = LyricsStylePx(0f, 0f, 0f, null, 0f)
    }
}

/** The halo's blur radius (dp) and the share of the ink it is drawn at. */
private const val GLOW_RADIUS_DP = 7f
private const val GLOW_ALPHA = 0.5f

/**
 * The px sizes of this style; [glow] false (no blur on this phone, or the animations are off) drops the halo, which is
 * the only part of a style that costs an extra blurred text pass.
 */
internal fun LyricsStyle.px(density: Density, glow: Boolean, ink: Color): LyricsStylePx {
    if (this == LyricsStyle.PLAIN) return LyricsStylePx.NONE
    return with(density) {
        val halo = if (glow && this@px.glow) Shadow(ink, Offset.Zero, GLOW_RADIUS_DP.dp.toPx()) else null
        LyricsStylePx(rise = riseDp.dp.toPx(), lift = liftDp.dp.toPx(), wave = waveDp.dp.toPx(), glowShadow = halo, glowAlpha = if (halo != null) GLOW_ALPHA else 0f)
    }
}

/** Smoothstep of [x]: 0 below 0, 1 above 1, an S curve between. */
internal fun smoothStep(x: Float): Float {
    val c = x.coerceIn(0f, 1f)
    return c * c * (3f - 2f * c)
}

/**
 * How far (px) the line that runs from [startMs] to [endMs] is lifted at [t] (the RISE style): up over 360 ms as it
 * starts, back down over 260 ms after it ends, so the new line rises into place while the one before it settles. A line
 * that has not started and a line sung long ago are both flat, so only the line being sung is off the page.
 */
internal fun riseOf(t: Long, startMs: Long, endMs: Long, risePx: Float): Float {
    if (risePx <= 0f || startMs < 0) return 0f
    val up = smoothStep((t - startMs) / 360f)
    if (up <= 0f) return 0f
    val down = smoothStep((t - endMs) / 260f)
    return risePx * up * (1f - down)
}

/** One word of a line with its own time, for the per-word styles: characters [start, end) of the line's text. */
internal class StyleWord(val start: Int, val end: Int, val startMs: Long, val endMs: Long)

/** The words of one line with their times, built at measure time (never in a frame). */
internal class StyleWords(val items: Array<StyleWord>) {
    val empty: Boolean get() = items.isEmpty()
}

private val wordPattern = Regex("\\S+")

/**
 * The words of [line] shown as [text] with their times, or null when the line has nothing to say: unsynced, blank, or
 * a shown text that is not the original (a romanized or translated line has no word times of its own). Word timing
 * comes from the line's pieces; a line-timed line spreads its own span by word length (+1 per word), as the letter
 * plan of LyricsLetters does.
 */
internal fun styleWordsOf(line: LyricLine, text: String, timeline: LyricsTimeline, index: Int): StyleWords? {
    if (text != line.text || line.startMs < 0 || text.isBlank()) return null
    val out = ArrayList<StyleWord>()
    if (line.hasPieces) {
        for (p in line.pieces) {
            var s = p.charStart.coerceIn(0, text.length)
            var e = p.charEnd.coerceIn(s, text.length)
            while (s < e && text[s].isWhitespace()) s++
            while (e > s && text[e - 1].isWhitespace()) e--
            if (e > s) out += StyleWord(s, e, p.startMs, p.endMs)
        }
    } else {
        val end = timeline.sweepEnd.getOrElse(index) { line.startMs + 4000 }.takeIf { it > line.startMs } ?: (line.startMs + 4000)
        val span = end - line.startMs
        val tokens = wordPattern.findAll(text).toList()
        val weight = tokens.sumOf { it.value.length + 1 }.coerceAtLeast(1)
        var acc = 0
        for (m in tokens) {
            val s = line.startMs + span * acc / weight
            acc += m.value.length + 1
            val e = line.startMs + span * acc / weight
            out += StyleWord(m.range.first, m.range.last + 1, s, e)
        }
    }
    return if (out.isEmpty()) null else StyleWords(out.toTypedArray())
}

/**
 * How far (px) word [word] is above its line at [t] for this style: a word being sung is lifted for [LyricsStyle.LIFT],
 * every word rides the travelling wave of [LyricsStyle.WAVE], and the other styles keep the line flat. Pure: the
 * answer comes from the lyrics clock the view already has.
 */
internal fun styleWordOffset(style: LyricsStyle, px: LyricsStylePx, word: StyleWord, index: Int, t: Long, lineStart: Long, lineEnd: Long): Float =
    when (style) {
        LyricsStyle.LIFT -> liftOf(word, t, px.lift)
        LyricsStyle.WAVE -> waveOf(index, t, lineStart, lineEnd, px.wave)
        else -> 0f
    }

/** How far (px) [word] is lifted at [t]: up over 90 ms as it starts, then down over 220 ms after it ends. */
internal fun liftOf(word: StyleWord, t: Long, liftPx: Float): Float {
    if (liftPx <= 0f) return 0f
    val up = smoothStep((t - word.startMs) / 90f)
    if (up <= 0f) return 0f
    return liftPx * up * (1f - smoothStep((t - word.endMs) / 220f))
}

/** One turn of the word wave (ms) and the phase step (radians) from one word to the next. */
private const val WAVE_PERIOD_MS = 1400L
private const val WAVE_STEP = 0.9f
private val WAVE_TAU = (2.0 * PI).toFloat()

/**
 * How far (px) word [index] rides at [t] for [LyricsStyle.WAVE]: a sine that travels along the line and turns every
 * 1.4 s, eased in and out with the line so that a line does not jump as it becomes the sung one.
 */
internal fun waveOf(index: Int, t: Long, startMs: Long, endMs: Long, wavePx: Float): Float {
    if (wavePx <= 0f || startMs < 0) return 0f
    val inF = smoothStep((t - startMs) / 260f)
    if (inF <= 0f) return 0f
    val outF = 1f - smoothStep((t - endMs) / 260f)
    if (outF <= 0f) return 0f
    val phase = WAVE_TAU * ((t % WAVE_PERIOD_MS) / WAVE_PERIOD_MS.toFloat()) - index * WAVE_STEP
    return wavePx * inF * outF * sin(phase)
}

/**
 * The sweep position (px along the wrapped text) of a word plan at [t]. The body uses the same curve over the real
 * word timings ([LyricsBodyModel.along]); this is the copy the picker's sample needs, so its sample line sweeps exactly
 * as a sung line does.
 */
internal fun alongOfPlan(layout: TextLayoutResult, plan: StyleWords, t: Long, edgePx: Float, wordOffsetPx: Float): Float {
    val ws = plan.items
    if (ws.isEmpty()) return 0f
    val total = sweepLength(layout, edgePx)
    if (t <= ws[0].startMs) return 0f
    if (t >= ws[ws.size - 1].endMs) return total
    fun startX(k: Int): Float = if (k <= 0) 0f else alongOfChar(layout, ws[k].start, edgePx) + wordOffsetPx
    fun endX(k: Int): Float = if (k >= ws.size - 1) total else alongOfChar(layout, ws[k].end, edgePx) + wordOffsetPx
    for (k in ws.indices) {
        val w = ws[k]
        if (t < w.startMs) {
            if (k == 0) return 0f
            val prevEnd = ws[k - 1].endMs
            val f = ((t - prevEnd).toFloat() / (w.startMs - prevEnd).coerceAtLeast(1)).coerceIn(0f, 1f)
            val a = endX(k - 1)
            return (a + (startX(k) - a) * f).coerceIn(0f, total)
        }
        if (t < w.endMs) {
            val f = ((t - w.startMs).toFloat() / (w.endMs - w.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
            val a = startX(k)
            return (a + (endX(k) - a) * f).coerceIn(0f, total)
        }
    }
    return total
}
