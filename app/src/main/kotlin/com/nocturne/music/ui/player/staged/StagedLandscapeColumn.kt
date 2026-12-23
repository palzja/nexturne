/*
 * The right-hand column of the staged landscape player, shared by every skin so that the poster and the vinyl differ only
 * in their picture: the credits, the sung line, the transport, the volume and the quality line, in the reference's order
 * (AlternateNowPlaying.kt:964-1001, GPL-3.0, see licenses/components.json), and the lyrics pane in their place while it
 * is open. The reference keeps this column in one place and swaps only the pane, which is what this file restores: two
 * skins written separately had drifted into different pill counts, different orders and different gaps.
 */
package com.nocturne.music.ui.player.staged

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.feature.lyrics.LandscapeLyricsPane
import com.nocturne.music.feature.lyrics.LyricsRepository
import com.nocturne.music.feature.lyrics.LyricsState
import com.nocturne.music.feature.lyrics.rememberLyricsTicker
import com.nocturne.music.graph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.player.PlayerInk
import com.nocturne.music.ui.player.QualityLabel
import com.nocturne.music.ui.player.VolumeRow
import com.nocturne.music.ui.player.artistText
import com.nocturne.music.ui.player.playPauseOrReplay
import com.nocturne.music.ui.player.rememberLiked
import com.nocturne.music.ui.player.titleText
import com.nocturne.music.ui.player.toggleLike
import com.nocturne.music.ui.player.vinyl.AdaptivePillRow
import com.nocturne.music.ui.player.vinyl.VinylPill
import com.nocturne.music.ui.theme.Au

/**
 * The column beside the picture. [short] is the reference's `shortLandscape` (under 420 dp of height), [dockInset] the
 * band the dock needs at the window's bottom, reserved here so the picture pane can run past it.
 */
