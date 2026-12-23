/*
 * The sung line of the staged landscape column, as the reference draws it: one lyric line
 * wrapped to at most two rows, the base at 24 sp over a 32 sp line, one short word enlarged
 * to 1.55x about its own centre, words of 9 and 11 letters stepped down to 0.86 and 0.74, the
 * characters already sung in full ink and the rest at 45 %. Numbers measured off the reference
 * screenshot: base cap 45 px, enlarged cap 69 px, baseline pitch 83 px at 2.7 px/dp.
 *
 * The slab is the current line only. A source without timings shows its first line, and a song
 * with no lyrics at all says so instead of leaving a gap that reads as a broken layout.
 */
package com.nocturne.music.ui.player.staged

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/** The short word the reference enlarges, and the steps it takes long words down by. */
private const val EMPHASIS = 1.55f
private const val LONG_WORD = 9
private const val LONGEST_WORD = 11
private const val LONG_SCALE = 0.86f
private const val LONGEST_SCALE = 0.74f

/** The part of the line that is not sung yet. */
private const val UNSUNG_ALPHA = 0.45f

/** What a source with no lyrics leaves on screen: one short line, not a hole. */
private const val MISSING_ALPHA = 0.45f

/**
 * One short word (>= 3 letters, the first shortest) is enlarged; words of 9 and 11 letters are
 * stepped down. Ported from the reference's `posterWordScales`.
 */
internal fun stagedWordScales(words: List<String>): FloatArray {
    val emphasised = words.withIndex().filter { it.value.length >= 3 }.minByOrNull { it.value.length }?.index ?: -1
    return FloatArray(words.size) { i ->
        when {
            i == emphasised && words.size > 1 -> EMPHASIS
            words[i].length >= LONGEST_WORD -> LONGEST_SCALE
            words[i].length >= LONG_WORD -> LONG_SCALE
            else -> 1f
        }
    }
}

/**
 * The sung line of the column: the current line, its words scaled, its sung characters in full
 * ink. [modifier] is the weighted box the column leaves for it; the slab is centred in it the way
 * the reference centres its block.
 */
@Composable
internal fun StagedLyrics(player: PlayerConnection, ink: Color, onOpenLyrics: () -> Unit, modifier: Modifier = Modifier) {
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
    val filled = if (line >= 0 && lyrics.synced) timeline.filledChars(line, ticker.time).toInt() else 0

    val words = remember(text) { text.split(' ').filter { it.isNotEmpty() } }
    val scales = remember(text) { stagedWordScales(words) }
    val drawn = remember(text, filled, ink) { stagedLine(text, words, scales, filled, ink) }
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
            maxLines = 2,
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

/** The line with each word scaled and split where the singing has reached. */
private fun stagedLine(text: String, words: List<String>, scales: FloatArray, filled: Int, ink: Color): androidx.compose.ui.text.AnnotatedString {
    val sungEnd = filled.coerceIn(0, text.length)
    return buildAnnotatedString {
        var pos = 0
        words.forEachIndexed { i, word ->
            val start = pos
            val end = start + word.length
            val sung = (start until end).count { it < sungEnd }
            withStyle(SpanStyle(fontSize = (LINE_SP * scales[i]).sp)) {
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
