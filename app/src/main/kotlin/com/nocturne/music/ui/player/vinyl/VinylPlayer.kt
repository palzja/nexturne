/*
 * The portrait vinyl player, composed from ReChord's AlternateNowPlaying.kt (GPL-3.0, see licenses/components.json):
 * the same element order and the same dp values, wired to this app's PlayerConnection instead of ReChord's PlayerHost.
 *
 * The disc owns the top of the window and is cropped by it; the deck sits under it at the reference's 240 dp (144 dp
 * under 465 dp of window). The disc's radius is clamped so it never reaches the deck.
 */
package com.nocturne.music.ui.player.vinyl

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ScreenRotation
import com.nocturne.music.AppGraph
import com.nocturne.music.core.feature.PlayerSlots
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

/** Light ink of a staged skin: white type, the cover's colour on the controls. */
private fun stagedInk(accent: Color) =
    PlayerInk(ink = Color.White, sub = Color.White.copy(alpha = 0.74f), rest = Color.White.copy(alpha = 0.24f), button = accent, onButton = Color.Black)

@Composable
internal fun VinylPlayer(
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
    val topInset = WindowInsets.statusBars.getTop(density)
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val clearance = with(density) { 8.dp.toPx() }
    var stageCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var maxDiscBottom by remember { mutableStateOf<Float?>(null) }
    val artwork = item?.mediaMetadata?.artworkUri?.toString()
    val trackKey = item?.mediaId.orEmpty()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val controlHeight = if (maxHeight < 465.dp) 144.dp else 240.dp
        VinylBackdrop(artwork, accent, Modifier.fillMaxSize())
        var footerHeightPx by remember { mutableStateOf(0) }
        val controlsHeightPx = with(density) { controlHeight.roundToPx() }
        // The stage: the disc and its arm fill the window; the deck below clamps the disc's radius.
        Box(Modifier.fillMaxSize().onGloballyPositioned { stageCoords = it }) {
            VinylDisc(
                artwork = artwork,
                trackKey = trackKey,
                style = remember { VinylAppearance() },
                palette = accent,
                spin = player.isPlaying,
                shown = shown,
                seeking = { false },
                modifier = Modifier.fillMaxSize(),
                mountTopInset = topInset,
                maxDiscBottom = maxDiscBottom,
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
                mountTopInset = topInset,
                maxDiscBottom = maxDiscBottom,
                isPlaying = player.isPlaying,
            )
            if (sheet.progress.value > 0.01f) {
                Box(
                    Modifier.fillMaxWidth().height(80.dp).background(
                        Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f * sheet.progress.value), Color.Transparent)),
                    ),
                )
            }
        }

        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.weight(1f))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(controlHeight)
                    .padding(start = 20.dp, end = 14.dp)
                    .onGloballyPositioned { coords ->
                        val root = stageCoords
                        if (root != null && root.isAttached && coords.isAttached) {
                            val top = root.localPositionOf(coords, Offset.Zero).y
                            maxDiscBottom = (top - clearance).coerceAtLeast(1f)
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    Modifier.weight(1f).align(Alignment.Bottom).padding(bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        item?.titleText.orEmpty(),
                        style = Au.type.playerHeadline,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        item?.artistText.orEmpty(),
                        style = Au.type.small,
                        color = accent.copy(alpha = 0.74f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // The 32 dp strip the reference reserves for the current lyric line, in every pane.
                    Box(Modifier.fillMaxWidth().height(32.dp).clipToBounds(), contentAlignment = Alignment.CenterStart) {
                        PlayerSlots.lyricLine?.let { slot -> slot(player, {}, Modifier.fillMaxWidth()) }
                    }
                }
                Column {
                    VinylPill(AuIcons.More, "More", onClick = onMore)
                    VinylPill(
                        if (liked) AuIcons.HeartFilled else AuIcons.Heart,
                        "Like",
                        onClick = { item?.let { toggleLike(graph, it, liked) } },
                    )
                    VinylPill(AuIcons.Previous, "Previous", enabled = player.hasPrevious) { player.previous() }
                    VinylPill(if (player.isPlaying) AuIcons.Pause else AuIcons.Play, "Play") { player.playPauseOrReplay() }
                    VinylPill(AuIcons.SkipNext, "Next", enabled = player.hasNext) { player.next() }
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { footerHeightPx = it.height }
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                VolumeRow(player, stagedInk(accent), Modifier.fillMaxWidth(), ios = Au.look.iosMotion)
                Spacer(Modifier.height(6.dp))
                // the queue dock this app draws at the bottom stays reachable: leave its 65 dp and the nav bar clear
                Spacer(Modifier.height(65.dp + navInset))
            }
        }

        // The rotate control floats above the deck's foot, as in the reference (it is not part of the pill column:
        // six pills do not fit the deck's 240 dp and the last one was cut off).
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp)
                .offset { IntOffset(0, -(footerHeightPx + controlsHeightPx)) },
        ) {
            VinylPill(Icons.Rounded.ScreenRotation, "Rotate", onClick = onRotate)
        }

        // The handle strip: 44 dp with the reference's 32 x 3.5 dp grabber; a long press opens the layout picker.
        Box(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .pointerInput(onPickLayout) { detectTapGestures(onLongPress = { onPickLayout() }) },
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(
                Modifier
                    .padding(top = 8.dp)
                    .size(width = 32.dp, height = 3.5.dp)
                    .background(Color.White.copy(alpha = 0.28f), CircleShape),
            )
        }
    }
}
