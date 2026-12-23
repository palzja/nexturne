/*
 * The landscape poster skin, from ReChord's AlternateNowPlaying.kt (GPL-3.0, see licenses/components.json): the picture
 * fills the left pane edge to edge with its rim curving down the inner edge (gutter 42 dp, times at the rim's ends), and
 * the right column carries the credits, the sung line, the transport pills, the quality line and the volume, in that
 * order, above the band the queue dock needs.
 */
package com.nocturne.music.ui.player.poster

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import com.nocturne.music.AppGraph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.player.PlayerSheetState
import com.nocturne.music.ui.player.landscapeFooterBottom
import com.nocturne.music.ui.player.staged.StagedLandscapeColumn
import com.nocturne.music.ui.player.rememberPositionState
import com.nocturne.music.ui.player.vinyl.VinylBackdrop
import com.nocturne.music.ui.player.vinyl.capsuleInk
import com.nocturne.music.ui.player.vinyl.coverAccent
import com.nocturne.music.ui.player.vinyl.pillInk
import com.nocturne.music.ui.player.vinyl.stagedInk
import com.nocturne.music.ui.theme.Au

@Composable
internal fun PosterSkinLandscape(
    player: PlayerConnection,
    graph: AppGraph,
    sheet: PlayerSheetState,
    item: MediaItem?,
    onPickLayout: () -> Unit,
    onMore: () -> Unit,
    onRotate: () -> Unit,
    onOpenLyrics: () -> Unit,
    lyricsOpen: Boolean,
    /** The staged dock, hosted by the column at the reference's place. */
    dock: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val accent = coverAccent()
    val darkTheme = Au.colors.dark
    val ink = stagedInk(accent, darkTheme = true)
    val glyph = pillInk(accent, darkTheme = true)
    val capsule = capsuleInk(accent, darkTheme = true)
    val position by rememberPositionState(player)
    val duration = player.durationMs
    val shown: () -> Float = { if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f }
    val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    // the reference keeps the status bar in landscape and starts the column below it (AN:933-936)
    val statusInset = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
    val artwork = item?.mediaMetadata?.artworkUri?.toString()
    val trackKey = item?.mediaId.orEmpty()
    var expand by remember { mutableStateOf(0f) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < 680.dp
        val short = maxHeight < 420.dp
        val leftWidth = maxWidth * if (narrow) 0.45f else 0.50f
        VinylBackdrop(artwork, accent, Modifier.fillMaxSize())
        Row(Modifier.fillMaxSize()) {
                // the picture is full-bleed in its pane; the rim runs down its inner edge
                PosterCard(
                    shown = shown,
                    durationMs = duration,
                    isPlaying = player.isPlaying,
                    trackKey = trackKey,
                    reduced = false,
                    ink = ink.ink,
                    curveHeight = 0.dp,
                    seekFooter = 0.dp,
                    onScrub = { f -> if (duration > 0L) player.seekTo((f * duration).toLong()) },
                    onFinish = {},
                    onCancel = {},
                    onSeekExpand = { expand = it },
                    modifier = Modifier.width(leftWidth).fillMaxHeight(),
                    sideways = true,
                ) {
                    AsyncImage(
                        model = artwork,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                StagedLandscapeColumn(
                    player = player,
                    graph = graph,
                    item = item,
                    ink = ink,
                    glyph = glyph,
                    capsule = capsule,
                    lyricsOpen = lyricsOpen,
                    short = short,
                    dockBottom = bottomInset + landscapeFooterBottom(short),
                    dock = dock,
                    onMore = onMore,
                    onRotate = onRotate,
                    onOpenLyrics = onOpenLyrics,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(
                            start = if (narrow) 8.dp else 14.dp,
                            end = if (narrow) 10.dp else 18.dp,
                            top = statusInset + 24.dp,
                        ),
                )
            }
    }
}
