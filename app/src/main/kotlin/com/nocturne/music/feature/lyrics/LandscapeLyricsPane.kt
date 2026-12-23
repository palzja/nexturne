/*
 * The landscape lyrics pane, built to ReChord's landscape lyrics slot (LandscapePlayer.kt:876-953 + the LyricsPanel
 * geometry in PlayerLyrics.kt:2643-2932, GPL-3.0, see licenses/components.json): the sung line held in the middle of the
 * column, 20 dp between rows, 34 sp / 41 sp ExtraBold (30 / 38 before word timing arrives), the walk away from it dimming
 * and blurring by a fixed ladder (1 / 0.8 / 0.7 / 0.58 / 0.46 alpha, 0 / 1 / 1 / 1.7 / 2.4 dp blur, 0.98 scale), 28 dp
 * of fade at both edges, and the source name alone under the list, in the middle, between two 34 dp slots (the reference
 * puts its romanisation and translation toggles there; this app has neither).
 *
 * The type is fixed, never fitted to the box: two earlier attempts sized the line from the box and produced a
 * half-screen line, which is what this file exists to stop.
 */
package com.nocturne.music.feature.lyrics

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.engine.lyrics.LyricsTimeline
import com.nocturne.music.R
import com.nocturne.music.graph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.theme.Au

/** The reference's ladder away from the sung line, nearest first. */
private val FALLOFF_ALPHA = floatArrayOf(1f, 0.8f, 0.7f, 0.58f, 0.46f)

/** The reference's blur ladder, in dp, parallel to [FALLOFF_ALPHA]. */
private val FALLOFF_BLUR = floatArrayOf(0f, 1f, 1f, 1.7f, 2.4f)

/** The part of the sung line that is not sung yet. */
private const val UNSUNG_ALPHA = 0.45f

/** Rows other than the sung one sit fractionally back. */
private const val INACTIVE_SCALE = 0.98f

private val ROW_GAP = 20.dp

internal val LYRIC_EASE = CubicBezierEasing(0.41f, 0f, 0.12f, 0.99f)
private const val SETTLE_MS = 400

/** How far ahead of the singing the stack moves, as the reference's `scrollLead` (350-500 ms). */
private const val SCROLL_LEAD_MS = 420L

/**
 * The landscape lyrics pane: [modifier] is the column the skin hands over (landscape: the right column's whole height,
 * the dock sitting below it).
 */
@Composable
internal fun LandscapeLyricsPane(player: PlayerConnection, ink: Color, modifier: Modifier = Modifier) {
    val item = player.current
    if (item == null) {
        Box(modifier)
        return
    }
    val context = LocalContext.current
    val graph = context.graph
    val repo = remember { LyricsRepository.get(graph) }
    val state by remember(item.mediaId) { repo.state(item, lookUp = true) }.collectAsState(initial = LyricsState.Loading)
    val lyrics =
        (state as? LyricsState.Ready)?.lyrics
            // a source without timings still has lines to read: the stack then runs from the top, unsized by the clock
            ?.takeIf { it.timeline.mainLines.isNotEmpty() && it.songId == item.mediaId }
    Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (lyrics != null) Lines(player, lyrics, ink)
        }
        SourceRow(lyrics, ink)
    }
}

