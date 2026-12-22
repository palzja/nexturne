/*
 * The landscape vinyl player, from ReChord's AlternateNowPlaying.kt (GPL-3.0, see licenses/components.json): the disc
 * owns the left pane (45 % of the width under 680 dp, 50 % above it) and the credits, lyric strip, pills and volume sit
 * in the right column with the reference's insets. No rotate control: this app does not offer one.
 */
package com.nocturne.music.ui.player.vinyl

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ScreenRotation
import com.nocturne.music.AppGraph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.player.PlayerInk
import com.nocturne.music.ui.player.PlayerSheetState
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
) {
    val density = LocalDensity.current
    val accent = coverAccent()
    val liked = rememberLiked(graph, item)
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
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(lerp(Color(0xFF141417), accent, 0.30f), Color(0xFF141417)))))
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(leftWidth).fillMaxHeight(), contentAlignment = Alignment.Center) {
                VinylDisc(
                    artwork = artwork,
                    trackKey = trackKey,
                    style = remember { VinylAppearance() },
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
                    )
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(if (short) 2.dp else 4.dp),
            ) {
                Text(
                    item?.titleText.orEmpty(),
                    style = Au.type.playerHeadline,
                    color = accent,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    item?.artistText.orEmpty(),
                    style = Au.type.small,
                    color = accent.copy(alpha = 0.74f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(Modifier.fillMaxWidth().height(32.dp)) {
                    com.nocturne.music.core.feature.PlayerSlots.lyricLine?.let { slot -> slot(player, {}, Modifier.fillMaxWidth()) }
                }
                Spacer(Modifier.height(4.dp))
                AdaptivePillRow(buttonCount = 6, modifier = Modifier.fillMaxWidth()) {
                    VinylPill(AuIcons.More, "More", onClick = onMore)
                    VinylPill(
                        if (liked) AuIcons.HeartFilled else AuIcons.Heart,
                        "Like",
                        onClick = { item?.let { toggleLike(graph, it, liked) } },
                    )
                    VinylPill(AuIcons.Previous, "Previous", enabled = player.hasPrevious) { player.previous() }
                    VinylPill(if (player.isPlaying) AuIcons.Pause else AuIcons.Play, "Play") { player.playPauseOrReplay() }
                    VinylPill(AuIcons.SkipNext, "Next", enabled = player.hasNext) { player.next() }
                    VinylPill(Icons.Rounded.ScreenRotation, "Rotate", onClick = onRotate)
                }
                VolumeRow(player, stagedInk(accent), Modifier.fillMaxWidth(), ios = Au.look.iosMotion)
                Spacer(Modifier.height(bottomInset + 65.dp + 14.dp))
            }
        }
    }
}

private fun stagedInk(accent: Color) =
    PlayerInk(ink = Color.White, sub = Color.White.copy(alpha = 0.74f), rest = Color.White.copy(alpha = 0.24f), button = accent, onButton = Color.Black)
