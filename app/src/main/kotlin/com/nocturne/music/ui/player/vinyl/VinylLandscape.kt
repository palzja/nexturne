/*
 * The landscape vinyl player, from ReChord's AlternateNowPlaying.kt (GPL-3.0, see licenses/components.json): the disc
 * owns the left pane (45 % of the width under 680 dp, 50 % above it) and the credits, the like and menu discs, the sung
 * line, the transport and the volume sit in the right column with the reference's insets.
 */
package com.nocturne.music.ui.player.vinyl

import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import com.nocturne.music.AppGraph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.player.PlayerSheetState
import com.nocturne.music.ui.player.landscapeFooterBottom
import com.nocturne.music.ui.player.staged.StagedLandscapeColumn
import com.nocturne.music.ui.player.rememberPositionState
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
    /** The staged dock, hosted by the column at the reference's place. */
    dock: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val accent = coverAccent()
    val darkTheme = Au.colors.dark
    val ink = stagedInk(accent, darkTheme = true)
    val glyph = pillInk(accent, darkTheme = true)
    val capsule = capsuleInk(accent, darkTheme = true)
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
    // the reference keeps the status bar in landscape and starts the column below it (AN:933-936)
    val statusInset = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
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
                        top = statusInset + 44.dp,
                    ),
            )
        }
    }
}