/** The stack of lines, the sung one held in the middle of the box. */
@Composable
private fun Lines(player: PlayerConnection, lyrics: SongLyrics, ink: Color) {
    val timeline = lyrics.timeline
    val ticker = rememberLyricsTicker(player, lyrics.offsetMs)
    val mains = timeline.mainLines
    // a source without timings is read from the top, the way the reference leaves `centered` off there
    val synced = lyrics.synced
    // Two indexes, as the reference keeps them: the row the stack moves to runs a beat ahead of the singing
    // ([focus]), while brightness follows the row that is actually being sung right now ([active]). One index for both
    // painted the next line in full ink before a word of it was heard, and left the singing line looking lighter.
    val active by remember(timeline) {
        derivedStateOf {
            val line = timeline.latestStarted(ticker.time)
            if (line < 0) 0 else mains.binarySearch(line).coerceIn(0, mains.size - 1)
        }
    }
    val focus by remember(timeline) {
        derivedStateOf {
            val line = timeline.latestStarted(ticker.time + SCROLL_LEAD_MS)
            if (line < 0) 0 else mains.binarySearch(line).coerceIn(0, mains.size - 1)
        }
    }
    val listState = rememberLazyListState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val half = maxHeight / 2
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = if (synced) half else 24.dp, bottom = if (synced) half else 48.dp),
            verticalArrangement = Arrangement.spacedBy(ROW_GAP),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(count = mains.size, key = { mains[it] }) { position ->
                val index = mains[position]
                Line(
                    timeline,
                    index,
                    distance = if (synced) position - active else 0,
                    synced = synced,
                    ink = ink,
                    ticker = ticker,
                )
            }
        }
        // The reference's focusOffset, expression for expression: LazyListItemInfo.offset is measured from the start of
        // the content (0 sits right below the padding), so the middle of the viewport is (viewportStartOffset +
        // viewportEndOffset) / 2, not viewportSize.height / 2. Using the viewport height with the padding already in
        // place pushed the sung row half a column down, which is what put it under the middle on the device. A row that
        // is already on screen glides there; one that is not is jumped to first, as the reference does.
        LaunchedEffect(focus, synced) {
            if (!synced) return@LaunchedEffect
            val info = listState.layoutInfo
            val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2f
            val visible = info.visibleItemsInfo.firstOrNull { it.index == focus }
            if (visible != null) {
                listState.animateScrollBy(visible.offset - (middle - visible.size / 2f), tween(SETTLE_MS, easing = LYRIC_EASE))
            } else {
                listState.scrollToItem(focus)
                val now = listState.layoutInfo
                val row = now.visibleItemsInfo.firstOrNull { it.index == focus } ?: return@LaunchedEffect
                val centre = (now.viewportStartOffset + now.viewportEndOffset) / 2f
                listState.animateScrollBy(row.offset - (centre - row.size / 2f), tween(SETTLE_MS, easing = LYRIC_EASE))
            }
        }
    }
}

@Composable
private fun Line(
    timeline: LyricsTimeline,
    index: Int,
    distance: Int,
    synced: Boolean,
    ink: Color,
    ticker: LyricsTicker,
) {
    val text = timeline.lines[index].text
    if (text.isBlank()) return
    val step = kotlin.math.abs(distance).coerceAtMost(FALLOFF_ALPHA.lastIndex)
    val sung = synced && distance == 0
    val alpha by animateFloatAsState(
        targetValue =
            when {
                !synced -> 1f
                sung -> 1f
                else -> FALLOFF_ALPHA[step]
            },
        animationSpec = tween(SETTLE_MS, easing = LYRIC_EASE),
        label = "paneLineAlpha",
    )
    val blurDp = if (sung) 0f else FALLOFF_BLUR[step]
    val scale by animateFloatAsState(
        targetValue = if (sung) 1f else INACTIVE_SCALE,
        animationSpec = tween(SETTLE_MS, easing = LYRIC_EASE),
        label = "paneLineScale",
    )
    // the sung characters in full ink, the rest held back - character timing when the source has it
    val drawn =
        if (sung) {
            val filled = timeline.filledChars(index, ticker.time).toInt().coerceIn(0, text.length)
            buildAnnotatedString {
                if (filled > 0) withStyle(SpanStyle(color = ink.copy(alpha = alpha))) { append(text.substring(0, filled)) }
                if (filled < text.length) {
                    withStyle(SpanStyle(color = ink.copy(alpha = alpha * UNSUNG_ALPHA))) { append(text.substring(filled)) }
                }
            }
        } else {
            AnnotatedString(text, SpanStyle(color = ink.copy(alpha = alpha)))
        }
    Text(
        drawn,
        style = lineStyle(synced),
        modifier =
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }
                .then(if (blurDp > 0f) Modifier.blur(blurDp.dp) else Modifier),
    )
}

/** 34 sp over 41 sp ExtraBold once there are timings, 30 over 38 while there are none: the reference's ramp. */
@Composable
private fun lineStyle(synced: Boolean): TextStyle {
    val family = Au.type.playerHeadline.fontFamily
    return remember(family, synced) {
        TextStyle(
            fontFamily = family,
            fontSize = (if (synced) 34f else 30f).sp,
            lineHeight = (if (synced) 41f else 38f).sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.sp,
        )
    }
}

/** The source name under the list, held between the two 34 dp slots the reference keeps for its toggles. */
@Composable
private fun SourceRow(lyrics: SongLyrics?, ink: Color) {
    val name = lyrics?.let { sourceName(it.source) }
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp))
        Box(Modifier.weight(1f).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            if (name != null) {
                Text(
                    stringResource(R.string.lyrics_from, name),
                    style = Au.type.item,
                    color = ink.copy(alpha = 0.55f),
                    maxLines = 1,
                )
            }
        }
        Box(Modifier.size(34.dp))
    }
}
