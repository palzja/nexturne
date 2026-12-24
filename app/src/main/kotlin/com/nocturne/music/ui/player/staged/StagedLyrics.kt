/*
 * The sung line of the staged player, drawn the way the reference draws it: word by word, each word
 * drawn **once**, and the word under the playhead is the same cell at a larger scale.
 *
 * Positions are not invented here: the line is laid out once by the text engine at a size fitted to the
 * band, and each word is drawn at the place that layout gives it - its own box for the x range, its
 * row's baseline for the y. Only the word itself is drawn again when it grows, so a second copy of a
 * lyric is impossible: nothing draws the line as a whole.
 *
 * Everything that moves is driven by one number: the singing head, in characters, read from the timeline's
 * `filledChars` - the same sweep the small strip fills with, so the line cannot drift from it. A sung word
 * rises 7% of its size and stays up; the head carries a small travelling wave (3.5% zoom, 2.5% lift); the
 * word under the head is wiped from full ink to dim across one letter's width; and a glow trails 2.5
 * characters behind the head. Those are the reference's own numbers (PosterExpressiveLyrics.kt:1744-1754).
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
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
import com.nocturne.music.R
import com.nocturne.music.feature.lyrics.LyricsRepository
import com.nocturne.music.feature.lyrics.LyricsState
import com.nocturne.music.feature.lyrics.rememberLyricsTicker
import com.nocturne.music.graph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.theme.Au
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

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

/** The reference's motion: a sung word rises and stays up, the head carries a wave, the glow trails behind. */
private const val RISE_SHARE = 0.07f
private const val WAVE_ZOOM = 0.035f
private const val WAVE_LIFT = 0.025f
private const val WAVE_LEAD = 1.6f
private const val WAVE_SPAN = 3.2f
private const val GLOW_ALPHA = 0.6f
private const val GLOW_SOFTNESS = 0.13f
private const val GLOW_REST = 0.3f
private const val GLOW_TRAIL_CHARS = 2.5f
private const val GLOW_CUTOFF = 0.04f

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

