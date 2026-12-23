/*
 * The sung line of the staged player, as the reference draws it: one lyric line wrapped to at most
 * two rows, the base at 24 sp over a 32 sp line. A word grows while it is being sung (0.55 of the
 * base, eased in and out over at least 520 ms) and comes back to the base when it is done, which is
 * what the reference's `grow()` does (PosterExpressiveLyrics.kt:888-902); words of 9 and 11 letters
 * are stepped down to 0.86 and 0.74 so a long word still fits. Characters already sung take the full
 * ink, the rest 45 %.
 *
 * Where the word timings come from: the line's own pieces when the source is word-synced, and
 * otherwise the line's span split between the words by their letter count, the same interpolation
 * the timeline uses for `filledChars`.
 *
 * The slab is the current line only. A source without timings stands still on its first line, and a
 * song with no lyrics at all says so instead of leaving a gap that reads as a broken layout.
 */
package com.nocturne.music.ui.player.staged

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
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

/** The base size and line of the sung line, measured on the reference. */
private const val LINE_SP = 24f
private const val LINE_HEIGHT_SP = 32f

/** How much a word grows while it is being sung, and the floor of its ease. */
private const val POP = 0.55f
private const val GROW_MS = 520f
private const val GROW_SHARE = 0.75f

/** Words this long are stepped down so they fit the column. */
private const val LONG_WORD = 9
private const val LONGEST_WORD = 11
private const val LONG_SCALE = 0.86f
private const val LONGEST_SCALE = 0.74f

/** The part of the line that is not sung yet. */
private const val UNSUNG_ALPHA = 0.45f

/** What a source with no lyrics leaves on screen: one short line, not a hole. */
private const val MISSING_ALPHA = 0.45f

/** The static step-down of one word, by its length. */
private fun stagedWordScale(word: String): Float =
    when {
        word.length >= LONGEST_WORD -> LONGEST_SCALE
        word.length >= LONG_WORD -> LONG_SCALE
        else -> 1f
    }

private fun smootherstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * t * (t * (t * 6f - 15f) + 10f)
}

/** How far [word] is into its own performance at [t]: 0 before and after, 1 while it is sung. */
private fun grow(startMs: Long, endMs: Long, t: Long): Float {
    if (startMs <= 0L || endMs <= startMs) return 0f
    val span = maxOf(GROW_MS, (endMs - startMs) * GROW_SHARE)
    val up = smootherstep((t - startMs) / span)
    val down = smootherstep((t - endMs) / span)
    return (up - down).coerceIn(0f, 1f)
}

/**
 * Start and end of every word in [words], two entries each. The line's own pieces win; without
 * them the line's span is split by letter count, the way the timeline interpolates its fill.
 */
private fun wordTimes(line: LyricLine, timeline: LyricsTimeline, index: Int, words: List<String>): LongArray {
    val n = words.size
    val out = LongArray(n * 2)
    val starts = IntArray(n)
    run {
        var pos = 0
        words.forEachIndexed { i, w ->
            starts[i] = pos
            pos += w.length + 1
        }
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
    val sweep = timeline.sweepEnd.getOrElse(index) { -1L }
    val t1 = if (sweep > t0) sweep else timeline.singleLineEnd(index).coerceAtLeast(t0)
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
 * The sung line of the column: the current line, its words growing as they are sung.
 * [maxLines] is the reference's two rows in landscape and three where the band is taller.
 */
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
            // a found source with no visible line is nothing to draw: `isEmpty` is the doc's own answer
            ?.takeIf { it.songId == item.mediaId && !it.doc.isEmpty }

    if (lyrics == null) {
        val text =
            when (state) {
                LyricsState.Offline -> stringResource(R.string.lyrics_offline)
                LyricsState.NotFound -> stringResource(R.string.lyrics_not_found)
                LyricsState.Loading -> null
                is LyricsState.Ready -> stringResource(R.string.lyrics_not_found)
            }
        Box(modifier, contentAlignment = Alignment.CenterStart) {
            if (text != null) {
                Text(
                    text,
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
    // A source without timings never moves: its first visible line stands still. A timed one
    // follows the clock, and falls back to the first sung line before the first stamp.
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
    val scales = remember(text) { FloatArray(words.size) { stagedWordScale(words[it]) } }
    val times =
        remember(text, line, timeline) {
            if (line >= 0 && lyrics.synced) wordTimes(timeline.lines[line], timeline, line, words) else LongArray(0)
        }
    // the ticker publishes a time every frame the line is on screen, and the word sizes follow it
    val now = if (times.isNotEmpty()) ticker.time else 0L
    val filled = if (line >= 0 && lyrics.synced) timeline.filledChars(line, ticker.time).toInt() else 0
    val drawn = stagedLine(text, words, scales, times, now, filled, ink)

    val family = Au.type.playerHeadline.fontFamily
    val style =
        remember(family) {
            TextStyle(
                fontFamily = family,
                fontSize = LINE_SP.sp,
                lineHeight = LINE_HEIGHT_SP.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.sp,
            )
        }
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        Text(
            drawn,
            style = style,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenLyrics,
                ),
        )
    }
}

/** The line with each word's size at [t] and each character split where the singing has reached. */
private fun stagedLine(
    text: String,
    words: List<String>,
    scales: FloatArray,
    times: LongArray,
    t: Long,
    filled: Int,
    ink: Color,
): AnnotatedString {
    val sungEnd = filled.coerceIn(0, text.length)
    return buildAnnotatedString {
        var pos = 0
        words.forEachIndexed { i, word ->
            val start = pos
            val end = start + word.length
            val sung = (start until end).count { it < sungEnd }
            val g = if (times.size >= (i + 1) * 2) grow(times[i * 2], times[i * 2 + 1], t) else 0f
            val size = (LINE_SP * scales[i] * (1f + POP * g)).sp
            withStyle(SpanStyle(fontSize = size)) {
                if (sung > 0) withStyle(SpanStyle(color = ink)) { append(word.take(sung)) }
                if (sung < word.length) {
                    withStyle(SpanStyle(color = ink.copy(alpha = UNSUNG_ALPHA))) { append(word.drop(sung)) }
                }
            }
            pos = end
            if (i != words.lastIndex) {
                append(" ")
                pos += 1
            }
        }
    }
}
