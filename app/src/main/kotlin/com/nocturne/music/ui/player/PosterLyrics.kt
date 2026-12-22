package com.nocturne.music.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import com.nocturne.engine.lyrics.LyricLine
import com.nocturne.engine.lyrics.LyricsTimeline
import com.nocturne.music.feature.lyrics.LyricsRepository
import com.nocturne.music.feature.lyrics.LyricsState
import com.nocturne.music.graph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.theme.Au
import com.nocturne.music.ui.theme.CoverColor

/**
 * The poster stage's lyrics: the line being sung is drawn big, the line before and after stay small and dim, and the
 * words of the current line light up in the cover's accent as their own timing starts (word-timed lyrics), or fill in
 * word by word across the line when only the line has a stamp.
 *
 * This is the "expressive" treatment the poster card exists for: the words are the artwork, so the current line is set
 * in a heavy weight with per-word sizes (one short word is emphasised, a long one is kept small), and each new line
 * scales and fades in instead of the text simply swapping. The proportions follow ReChord's PosterExpressiveLyrics.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PosterLyrics(player: PlayerConnection, ink: Color, modifier: Modifier = Modifier) {
    val graph = LocalContext.current.graph
    val repo = remember(graph) { LyricsRepository.get(graph) }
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
            withFrameNanos { }
        }
    }

    val now = time
    val currentIndex = remember(timeline, now) { currentMain(timeline, now) }
    val current = timeline.lines.getOrNull(currentIndex)
    val previous = previousMain(timeline, currentIndex)?.let { timeline.lines[it].text }
    val next = nextMain(timeline, currentIndex)?.let { timeline.lines[it].text }
    // Sung words take the cover's colour; everything else keeps the stage ink, dimmed like the reference.
    val accent = CoverColor.current ?: ink
    val wordBase = Au.type.playerHeadline
    val neighbourStyle = Au.type.item.copy(lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    val wordGap = (PosterBaseSize.value * 0.26f).dp

    Column(
        modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(PosterNeighbourGap),
    ) {
        if (!previous.isNullOrBlank()) {
            Text(
                previous,
                style = neighbourStyle,
                color = ink.copy(alpha = PosterPreviousAlpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        AnimatedContent(
            targetState = current,
            transitionSpec = {
                val enter =
                    fadeIn(tween(PosterEnterMs, easing = PosterEase)) +
                        scaleIn(tween(PosterEnterMs, easing = PosterEase), initialScale = PosterEnterScale) +
                        slideInVertically(tween(PosterEnterMs, easing = PosterEase)) { (it * 0.55f).toInt() }
                val exit =
                    fadeOut(tween(PosterExitMs, easing = PosterEase)) +
                        slideOutVertically(tween(PosterExitMs, easing = PosterEase)) { (-it * 0.9f).toInt() }
                enter togetherWith exit
            },
            label = "posterLine",
        ) { line ->
            if (line != null) {
                val words = remember(line.text) { line.text.trim().split(' ').filter { it.isNotBlank() } }
                if (words.isNotEmpty()) {
                    val scales = remember(words) { posterWordScales(words) }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(wordGap, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        words.forEachIndexed { index, word ->
                            val alpha = wordAlpha(line, index, words.size, now)
                            val color by animateColorAsState(
                                targetValue = if (alpha >= 1f) accent else ink.copy(alpha = alpha),
                                animationSpec = tween(PosterActiveFadeMs),
                                label = "posterWord",
                            )
                            val size = (PosterBaseSize.value * scales[index]).sp
                            Text(
                                word,
                                style = wordBase.copy(
                                    fontSize = size,
                                    lineHeight = size * 0.96f,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.035).em,
                                    lineHeightStyle =
                                        LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
                                ),
                                color = color,
                                maxLines = 1,
                                softWrap = false,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
        if (!next.isNullOrBlank()) {
            Text(
                next,
                style = neighbourStyle,
                color = ink.copy(alpha = PosterNextAlpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** ReChord's base is an upper bound for its fitter; this renderer keeps the stage's existing 30 sp. */
private val PosterBaseSize = 30.sp
private const val PosterEnterMs = 560
private const val PosterExitMs = 460
private const val PosterEnterScale = 0.94f
private const val PosterActiveFadeMs = 450
private const val PosterUnsungAlpha = 0.32f
private const val PosterUnsyncedAlpha = 0.9f
private const val PosterPreviousAlpha = 0.34f
private const val PosterNextAlpha = 0.56f
private val PosterNeighbourGap = 8.dp
private val PosterEase = CubicBezierEasing(0.215f, 0.61f, 0.355f, 1f)

/** The main line being sung at [now], or the last one that started when the words are between lines. */
private fun currentMain(timeline: LyricsTimeline, now: Long): Int {
    val main = timeline.mainLines
    var found = -1
    for (i in main.indices) {
        if (timeline.lines[main[i]].startMs <= now) found = main[i] else break
    }
    return if (found >= 0) found else main[0]
}

private fun previousMain(timeline: LyricsTimeline, current: Int): Int? {
    val main = timeline.mainLines
    val at = main.indexOf(current)
    return if (at > 0) main[at - 1] else null
}

private fun nextMain(timeline: LyricsTimeline, current: Int): Int? {
    val main = timeline.mainLines
    val at = main.indexOf(current)
    return if (at >= 0 && at < main.lastIndex) main[at + 1] else null
}

/**
 * One short word (>= 3 chars, the first shortest) is emphasised at 1.55x; very long words step down so the line keeps
 * one optical weight instead of ragged lengths. Values from ReChord's posterWordScales.
 */
private fun posterWordScales(words: List<String>): FloatArray {
    val emphasised =
        words.withIndex()
            .filter { it.value.length >= 3 }
            .minByOrNull { it.value.length }?.index ?: -1
    return FloatArray(words.size) { i ->
        val length = words[i].length
        when {
            i == emphasised && words.size > 1 -> 1.55f
            length >= 11 -> 0.74f
            length >= 9 -> 0.86f
            else -> 1f
        }
    }
}

/**
 * How opaque a word is: with word timing, sung words are full and the rest wait at 32 %; with only a line stamp, the
 * sweep crosses the line so the words light up in order as the line is sung.
 */
private fun wordAlpha(line: LyricLine?, index: Int, count: Int, now: Long): Float {
    if (line == null) return PosterUnsungAlpha
    if (line.hasPieces) {
        val piece = line.pieces.getOrNull(index)
        return if (piece != null && piece.startMs <= now) 1f else PosterUnsungAlpha
    }
    if (line.startMs < 0) return PosterUnsyncedAlpha
    val span = (line.endMs.takeIf { it > line.startMs } ?: (line.startMs + count * 240L)) - line.startMs
    val progress = ((now - line.startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    val sung = (progress * count).toInt()
    return if (index <= sung) 1f else PosterUnsungAlpha
}
