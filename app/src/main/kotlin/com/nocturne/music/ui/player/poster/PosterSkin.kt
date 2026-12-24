/*
 * The portrait poster skin: the picture with its curved rim on top, the sung line in the band under it, and
 * the shared portrait deck below (staged/StagedPortraitDeck.kt). The geometry is the reference's
 * (AlternateNowPlaying.kt:1229-1239): the rim is the seek bar, the band takes what the picture leaves.
 */
package com.nocturne.music.ui.player.poster

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import com.nocturne.music.AppGraph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.player.LyricsBridge
import com.nocturne.music.ui.player.PlayerSheetState
import com.nocturne.music.ui.player.rememberPositionState
import com.nocturne.music.ui.player.staged.StagedLyrics
import com.nocturne.music.ui.player.staged.StagedPortraitDeck
import com.nocturne.music.ui.player.vinyl.VinylBackdrop
import com.nocturne.music.ui.player.vinyl.capsuleInk
import com.nocturne.music.ui.player.vinyl.coverAccent
import com.nocturne.music.ui.player.vinyl.pillInk
import com.nocturne.music.ui.player.vinyl.stagedInk
import com.nocturne.music.ui.theme.Au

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
    val ink = stagedInk(accent, darkTheme = true)
    val glyph = pillInk(accent, darkTheme = true)
    val capsule = capsuleInk(accent, darkTheme = true)
    val position by rememberPositionState(player)
    val duration = player.durationMs
    val shown: () -> Float = { if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f }
    val artwork = item?.mediaMetadata?.artworkUri?.toString()
    val trackKey = item?.mediaId.orEmpty()
    var expand by remember { mutableFloatStateOf(0f) }
    // the band draws this app's sung line, whose ticker stays paused unless a player says it is on screen
    DisposableEffect(Unit) {
        LyricsBridge.bandVisible = true
        onDispose { LyricsBridge.bandVisible = false }
    }

    StagedPortraitDeck(
        player = player,
        graph = graph,
        item = item,
        ink = ink,
        glyph = glyph,
        capsule = capsule,
        sheetProgress = { sheet.progress.value },
        vinyl = false,
        onPickLayout = onPickLayout,
        onMore = onMore,
        onRotate = onRotate,
        onOpenLyrics = onOpenLyrics,
        backdrop = { VinylBackdrop(artwork, accent, Modifier.fillMaxSize()) },
    ) { stageModifier, _ ->
        BoxWithConstraints(stageModifier) {
            val stage = maxHeight
            val compact = stage < 465.dp
            // the reference's sizing chain, verbatim: the rim's drop, the room the band keeps, the picture's height
            val previousHeight = stage * if (compact) 0.59f else 0.57f
            val curve = (previousHeight - POSTER_SEEK_FOOTER).coerceAtLeast(1.dp)
            val lyricsRoom = minOf(stage * 0.50f, maxOf(112.dp * fontScale, stage * 0.30f))
            val coverHeight = (minOf(stage - lyricsRoom, maxWidth * 1.22f + POSTER_SEEK_FOOTER) - POSTER_SEEK_FOOTER)
                .coerceAtLeast(1.dp)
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
                        .padding(start = 20.dp, end = if (compact) 20.dp else 72.dp)
                        .clipToBounds()
                        .graphicsLayer { translationY = expand * 14.dp.toPx() },
                ) {
                    StagedLyrics(player, ink.ink, onOpenLyrics, Modifier.fillMaxSize(), maxLines = 3)
                }
            }
        }
    }
}
