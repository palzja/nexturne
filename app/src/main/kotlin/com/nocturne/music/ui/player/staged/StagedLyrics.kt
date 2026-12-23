/*
 * The sung line of the staged player, drawn the way the reference draws it (PosterExpressiveLyrics.kt:
 * `grow()`, `sliceRisen`): the line is laid out **once** at a size that fits the band, and the word
 * under the playhead is drawn again as a clipped, scaled slice of that same layout.
 *
 * Why not a span per word: rebuilding the text with a different font size for every word means a text
 * layout every frame, which stutters on a phone and glitches when the singing is fast. Here the layout
 * is cached and only one extra `drawText` happens per frame.
 *
 * Word times come from the line's own pieces when the source is word-synced; otherwise the line's span
 * is split between the words by letter count, the interpolation `filledChars` already uses. A word
 * grows 0.55 of its size while it is sung, easing in and out over at least 520 ms.
 *
 * The base size is fitted: 24 sp, stepped down through 22 / 20 / 18 / 17 / 16 until the line fits the
 * rows the band allows, so a long line is never cut in the middle of a word.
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

/** How much a word grows while it is being sung. */
private const val POP = 0.55f

/** The part of the line that is not sung yet. */
private const val UNSUNG_ALPHA = 0.45f

/** What a source with no lyrics leaves on screen: one short line, not a hole. */
private const val MISSING_ALPHA = 0.45f

private fun smootherstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * t * (t * (t * 6f - 15f) + 10f)
}

/** How far a word is into its own performance at [t]: 0 before and after, 1 while it is sung. */
private fun grow(startMs: Long, endMs: Long, t: Long): Float {
    if (startMs <= 0L || endMs <= startMs) return 0f
    // a short word finishes its rise well inside its own duration, so the pop reads as on the beat
    val span = ((endMs - startMs) * 0.35f).coerceIn(160f, 320f)
    val up = smootherstep((t - startMs) / span)
    val down = smootherstep((t - endMs) / span)
    return (up - down).coerceIn(0f, 1f)
}

/** Start and end of every word in [words], two entries each. */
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
    // the line ends where the next one starts: the real duration, not the reading-time estimate
    val next = timeline.singleLineEnd(index).coerceAtLeast(t0)
    val sweep = timeline.sweepEnd.getOrElse(index) { -1L }
    val t1 = if (next > t0) next else sweep.coerceAtLeast(t0)
    if (t1 > t0) {
        val total = words.sumOf { it.length }.coerceAtLeast(1)
        var acc = 0
        for (i in 0 until n) {
            if (out[i * 2 + 1] <= 0L) {
                val from = t0 + (t1 - t0) * acc / total
                acc += words[i].length
                val to = t0 + (t1 - t0) * acc / total
                out[i * 2] = from
                out[i * 2 + 1] = to
            }
        }
    }
    return out
}

/**
 * The line as text: whole words already sung in full ink, the rest held back. The split follows the
 * word, not the character, so the layout only changes once per word instead of once per frame.
 */
private fun lineString(words: List<String>, sungWords: Int, ink: Color): AnnotatedString =
    buildAnnotatedString {
        words.forEachIndexed { i, word ->
            withStyle(SpanStyle(color = if (i < sungWords) ink else ink.copy(alpha = UNSUNG_ALPHA))) { append(word) }
            if (i != words.lastIndex) append(" ")
        }
    }

/** The biggest size in [BASE_SIZES] whose layout stays inside [maxLines] rows at [widthPx]. */
private fun fitLayout(
    measurer: TextMeasurer,
    words: List<String>,
    sungWords: Int,
    ink: Color,
    family: androidx.compose.ui.text.font.FontFamily?,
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
        val result =
            measurer.measure(
                lineString(words, sungWords, ink),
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
    // a source without timings stands still on its first line; a timed one follows the clock and
    // falls back to the first sung line before the first stamp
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
    val now = if (times.isNotEmpty()) ticker.time else 0L
    // the split is by whole word: one layout per word instead of one per frame
    val sungWords =
        if (times.isEmpty()) {
            0
        } else {
            (0 until words.size).count { i -> times.getOrElse(i * 2 + 1) { 0L } in 1..now }
        }

    val measurer = rememberTextMeasurer(cacheSize = 8)
    val density = LocalDensity.current
    val family = Au.type.playerHeadline.fontFamily
    BoxWithConstraints(modifier) {
        val widthPx = with(density) { maxWidth.roundToPx() }
        val layoutAndSize =
            remember(text, sungWords, ink, family, maxLines, widthPx) {
                fitLayout(measurer, words, sungWords, ink, family, maxLines, widthPx)
            }
        val layout = layoutAndSize.first
        val lineStyle = layoutAndSize.second
        val starts = remember(words) {
            IntArray(words.size).also {
                var pos = 0
                for (i in words.indices) {
                    it[i] = pos
                    pos += words[i].length + 1
                }
            }
        }
        val wordLayouts = remember(lineStyle, words) { words.map { measurer.measure(AnnotatedString(it), lineStyle) } }
        // the word rects, so the grown word can be drawn as a slice of the same layout
        val wordRects =
            remember(layout, starts) {
                Array(words.size) { i ->
                    val from = starts[i]
                    val to = (from + words[i].length - 1).coerceAtLeast(from)
                    val a = layout.getBoundingBox(from.coerceIn(0, layout.layoutInput.text.length - 1))
                    val b = layout.getBoundingBox(to.coerceIn(0, layout.layoutInput.text.length - 1))
                    Rect(
                        left = minOf(a.left, b.left),
                        top = minOf(a.top, b.top),
                        right = maxOf(a.right, b.right),
                        bottom = maxOf(a.bottom, b.bottom),
                    )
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
            drawText(layout)
            if (times.isEmpty()) return@Canvas
            for (i in words.indices) {
                val t0 = times.getOrElse(i * 2) { 0L }
                val t1 = times.getOrElse(i * 2 + 1) { 0L }
                val g = grow(t0, t1, now)
                if (g <= 0.02f) continue
                val rect = wordRects[i]
                val k = 1f + POP * g
                // The word is drawn again on its own baseline so it covers the base copy exactly instead of
                // sitting beside it: an offset copy is what read as a second lyric. Scaling about the same
                // point on the baseline keeps the glyphs planted on the line.
                val wordLayout = wordLayouts[i]
                val layoutLine = layout.getLineForOffset(starts[i].coerceIn(0, layout.layoutInput.text.length - 1))
                val baseline = layout.getLineBaseline(layoutLine)
                val pivot = Offset((rect.left + rect.right) / 2f, baseline)
                val topLeft = Offset(pivot.x - wordLayout.size.width / 2f, baseline - wordLayout.getLineBaseline(0))
                val colour = if (i < sungWords) ink else ink.copy(alpha = UNSUNG_ALPHA)
                scale(k, k, pivot = pivot) {
                    drawText(wordLayout, color = colour, topLeft = topLeft)
                }
            }
        }
    }
}
