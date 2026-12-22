package com.nocturne.music.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import com.nocturne.engine.lyrics.LyricLine
import com.nocturne.music.feature.lyrics.LyricsState
import com.nocturne.music.graph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.theme.Au

/**
 * The poster stage's lyrics: the line being sung is drawn big, the line before and after stay small and dim, and the
 * words of the current line grow in one by one as their own timing starts (word-timed lyrics), or fill in word by word
 * across the line when only the line has a stamp.
 *
 * This is the "expressive" treatment the poster card exists for: the words are the artwork, so the current line is set
 * in a heavy weight with per-word sizes (a short word is emphasised, a long one is kept small), and each new line
 * scales and fades in instead of the text simply swapping.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PosterLyrics(player: PlayerConnection, ink: Color, modifier: Modifier = Modifier) {
    val graph = LocalContext.current.graph
    val repo = remember(graph) { com.nocturne.music.feature.lyrics.LyricsRepository.get(graph) }
    val item: MediaItem? = player.current
    if (item == null) return
    val state by remember(repo, item.mediaId) { repo.state(item, lookUp = false) }.collectAsState(initial = LyricsState.Loading)
    val lyrics = (state as? LyricsState.Ready)?.lyrics?.takeIf { it.songId == item.mediaId } ?: return
    val timeline = lyrics.timeline
    if (timeline.mainLines.isEmpty()) return

    // one clock for the stage: the player's own position, read every frame it is visible
    val time by produceState(player.positionMs() + lyrics.offsetMs, item.mediaId) {
        while (true) {
            value = player.positionMs() + lyrics.offsetMs
            androidx.compose.runtime.withFrameNanos { }
        }
    }

    val now = time
    val currentIndex = remember(timeline, now) { currentMain(timeline, now) }
    val current = timeline.lines.getOrNull(currentIndex)
    val previous = previousMain(timeline, currentIndex)?.let { timeline.lines[it].text }
    val next = nextMain(timeline, currentIndex)?.let { timeline.lines[it].text }

    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!previous.isNullOrBlank()) {
            Text(
                previous,
                style = Au.type.small,
                color = ink.copy(alpha = 0.38f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            )
        }
        AnimatedContent(
            targetState = (current?.text ?: "").trim(),
            transitionSpec = {
                (fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.88f)) togetherWith fadeOut(tween(120))
            },
            label = "posterLine",
        ) { line ->
            if (line.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val words = line.split(' ').filter { it.isNotBlank() }
                    val shortest = words.minOfOrNull { it.length } ?: 0
                    words.forEachIndexed { index, word ->
                        Text(
                            word,
                            style = Au.type.playerHeadline.copy(
                                fontSize = wordSize(word, shortest),
                                lineHeight = wordSize(word, shortest) * 1.02f,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = ink.copy(alpha = wordAlpha(current, index, words.size, now)),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
        if (!next.isNullOrBlank()) {
            Text(
                next,
                style = Au.type.small,
                color = ink.copy(alpha = 0.42f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }
}

/** The main line being sung at [now], or the last one that started when the words are between lines. */
private fun currentMain(timeline: com.nocturne.engine.lyrics.LyricsTimeline, now: Long): Int {
    val main = timeline.mainLines
    var found = -1
    for (i in main.indices) {
        if (timeline.lines[main[i]].startMs <= now) found = main[i] else break
    }
    return if (found >= 0) found else main[0]
}

private fun previousMain(timeline: com.nocturne.engine.lyrics.LyricsTimeline, current: Int): Int? {
    val main = timeline.mainLines
    val at = main.indexOf(current)
    return if (at > 0) main[at - 1] else null
}

private fun nextMain(timeline: com.nocturne.engine.lyrics.LyricsTimeline, current: Int): Int? {
    val main = timeline.mainLines
    val at = main.indexOf(current)
    return if (at >= 0 && at < main.lastIndex) main[at + 1] else null
}

/** A short word is set larger, a long one smaller: the line keeps one optical weight instead of ragged lengths. */
private fun wordSize(word: String, shortest: Int): androidx.compose.ui.unit.TextUnit {
    val base = 30f
    val factor =
        when {
            word.length <= shortest + 1 -> 1.35f
            word.length >= 11 -> 0.74f
            word.length >= 9 -> 0.86f
            else -> 1f
        }
    return (base * factor).sp
}

/**
 * How opaque a word is: with word timing, sung words are full and the rest wait at 45 %; with only a line stamp, the
 * sweep crosses the line so the words light up in order as the line is sung.
 */
private fun wordAlpha(line: LyricLine?, index: Int, count: Int, now: Long): Float {
    if (line == null) return 0.45f
    if (line.hasPieces) {
        val piece = line.pieces.getOrNull(index)
        return if (piece != null && piece.startMs <= now) 1f else 0.45f
    }
    if (line.startMs < 0) return 0.9f
    val span = (line.endMs.takeIf { it > line.startMs } ?: (line.startMs + count * 240L)) - line.startMs
    val progress = ((now - line.startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    val sung = (progress * count).toInt()
    return if (index <= sung) 1f else 0.45f
}