/** The line as one paragraph, used only to find where each word sits and where the rows break. */
private fun fitLine(
    measurer: TextMeasurer,
    words: List<String>,
    scales: FloatArray,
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
        // the one word that grows needs its extra width reserved here, or the row it sits in would run
        // past the band once it is sung
        val grown = scales.indexOfFirst { it > 1f }
        val extra =
            if (grown >= 0) {
                val alone = measurer.measure(AnnotatedString(words[grown]), style, maxLines = 1, softWrap = false, constraints = Constraints())
                alone.size.width * (scales[grown] - 1f)
            } else {
                0f
            }
        val result =
            measurer.measure(
                text,
                style,
                overflow = TextOverflow.Clip,
                maxLines = Int.MAX_VALUE,
                constraints = Constraints(maxWidth = (widthPx - extra).roundToInt().coerceAtLeast(1)),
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

    // the baked emphasis of every word, computed once per line
    val scales = remember(words) { FloatArray(words.size) { bakedScale(words, it) } }
    // where each word starts in the line's own text, the space the timeline counts characters with
    val starts =
        remember(words) {
            val out = IntArray(words.size)
            var pos = 0
            for (i in words.indices) {
                out[i] = pos
                pos += words[i].length + 1
            }
            out
        }
    val measurer = rememberTextMeasurer(cacheSize = 8)
    val density = LocalDensity.current
    val family = Au.type.playerHeadline.fontFamily
    // a source with no timings stands still, fully lit: there is no singing head to follow
    val animated = line >= 0 && lyrics.synced
    // temporary probe: what the lyric sees against the player, to be read back from "Salin log"
    LaunchedEffect(line, timeline, animated) {
        if (!animated) return@LaunchedEffect
        while (true) {
            val pos = player.positionMs()
            val t = ticker.time
            val l = timeline.lines[line]
            android.util.Log.i(
                "NocturneLyric",
                "pos=$pos clock=$t d=${t - pos} line=$line start=${l.startMs} end=${timeline.singleLineEnd(line)} " +
                    "len=${l.text.length} head=${timeline.filledChars(line, t)} p0=${l.pieces.firstOrNull()?.startMs ?: -1} " +
                    "p1=${l.pieces.lastOrNull()?.endMs ?: -1} pieces=${l.pieces.size} sync=${lyrics.doc.kind} " +
                    "off=${lyrics.offsetMs} play=${player.isPlaying} src=${lyrics.source}",
            )
            delay(400)
        }
    }
    BoxWithConstraints(modifier) {
        val widthPx = with(density) { maxWidth.roundToPx() }
        val fitted =
            remember(text, family, maxLines, widthPx) {
                fitLine(measurer, words, scales, family, maxLines, widthPx)
            }
        val layout = fitted.first
        val style = fitted.second
        // each word measured at the line's own size, the size the line was fitted at
        val wordLayouts =
            remember(style, words) {
                words.map { w ->
                    measurer.measure(AnnotatedString(w), style, maxLines = 1, softWrap = false, constraints = Constraints())
                }
            }
        // each word's own place in the laid-out line: its box, and the row it landed on
        val cells =
            remember(layout, words) {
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
        // the space after each word, as the line laid it out
        val gaps =
            remember(cells) {
                FloatArray(words.size) { i ->
                    if (i + 1 < words.size && cells[i].second == cells[i + 1].second) {
                        (cells[i + 1].first.left - cells[i].first.right).coerceAtLeast(0f)
                    } else {
                        0f
                    }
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
            // The singing head is read here, in the draw phase: a frame redraws this canvas instead of
            // recomposing the lyric, and it is the same sweep the small strip fills with, so it cannot lag.
            val head = if (animated) timeline.filledChars(line, ticker.time) else Float.MAX_VALUE
            var row = -1
            var cursor = 0f
            words.forEachIndexed { i, word ->
                val (_, wordRow) = cells[i]
                val cell = wordLayouts[i]
                val n = word.length
                val from = starts[i].toFloat()
                val k = (head - from).coerceIn(0f, n.toFloat())
                val through = k / n
                val since = head - (from + n)
                val rise = smootherstep(through / 0.85f)
                val active = smootherstep(through / 0.15f) * (1f - smootherstep(since / GLOW_TRAIL_CHARS))
                val d = k - n / 2f
                val wave = smootherstep((d + WAVE_LEAD) / WAVE_LEAD) * (1f - smootherstep(d / WAVE_SPAN)) * active
                // the emphasised word is large while it is being sung and is released once the head has
                // moved on: a word that stayed 1.55x for the rest of the line read as stuck
                val baked = scales[i]
                val held = rise * (1f - smootherstep(since / GLOW_TRAIL_CHARS))
                val s = if (baked > 1f) 1f + (baked - 1f) * held else baked
                val width = cell.size.width.toFloat()
                val drawn = width * s
                val sizePx = cell.layoutInput.style.fontSize.toPx()
                val lift = (rise * RISE_SHARE + wave * WAVE_LIFT) * sizePx
                // the row is laid out again from its own left edge as words grow, so a growing word pushes
                // its neighbours instead of sitting on top of them
                if (wordRow != row) {
                    row = wordRow
                    cursor = layout.getLineLeft(wordRow)
                }
                val x = cursor
                cursor += drawn + gaps[i]
                val baseline = layout.getLineBaseline(wordRow)
                val topLeft = Offset(x, baseline - cell.getLineBaseline(0) - lift)
                val dim = ink.copy(alpha = UNSUNG_ALPHA)
                val soft = (width / n) * 1.15f
                val front = width * through + soft * through
                val trail = if (since <= 0f) 1f else 1f - smootherstep(since / GLOW_TRAIL_CHARS)
                val glow = if (head <= from) 0f else (active * (GLOW_REST + (1f - GLOW_REST) * trail)).coerceIn(0f, 1f)
                val shadow =
                    if (glow > GLOW_CUTOFF) {
                        Shadow(ink.copy(alpha = GLOW_ALPHA * glow), Offset.Zero, sizePx * GLOW_SOFTNESS)
                    } else {
                        null
                    }
                val zoom = s * (1f + wave * WAVE_ZOOM)
                // one path for every word: switching between scaled and plain drew a one-frame pop.
                // The pivot is the word's own left edge on the row baseline: growing from the centre made
                // the big word spread left and cover the word before it.
                scale(zoom, zoom, pivot = Offset(x, baseline - lift)) {
                    when {
                        head >= from + n -> drawText(cell, color = ink, topLeft = topLeft, shadow = shadow)
                        head <= from -> drawText(cell, color = dim, topLeft = topLeft)
                        // the word being sung is wiped from full ink to dim across one letter's width
                        else ->
                            drawText(
                                cell,
                                brush = Brush.horizontalGradient(0f to ink, 1f to dim, startX = front - soft, endX = front),
                                topLeft = topLeft,
                                shadow = shadow,
                            )
                    }
                }
            }
        }
    }
}