@Composable
internal fun StagedLandscapeColumn(
    player: PlayerConnection,
    graph: AppGraph,
    item: MediaItem?,
    ink: PlayerInk,
    glyph: Color,
    capsule: Color,
    lyricsOpen: Boolean,
    short: Boolean,
    dockInset: Dp,
    onMore: () -> Unit,
    onRotate: () -> Unit,
    onOpenLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val liked = rememberLiked(graph, item)
    val duration = player.durationMs
    val origin =
        player.queueTitle?.takeIf { it.isNotBlank() }
            ?: item?.mediaMetadata?.albumTitle?.toString()?.takeIf { it.isNotBlank() }
    val gap = if (short) 2.dp else 4.dp
    Column(modifier.fillMaxSize()) {
        // the reference keeps the picture and swaps this column: the lyrics take it whole
        AnimatedContent(
            targetState = lyricsOpen,
            transitionSpec = { fadeIn(tween(150, delayMillis = 40)) togetherWith fadeOut(tween(90)) },
            label = "stagedPane",
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) { open ->
            if (open) {
                Box(Modifier.fillMaxSize()) {
                    LandscapeLyricsPane(player, ink.ink, Modifier.fillMaxSize())
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    Text(
                        item?.titleText.orEmpty(),
                        style = Au.type.playerHeadline,
                        color = ink.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        item?.artistText.orEmpty(),
                        style = Au.type.small,
                        color = ink.sub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (origin != null) {
                        Text(
                            origin,
                            style = Au.type.caption,
                            color = ink.sub.copy(alpha = 0.6f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    // the sung line takes whatever the credits and the transport leave, and it is the reference's big
                    // line, not the small strip: two rows of 34 sp with the sung part in full ink and the rest held back
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.CenterStart) {
                        StagedSungLine(player, ink.ink, onOpenLyrics, Modifier.fillMaxWidth())
                    }
                    AdaptivePillRow(buttonCount = 6, modifier = Modifier.fillMaxWidth()) {
                        VinylPill(AuIcons.Previous, "Previous", tint = glyph, capsule = capsule, enabled = player.hasPrevious) { player.previous() }
                        VinylPill(if (player.isPlaying) AuIcons.Pause else AuIcons.Play, "Play", tint = glyph, capsule = capsule) { player.playPauseOrReplay() }
                        VinylPill(AuIcons.SkipNext, "Next", tint = glyph, capsule = capsule, enabled = player.hasNext) { player.next() }
                        VinylPill(
                            if (liked) AuIcons.HeartFilled else AuIcons.Heart,
                            "Like",
                            tint = glyph,
                            capsule = capsule,
                            onClick = { item?.let { toggleLike(graph, it, liked) } },
                        )
                        VinylPill(AuIcons.More, "More", tint = glyph, capsule = capsule, onClick = onMore)
                        VinylPill(Icons.Rounded.ScreenRotation, "Rotate", tint = glyph, capsule = capsule, onClick = onRotate)
                    }
                    // the reference puts the codec line directly under the transport and the volume below it
                    QualityLabel(
                        player,
                        duration,
                        Au.type.caption,
                        ink.sub,
                        Color.Transparent,
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    )
                    VolumeRow(player, ink, Modifier.fillMaxWidth(), ios = Au.look.iosMotion)
                }
            }
        }
        // the dock only takes room from this column: the picture pane runs to the window's bottom
        Spacer(Modifier.height(dockInset))
    }
}

/**
 * The sung line in the landscape column, built like the reference's lyric block in its Main pane: 34 sp over 41 sp
 * ExtraBold, wrapped to two rows, the characters already sung in full ink and the rest at 45 %, the block rising 6 dp and
 * fading in over 260 ms when the line changes. The last line stays through an instrumental, so the block is never blank
 * for a song that has lyrics.
 */
@Composable
private fun StagedSungLine(player: PlayerConnection, ink: Color, onOpenLyrics: () -> Unit, modifier: Modifier) {
    val item = player.current ?: return
    val graph = LocalContext.current.graph
    val repo = remember { LyricsRepository.get(graph) }
    val state by remember(item.mediaId) { repo.state(item, lookUp = true) }.collectAsState(initial = LyricsState.Loading)
    val lyrics =
        (state as? LyricsState.Ready)?.lyrics
            ?.takeIf { it.timeline.mainLines.isNotEmpty() && it.songId == item.mediaId }
    if (lyrics == null) {
        // the band says why it is empty rather than leaving a gap that reads as a broken layout
        val text =
            when (state) {
                LyricsState.Offline -> stringResource(R.string.lyrics_offline)
                LyricsState.NotFound -> stringResource(R.string.lyrics_not_found)
                else -> null
            }
        if (text != null) Text(text, style = Au.type.caption, color = ink.copy(alpha = 0.45f), modifier = modifier)
        return
    }
    val timeline = lyrics.timeline
    val ticker = rememberLyricsTicker(player, lyrics.offsetMs)
    val index by remember(timeline) {
        derivedStateOf {
            val t = ticker.time
            val i = timeline.singleLineAt(t, 120)
            if (i >= 0) return@derivedStateOf i
            timeline.latestStarted(t)
        }
    }
    if (index < 0) return
    val text = timeline.lines[index].text
    val filled = timeline.filledChars(index, ticker.time).toInt().coerceIn(0, text.length)
    val drawn =
        buildAnnotatedString {
            if (filled > 0) withStyle(SpanStyle(color = ink)) { append(text.substring(0, filled)) }
            if (filled < text.length) withStyle(SpanStyle(color = ink.copy(alpha = 0.45f))) { append(text.substring(filled)) }
        }
    val family = Au.type.playerHeadline.fontFamily
    val style =
        remember(family) {
            TextStyle(
                fontFamily = family,
                fontSize = 34.sp,
                lineHeight = 41.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.sp,
            )
        }
    val rise = remember { Animatable(0f) }
    LaunchedEffect(index) {
        rise.snapTo(0f)
        rise.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
    }
    Text(
        drawn,
        style = style,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier =
            modifier
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenLyrics,
                )
                .graphicsLayer {
                    alpha = rise.value
                    translationY = (1f - rise.value) * 6.dp.toPx()
                },
    )
}
