/*
 * The sung line of the staged player, drawn the way the reference draws it (PosterExpressiveLyrics.kt):
 * every word is its own cell, measured once, placed by hand on the row's baseline, and drawn exactly
 * once. A word that is being sung is the same cell at a larger scale — there is no second copy of the
 * line underneath, so a lyric cannot appear twice whatever the font metrics do.
 *
 * Reference mechanics copied here (PEL:838-874, :1060-1074):
 *  - cells are measured per word with the fitted style;
 *  - a row's baseline is the tallest cell's baseline, and every word sits on it;
 *  - the pen advances by the *scaled* width plus one space, so a growing word pushes its neighbours
 *    instead of overlapping them;
 *  - the scale is 1 + 0.55 * grow(t), where grow rises as the word starts (60 ms early, 90-180 ms ramp)
 *    and falls once the word has been sung.
 *
 * Where the word times come from: the line's own pieces when the source is word-synced, otherwise the
 * line's real span (until the next line starts) split between the words by letter count.
 *
 * A source without timings stands still on its first line; a song with no lyrics says so instead of
 * leaving a gap. The base size is fitted through 24 / 22 / 20 / 18 / 17 / 16 sp until the line fits the
 * rows the band allows, so a long line shrinks instead of being cut mid-word.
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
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

/** How much a sung word grows, the ramp it eases with, and how early it may start. */
private const val POP = 0.55f
private const val RAMP_MIN_MS = 90f
private const val RAMP_MAX_MS = 180f
private const val RAMP_SHARE = 0.30f
private const val LEAD_MS = 60L

/** The part of the line that is not sung yet. */
private const val UNSUNG_ALPHA = 0.45f

/** What a source with no lyrics leaves on screen. */
private const val MISSING_ALPHA = 0.45f

/** One word's own layout, measured once with the fitted style. */
private class WordCell(val layout: TextLayoutResult) {
    val width: Float = layout.size.width.toFloat()
    val baseline: Float = layout.firstBaseline
    val height: Float = layout.size.height.toFloat()
}

/** One word placed on a row: where its pen starts and which row it belongs to. */
private class Placed(val cell: WordCell, val x: Float, val row: Int)

/** A wrapped line: the words, and the baseline of every row. */
private class LineLayout(val places: List<Placed>, val baselines: FloatArray, val rows: Int, val space: Float)

private fun smootherstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * t * (t * (t * 6f - 15f) + 10f)
}

/** How far a word is into its own performance at [t]: 0 before and after, 1 while it is sung. */
private fun grow(startMs: Long, endMs: Long, t: Long): Float {
    if (startMs <= 0L || endMs <= startMs) return 0f
    val ramp = ((endMs - startMs) * RAMP_SHARE).coerceIn(RAMP_MIN_MS, RAMP_MAX_MS)
    val up = smootherstep((t - (startMs - LEAD_MS)) / ramp)
    val down = smootherstep((t - endMs) / ramp)
    return (up - down).coerceIn(0f, 1f)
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
    // the line ends where the next one starts: the real duration, not a reading-time estimate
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

/** The bubbles the fitted style is measured with. */
private fun styleAt(size: Float, family: FontFamily?): TextStyle =
    TextStyle(
        fontFamily = family,
        fontSize = size.sp,
        lineHeight = (size * LINE_RATIO).sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.sp,
    )

private fun measureCells(measurer: TextMeasurer, words: List<String>, style: TextStyle): List<WordCell> =
    words.map { measurer.measure(AnnotatedString(it), style, maxLines = 1, softWrap = false, constraints = Constraints()) }
        .map { WordCell(it) }

/** Greedy word wrap with the pen advancing by each word's own width; returns the rows and baselines. */
private fun wrap(cells: List<WordCell>, space: Float, maxWidth: Float): LineLayout {
    val places = ArrayList<Placed>(cells.size)
    val baselines = ArrayList<Float>(2)
    var x = 0f
    var row = 0
    var rowBaseline = 0f
    for (cell in cells) {
        if (x > 0f && x + cell.width > maxWidth) {
            baselines += rowBaseline
            row++
            x = 0f
            rowBaseline = 0f
        }
        places += Placed(cell, x, row)
        if (cell.baseline > rowBaseline) rowBaseline = cell.baseline
        x += cell.width + space
    }
    baselines += rowBaseline
    return LineLayout(places, baselines.toFloatArray(), row + 1, space)
}

/** The biggest size whose wrapped line stays inside [maxLines]. */
private fun fitCells(
    measurer: TextMeasurer,
    words: List<String>,
    family: FontFamily?,
    maxLines: Int,
    maxWidth: Float,
): Pair<LineLayout, TextStyle> {
    var last: Pair<LineLayout, TextStyle>? = null
    for (size in BASE_SIZES) {
        val style = styleAt(size, family)
        val space = measurer.measure(AnnotatedString(" "), style, maxLines = 1, softWrap = false, constraints = Constraints()).size.width.toFloat()
        val layout = wrap(measureCells(measurer, words, style), space, maxWidth)
        last = layout to style
        if (layout.rows <= maxLines) return layout to style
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
    val now = if (times.isNotEmpty()) ticker.time else 0L

    val measurer = rememberTextMeasurer(cacheSize = 8)
    val density = LocalDensity.current
    val family = Au.type.playerHeadline.fontFamily
    BoxWithConstraints(modifier) {
        val widthPx = with(density) { maxWidth.roundToPx() }
        val fitted =
            remember(text, family, maxLines, widthPx) {
                fitCells(measurer, words, family, maxLines, widthPx.toFloat())
            }
        val layout = fitted.first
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
            layout.places.forEachIndexed { i, place ->
                val cell = place.cell
                val timed = times.size >= (i + 1) * 2
                val startMs = if (timed) times[i * 2] else 0L
                val endMs = if (timed) times[i * 2 + 1] else 0L
                val k = 1f + POP * grow(startMs, endMs, now)
                // sung words take the full ink; a word without a stamp is never dimmed
                val colour = if (!timed || (endMs > 0L && now >= endMs)) ink else ink.copy(alpha = UNSUNG_ALPHA)
                val baseline = layout.baselines[place.row.coerceAtMost(layout.baselines.lastIndex)]
                // the word is drawn once, centred on the space it now takes, so a growing word pushes
                // its neighbours instead of being painted over them
                val drawnWidth = cell.width * k
                val topLeft = Offset(place.x + (drawnWidth - cell.width) / 2f, baseline - cell.baseline)
                if (k > 1.001f) {
                    scale(k, k, pivot = Offset(place.x + drawnWidth / 2f, baseline)) {
                        drawText(cell.layout, color = colour, topLeft = topLeft)
                    }
                } else {
                    drawText(cell.layout, color = colour, topLeft = Offset(place.x, baseline - cell.baseline))
                }
            }
        }
    }
}
