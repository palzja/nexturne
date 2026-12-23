/*
 * The portrait poster skin, composed from ReChord's AlternateNowPlaying.kt (GPL-3.0, see licenses/components.json):
 * the picture takes the top with its curved rim, this app's lyrics view fills the band under it, and the deck keeps the
 * reference's heights. The pill column is a rail at the bottom end (the reference draws the same five pills there when
 * the layout is not compact).
 */
package com.nocturne.music.ui.player.poster

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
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
import com.nocturne.music.ui.player.vinyl.VinylBackdrop
import com.nocturne.music.ui.player.vinyl.VinylPill
import com.nocturne.music.ui.player.vinyl.capsuleInk
import com.nocturne.music.ui.player.vinyl.coverAccent
import com.nocturne.music.ui.player.vinyl.pillInk
import com.nocturne.music.ui.player.vinyl.stagedInk
import com.nocturne.music.ui.theme.Au

/** The poster skin, portrait: picture with its rim on top, the lyrics under it, the reference's deck at the foot. */
@Composable
internal fun PosterSkin(
    player: PlayerConnection,
    graph: AppGraph,
    sheet: PlayerSheetState,
    item: MediaItem?,
    onPickLayout: () -> Unit,
    onMore: () -> Unit,
    onRotate: () -> Unit,
    onOpenLyrics: () -> Unit,
) {
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val accent = coverAccent()
    val darkTheme = Au.colors.dark
    val ink = stagedInk(accent, darkTheme)
    val glyph = pillInk(accent, darkTheme)
    val capsule = capsuleInk(accent, darkTheme)
    val liked = rememberLiked(graph, item)
    val position by rememberPositionState(player)
    val duration = player.durationMs
    val shown: () -> Float = { if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f }
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val artwork = item?.mediaMetadata?.artworkUri?.toString()
    val trackKey = item?.mediaId.orEmpty()
    var expand by remember { mutableStateOf(0f) }
    var footerHeightPx by remember { mutableStateOf(0) }
    // the band shows this app's lyrics view, whose ticker stays paused unless a player says it is on screen
    DisposableEffect(Unit) {
        com.nocturne.music.ui.player.LyricsBridge.bandVisible = true
        onDispose { com.nocturne.music.ui.player.LyricsBridge.bandVisible = false }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        VinylBackdrop(artwork, accent, Modifier.fillMaxSize())
        // the picture runs under the status bar: the reference's 80 dp scrim keeps the icons readable
        if (sheet.progress.value > 0.01f) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(80.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.45f * sheet.progress.value), Color.Transparent),
                        ),
                    ),
            )
        }
        Column(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val stage = maxHeight
                val compact = stage < 465.dp
                val previousHeight = stage * if (compact) 0.59f else 0.57f
                val curve = (previousHeight - POSTER_SEEK_FOOTER).coerceAtLeast(1.dp)
                val lyricsRoom = minOf(stage * 0.50f, maxOf(112.dp * fontScale, stage * 0.30f))
                val coverHeight = (minOf(stage - lyricsRoom, maxWidth * 1.22f + POSTER_SEEK_FOOTER) - POSTER_SEEK_FOOTER)
                    .coerceAtLeast(1.dp)
                // the rim needs room for its touch radius, the timestamp and a little text clearance
                val seekFooter = (9.dp + maxOf(23.dp, 16.dp * fontScale) + 4.dp - coverHeight * 0.05f).coerceAtLeast(8.dp)
                Column(Modifier.fillMaxSize()) {
                    PosterCard(
                        shown = shown,
                        durationMs = duration,
                        isPlaying = player.isPlaying,
                        trackKey = trackKey,
                        reduced = false,
                        ink = ink.ink,
                        curveHeight = curve,
                        seekFooter = seekFooter,
                        onScrub = { f -> if (duration > 0L) player.seekTo((f * duration).toLong()) },
                        onFinish = {},
                        onCancel = {},
                        onSeekExpand = { expand = it },
                        modifier = Modifier.fillMaxWidth().height(coverHeight + seekFooter),
                    ) {
                        AsyncImage(
                            model = artwork,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            // the reference keeps the band at 20 dp, and 72 dp at the end where its pill rail sits
                            .padding(start = 20.dp, end = if (compact) 20.dp else 72.dp)
                            .clipToBounds()
                            .graphicsLayer { translationY = expand * 14.dp.toPx() },
                    ) {
                        // the reference's own block, the same one the landscape column draws, rather than
                        // this app's full lyrics view: a long line wraps here instead of being cut mid-word
                        com.nocturne.music.ui.player.staged.StagedLyrics(
                            player,
                            ink.ink,
                            onOpenLyrics,
                            Modifier.fillMaxSize(),
                            maxLines = 3,
                        )
                    }
                }
            }
            // the deck: credits at the left, the reference's 52 dp gap where the rail sits, then the footer
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(maxOf(86.dp, 75.dp * fontScale))
                    .padding(start = 20.dp, end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    Modifier
                        .weight(1f)
                        .pointerInput(onPickLayout) { detectTapGestures(onLongPress = { onPickLayout() }) },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        item?.titleText.orEmpty(),
                        style = Au.type.playerHeadline,
                        color = ink.ink,
                        maxLines = 1,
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
                Spacer(Modifier.width(52.dp))
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { footerHeightPx = it.height }
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                VolumeRow(player, ink, Modifier.fillMaxWidth(), ios = Au.look.iosMotion)
                Spacer(Modifier.height(6.dp))
                Spacer(Modifier.height(STAGED_DOCK_HEIGHT + navInset))
            }
        }

        // the rail: the reference's five pills at the bottom end, above the deck's foot
        Column(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp)
                .offset { IntOffset(0, -footerHeightPx) },
        ) {
            VinylPill(AuIcons.More, "More", tint = glyph, capsule = capsule, onClick = onMore)
            VinylPill(
                if (liked) AuIcons.HeartFilled else AuIcons.Heart,
                "Like",
                tint = glyph,
                capsule = capsule,
                onClick = { item?.let { toggleLike(graph, it, liked) } },
            )
            VinylPill(AuIcons.Previous, "Previous", tint = glyph, capsule = capsule, enabled = player.hasPrevious) { player.previous() }
            VinylPill(if (player.isPlaying) AuIcons.Pause else AuIcons.Play, "Play", tint = glyph, capsule = capsule) { player.playPauseOrReplay() }
            VinylPill(AuIcons.SkipNext, "Next", tint = glyph, capsule = capsule, enabled = player.hasNext) { player.next() }
            VinylPill(Icons.Rounded.ScreenRotation, "Rotate", tint = glyph, capsule = capsule, onClick = onRotate)
        }

        // a long press on the credits opens the layout chooser, as the vinyl handle does
        Box(Modifier.fillMaxWidth())
    }
}
