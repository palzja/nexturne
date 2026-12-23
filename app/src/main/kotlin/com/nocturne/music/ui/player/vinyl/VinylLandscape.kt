/*
 * The landscape vinyl player, from ReChord's AlternateNowPlaying.kt (GPL-3.0, see licenses/components.json): the disc
 * owns the left pane (45 % of the width under 680 dp, 50 % above it) and the credits, the like and menu discs, the sung
 * line, the transport and the volume sit in the right column with the reference's insets.
 */
package com.nocturne.music.ui.player.vinyl

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import com.nocturne.music.AppGraph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.player.PlayerSheetState
import com.nocturne.music.ui.player.STAGED_DOCK_HEIGHT
import com.nocturne.music.ui.player.VolumeRow
import com.nocturne.music.ui.player.artistText
import com.nocturne.music.ui.player.playPauseOrReplay
import com.nocturne.music.ui.player.rememberLiked
import com.nocturne.music.ui.player.rememberPositionState
import com.nocturne.music.ui.player.titleText
import com.nocturne.music.ui.player.toggleLike
import com.nocturne.music.ui.theme.Au

@Composable
internal fun VinylLandscape(
    player: PlayerConnection,
    graph: AppGraph,
    sheet: PlayerSheetState,
    item: MediaItem?,
    onPickLayout: () -> Unit,
    onMore: () -> Unit,
    onRotate: () -> Unit,
    onOpenLyrics: () -> Unit,
    lyricsOpen: Boolean,
) {
    val density = LocalDensity.current
    val accent = coverAccent()
    val darkTheme = Au.colors.dark
    val ink = stagedInk(accent, darkTheme)
    val glyph = pillInk(accent, darkTheme)
    val capsule = capsuleInk(accent, darkTheme)
    val liked = rememberLiked(graph, item)
    val disc by graph.prefs.state(com.nocturne.music.feature.appearance.NowPlayingPrefs.Disc)
    val style = remember(disc) {
        VinylAppearance(
            finish = if (disc == com.nocturne.music.feature.appearance.VinylDisc.PICTURE) VinylFinish.PICTURE_DISC else VinylFinish.PLAIN,
        )
    }
    val position by rememberPositionState(player)
    val duration = player.durationMs
    val shown: () -> Float = { if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f }
    val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    val artwork = item?.mediaMetadata?.artworkUri?.toString()
    val trackKey = item?.mediaId.orEmpty()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < 680.dp
        val short = maxHeight < 420.dp
        val leftWidth = maxWidth * if (narrow) 0.45f else 0.50f
        VinylBackdrop(artwork, accent, Modifier.fillMaxSize())
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(leftWidth).fillMaxHeight(), contentAlignment = Alignment.Center) {
                VinylDisc(
                    artwork = artwork,
                    trackKey = trackKey,
                    style = style,
                    palette = accent,
                    spin = player.isPlaying,
                    shown = shown,
                    seeking = { false },
                    modifier = Modifier.fillMaxSize(),
                    landscape = true,
                    coastOnPause = true,
                )
                VinylTonearm(
                    shown = shown,
                    onScrub = { f -> if (duration > 0L) player.seekTo((f * duration).toLong()) },
                    onFinish = {},
                    onCancel = {},
                    onSeeking = {},
                    reduced = false,
                    moving = { 0f },
                    modifier = Modifier.fillMaxSize(),
                    durationMs = duration,
                    trackKey = trackKey,
                    isPlaying = player.isPlaying,
                    landscape = true,
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(
                        start = if (short) 8.dp else 14.dp,
                        end = if (short) 10.dp else 18.dp,
                        top = 44.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(if (short) 2.dp else 4.dp),
            ) {
                // pane swap: the credits column and the full-height lyrics share this slot
                AnimatedContent(
                    targetState = lyricsOpen,
                    transitionSpec = { fadeIn(tween(150, delayMillis = 40)) togetherWith fadeOut(tween(90)) },
                    label = "skinPane",
                    modifier = Modifier.fillMaxWidth().weight(1f),
                ) { open ->
                    if (open) {
                        Box(Modifier.fillMaxSize()) {
                            com.nocturne.music.feature.lyrics.LandscapeLyricsPane(player, ink.ink, Modifier.fillMaxSize())
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(if (short) 2.dp else 4.dp),
                        ) {
                            // the title block with the reference's two discs beside it: like, then the player menu
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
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
                                }
                                VinylPill(
                                    if (liked) AuIcons.HeartFilled else AuIcons.Heart,
                                    "Like",
                                    tint = glyph,
                                    capsule = capsule,
                                    onClick = { item?.let { toggleLike(graph, it, liked) } },
                                )
                                VinylPill(AuIcons.More, "More", tint = glyph, capsule = capsule, onClick = onMore)
                            }
                            VinylLyricStrip(player, ink.ink, Modifier.fillMaxWidth(), onOpenLyrics)
                            Spacer(Modifier.height(4.dp))
                            AdaptivePillRow(buttonCount = 4, modifier = Modifier.fillMaxWidth()) {
                                VinylPill(AuIcons.Previous, "Previous", tint = glyph, capsule = capsule, enabled = player.hasPrevious) { player.previous() }
                                VinylPill(if (player.isPlaying) AuIcons.Pause else AuIcons.Play, "Play", tint = glyph, capsule = capsule) { player.playPauseOrReplay() }
                                VinylPill(AuIcons.SkipNext, "Next", tint = glyph, capsule = capsule, enabled = player.hasNext) { player.next() }
                                VinylPill(Icons.Rounded.ScreenRotation, "Rotate", tint = glyph, capsule = capsule, onClick = onRotate)
                            }
                            VolumeRow(player, ink, Modifier.fillMaxWidth(), ios = Au.look.iosMotion)
                        }
                    }
                }
                // the dock only takes room from this column: the picture pane runs to the window's bottom
                Spacer(Modifier.height(bottomInset + STAGED_DOCK_HEIGHT + 8.dp))
            }
        }
    }
}
