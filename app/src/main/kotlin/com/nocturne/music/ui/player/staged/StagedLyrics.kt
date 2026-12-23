/*
 * The sung line of the staged player, drawn the way the reference draws it: word by word, each word
 * drawn **once**, and the word under the playhead is the same cell at a larger scale.
 *
 * Positions are not invented here: the line is laid out once by the text engine at a size fitted to the
 * band, and each word is drawn at the place that layout gives it - its own box for the x range, its
 * row's baseline for the y. Only the word itself is drawn again when it grows, so a second copy of a
 * lyric is impossible: nothing draws the line as a whole.
 *
 * The scale is 1 + 0.55 x grow(t): grow rises as the word starts (60 ms early, 90-180 ms ramp) and falls
 * once the word has been sung, which is what the reference's grow() does (PosterExpressiveLyrics.kt:888).
 * A word's window comes from the line's own pieces when the source is word-synced, otherwise from the
 * line's real span (until the next line starts) split between the words by letter count.
 *
 * A source without timings stands still on its first line; a song with no lyrics says so instead of
 * leaving a gap; and the base size is fitted through 24 / 22 / 20 / 18 / 17 / 16 sp until the line fits
 * the rows the band allows, so a long line shrinks instead of being cut mid-word.
 */
package com.nocturne.music.ui.player.staged

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.engine.lyrics.LyricLine
import com.nocturne.engine.lyrics.LyricsTimeline
import com.nocturne.music.R
import com.nocturne.music.feature.lyrics.LyricsRepository
import com.nocturne.music.feature.lyrics.LyricsState
import com.nocturne.music.feature.lyrics.rememberLyricsTicker
import com.nocturne.music.graph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.theme.Au

/** The sizes the line is fitted through, biggest first; measured on the reference at 24 sp. */
private val BASE_SIZES = floatArrayOf(24f, 22f, 20f, 18f, 17f, 16f)

/** The reference's line pitch: 32 sp for a 24 sp line, and the same share below it. */
private const val LINE_RATIO = 32f / 24f

/** The reference's emphasis: one short word is baked bigger and grows into that size as it is sung. */
private const val EMPHASIS = 1.55f
private const val LONG_WORD = 9
private const val LONGEST_WORD = 11
private const val LONG_SCALE = 0.86f
private const val LONGEST_SCALE = 0.74f

/** How the growth eases, how long the little rise lasts, and when the glow fades out. */
private const val RAMP_MIN_MS = 90f
private const val RAMP_MAX_MS = 220f
private const val RAMP_SHARE = 0.35f
private const val LEAD_MS = 40L
private const val LIFT_MS = 320f
private const val LIFT_SHARE = 0.10f
private const val GLOW_MS = 420f

/** One short word (the first shortest of 3+ letters) is emphasised; long words are stepped down. */
private fun bakedScale(words: List<String>, index: Int): Float {
    val emphasised = words.withIndex().filter { it.value.length >= 3 }.minByOrNull { it.value.length }?.index ?: -1
    val w = words[index]
    return when {
        index == emphasised && words.size > 1 -> EMPHASIS
        w.length >= LONGEST_WORD -> LONGEST_SCALE
        w.length >= LONG_WORD -> LONG_SCALE
        else -> 1f
    }
}

/** The part of the line that is not sung yet. */
private const val UNSUNG_ALPHA = 0.45f

/** What a source with no lyrics leaves on screen. */
private const val MISSING_ALPHA = 0.45f

private fun smootherstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * t * (t * (t * 6f - 15f) + 10f)
}

/** How far a word is into its own performance: it rises as it is sung and stays there, as the reference does. */
private fun grow(startMs: Long, endMs: Long, t: Long): Float {
    if (startMs <= 0L || endMs <= startMs) return 0f
    val ramp = ((endMs - startMs) * RAMP_SHARE).coerceIn(RAMP_MIN_MS, RAMP_MAX_MS)
    return smootherstep((t - (startMs - LEAD_MS)) / ramp)
}

/** The little lift a word gives just as it is sung, decaying afterwards. */
private fun lift(startMs: Long, t: Long): Float =
    if (startMs <= 0L) 0f else 1f - smootherstep((t - startMs) / LIFT_MS)

/** The glow that follows the word being sung, gone shortly after it. */
private fun glow(startMs: Long, endMs: Long, t: Long): Float {
    if (startMs <= 0L) return 0f
    val inAt = smootherstep((t - (startMs - LEAD_MS)) / RAMP_MIN_MS)
    val out = smootherstep((t - maxOf(endMs, startMs + 120L)) / GLOW_MS)
    return (inAt - out).coerceIn(0f, 1f)
}

/** Start and end of every word, two entries each, from the line's pieces or from its own span. */
private fun wordTimes(line: LyricLine, timeline: LyricsTimeline, index: Int, words: List<String>): LongArray {
    val n = words.size
    val out = LongArray(n * 2)
    val starts = IntArray(n)
    var pos = 0
    for (i in 0 until n) {
        starts[i] = pos
        pos += words[i].length + 1
    }
    val pieces = line.pieces
    if (pieces.isNotEmpty()) {
        for (i in 0 until n) {
            val from = starts[i]
            val to = from + words[i].length
            var s = Long.MAX_VALUE
            var e = -1L
            for (p in pieces) {
                if (p.charEnd > from && p.charStart < to) {
                    if (p.startMs < s) s = p.startMs
                    if (p.endMs > e) e = p.endMs
                }
            }
            if (e > s) {
                out[i * 2] = s
                out[i * 2 + 1] = e
            }
        }
    }
    val t0 = line.startMs.coerceAtLeast(0L)
    val next = timeline.singleLineEnd(index).coerceAtLeast(t0)
    val sweep = timeline.sweepEnd.getOrElse(index) { -1L }
    val t1 = if (next > t0) next else sweep.coerceAtLeast(t0)
    if (t1 > t0) {
        // When a word has no stamp of its own, its window is read off the singing position the app already
        // computes (`filledChars`, the source the small strip uses) rather than split evenly by letters: an
        // even split made the last words of a line fall behind the voice.
        fun whenChar(reaches: Int): Long {
            var lo = t0
            var hi = t1
            repeat(14) {
                val mid = (lo + hi) / 2
                if (timeline.filledChars(index, mid) >= reaches.toFloat()) hi = mid else lo = mid
            }
            return hi
        }
        for (i in 0 until n) {
            if (out[i * 2 + 1] <= 0L) {
                out[i * 2] = whenChar(starts[i] + 1)
                out[i * 2 + 1] = whenChar(starts[i] + words[i].length)
            }
        }
    }
    return out
}

/** The line as one paragraph, used only to find where each word sits and where the rows break. */
private fun fitLine(
    measurer: TextMeasurer,
    words: List<String>,
    family: FontFamily?,
    maxLines: Int,
    widthPx: Int,
): Pair<TextLayoutResult, TextStyle> {
    var last: Pair<TextLayoutResult, TextStyle>? = null
    for (size in BASE_SIZES) {
        val style =
            TextStyle(
                fontFamily = family,
                fontSize = size.sp,
                lineHeight = (size * LINE_RATIO).sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.sp,
            )
        val text =
            buildAnnotatedString {
                words.forEachIndexed { i, w ->
                    withStyle(SpanStyle()) { append(w) }
                    if (i != words.lastIndex) append(" ")
                }
            }
        val result =
            measurer.measure(
                text,
                style,
                overflow = TextOverflow.Clip,
                maxLines = Int.MAX_VALUE,
                constraints = Constraints(maxWidth = widthPx.coerceAtLeast(1)),
            )
        last = result to style
        if (result.lineCount <= maxLines) return result to style
    }
    return last!!
}

@Composable
internal fun StagedLyrics(
    player: PlayerConnection,
    ink: Color,
    onOpenLyrics: () -> Unit,
    modifier: Modifier = Modifier,
    maxLines: Int = 2,
) {
    val item = player.current ?: return
    val context = LocalContext.current
    val repo = remember { LyricsRepository.get(context.graph) }
    val state by remember(item.mediaId) { repo.state(item, lookUp = true) }.collectAsState(initial = LyricsState.Loading)
    val lyrics =
        (state as? LyricsState.Ready)?.lyrics
            ?.takeIf { it.songId == item.mediaId && !it.doc.isEmpty }

    if (lyrics == null) {
        val message =
            when (state) {
                LyricsState.Offline -> stringResource(R.string.lyrics_offline)
                LyricsState.NotFound -> stringResource(R.string.lyrics_not_found)
                LyricsState.Loading -> null
                is LyricsState.Ready -> stringResource(R.string.lyrics_not_found)
            }
        Box(modifier, contentAlignment = Alignment.CenterStart) {
            if (message != null) {
                Text(
                    message,
                    style = Au.type.caption,
                    color = ink.copy(alpha = MISSING_ALPHA),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onOpenLyrics,
                    ),
                )
            }
        }
        return
    }

    val timeline = lyrics.timeline
    val ticker = rememberLyricsTicker(player, lyrics.offsetMs)
    val mains = timeline.mainLines
    val index by remember(timeline) {
        derivedStateOf {
            if (mains.isEmpty()) {
                -1
            } else {
                val t = ticker.time
                val i = timeline.singleLineAt(t, 120)
                if (i >= 0) i else timeline.latestStarted(t)
            }
        }
    }
    val line =
        when {
            !lyrics.synced -> -1
            index >= 0 -> index
            mains.isNotEmpty() -> mains.first()
            else -> -1
        }
    val text =
        if (line >= 0) {
            timeline.lines[line].text
        } else {
            lyrics.doc.lines.firstOrNull { it.text.isNotBlank() }?.text.orEmpty()
        }
    if (text.isBlank()) return

    val words = remember(text) { text.split(' ').filter { it.isNotEmpty() } }
    val times =
        remember(text, line, timeline) {
            if (line >= 0 && lyrics.synced) wordTimes(timeline.lines[line], timeline, line, words) else LongArray(0)
        }

    // the baked emphasis of every word, computed once per line
    val scales = remember(words) { FloatArray(words.size) { bakedScale(words, it) } }
    val measurer = rememberTextMeasurer(cacheSize = 8)
    val density = LocalDensity.current
    val family = Au.type.playerHeadline.fontFamily
    BoxWithConstraints(modifier) {
        val widthPx = with(density) { maxWidth.roundToPx() }
        val fitted =
            remember(text, family, maxLines, widthPx) {
                fitLine(measurer, words, family, maxLines, widthPx)
            }
        val layout = fitted.first
        val style = fitted.second
        val wordLayouts = remember(style, words) { words.map { measurer.measure(AnnotatedString(it), style, maxLines = 1, softWrap = false, constraints = Constraints()) } }
        // each word's own place in the laid-out line: its box, and the baseline of the row it landed on
        val cells =
            remember(layout, words) {
                val starts = IntArray(words.size)
                var pos = 0
                for (i in words.indices) {
                    starts[i] = pos
                    pos += words[i].length + 1
                }
                val lastChar = (layout.layoutInput.text.length - 1).coerceAtLeast(0)
                Array(words.size) { i ->
                    val from = starts[i].coerceIn(0, lastChar)
                    val to = (starts[i] + words[i].length - 1).coerceIn(0, lastChar)
                    val a = layout.getBoundingBox(from)
                    val b = layout.getBoundingBox(to)
                    val row = layout.getLineForOffset(from)
                    Rect(
                        left = minOf(a.left, b.left),
                        top = layout.getLineBaseline(row),
                        right = maxOf(a.right, b.right),
                        bottom = layout.getLineBaseline(row),
                    ) to row
                }
            }
        Canvas(
            Modifier
                .fillMaxSize()
                .padding(vertical = 2.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenLyrics,
                ),
        ) {
            // the clock is read here, in the draw phase: a frame then redraws this canvas instead of
            // recomposing the whole lyric composable, which is what stuttered and drifted behind the song
            val now = if (times.isNotEmpty()) ticker.time else 0L
            words.forEachIndexed { i, _ ->
                val (rect, row) = cells[i]
                val cell = wordLayouts[i]
                val timed = times.size >= (i + 1) * 2
                val startMs = if (timed) times[i * 2] else 0L
                val endMs = if (timed) times[i * 2 + 1] else 0L
                // the reference bakes the emphasised word large and grows it into that size while it is sung
                val baked = scales[i]
                val rest = if (baked > 1f) 1f / baked else 1f
                val k = baked * (rest + (1f - rest) * grow(startMs, endMs, now))
                // sung words take the full ink; a word with no stamp is never dimmed
                val colour = if (!timed || (endMs > 0L && now >= endMs)) ink else ink.copy(alpha = UNSUNG_ALPHA)
                val baseline = layout.getLineBaseline(row)
                val centreX = (rect.left + rect.right) / 2f
                // the word is drawn where the layout put it, and scaled about the centre of its own box on
                // the row's baseline, so the grown glyph covers that box instead of sitting beside it
                val sizePx = style.fontSize.toPx()
                val up = lift(startMs, now) * LIFT_SHARE * sizePx
                val topLeft = Offset(rect.left, baseline - cell.getLineBaseline(0) - up)
                // the reference glows the word it is singing; a shadow on the same draw is that glow
                val shine = glow(startMs, endMs, now)
                val shadow =
                    if (shine > 0.02f) {
                        androidx.compose.ui.graphics.Shadow(
                            color = colour.copy(alpha = 0.55f * shine),
                            offset = Offset.Zero,
                            blurRadius = sizePx * 0.35f,
                        )
                    } else {
                        null
                    }
                // one path for every word: switching between scaled and plain drew a one-frame pop at 1.001
                scale(k, k, pivot = Offset(centreX, baseline - up)) {
                    drawText(cell, color = colour, topLeft = topLeft, shadow = shadow)
                }
            }
        }
    }
}
