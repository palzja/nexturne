/*
 * The landscape tape deck skin: the reels own the left pane (45 % of the width under 680 dp, 50 % above it) and are
 * cropped by the pane's edge the way ReChord crops them (AlternateNowPlaying.kt:786-796, TapeDeck.kt:814-829); the
 * credits, the sung line, the transport, the volume and the dock sit in the shared right column.
 */
package com.nocturne.music.ui.player.tape

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import com.nocturne.music.AppGraph
import com.nocturne.music.feature.appearance.NowPlayingPrefs
import com.nocturne.music.feature.appearance.TapeDeckAppearance
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.player.PlayerSheetState
import com.nocturne.music.ui.player.landscapeFooterBottom
import com.nocturne.music.ui.player.rememberPositionState
import com.nocturne.music.ui.player.staged.StagedLandscapeColumn
import com.nocturne.music.ui.player.vinyl.VinylBackdrop
import com.nocturne.music.ui.player.vinyl.capsuleInk
import com.nocturne.music.ui.player.vinyl.coverAccent
import com.nocturne.music.ui.player.vinyl.pillInk
import com.nocturne.music.ui.player.vinyl.stagedInk

@Composable
internal fun TapeLandscape(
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
    val trackKey = item?.mediaId.orEmpty()
    val accent = TapeDeckReloadBackdrop.accent(coverAccent(), trackKey, tapeDeck = true)
    val ink = stagedInk(accent, darkTheme = true)
    val glyph = pillInk(accent, darkTheme = true)
    val capsule = capsuleInk(accent, darkTheme = true)
    val finish by graph.prefs.state(NowPlayingPrefs.TapeDeckFinish)
    val colorMode by graph.prefs.state(NowPlayingPrefs.TapeDeckColorMode)
    val customColor by graph.prefs.state(NowPlayingPrefs.TapeDeckCustomColor)
    val tapeColor by graph.prefs.state(NowPlayingPrefs.TapeDeckTapeColour)
    val coverMode by graph.prefs.state(NowPlayingPrefs.TapeDeckCover)
    val wholeReels by graph.prefs.state(NowPlayingPrefs.TapeDeckWholeReels)
    val levelReels by graph.prefs.state(NowPlayingPrefs.TapeDeckReelsLevel)
    val look = remember(finish, colorMode, customColor, tapeColor, coverMode) {
        TapeDeckAppearance(finish, colorMode, customColor, tapeColor, coverMode)
    }
    val position by rememberPositionState(player)
    val duration = player.durationMs
    val shown: () -> Float = { if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f }
    val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    // the reference keeps the status bar in landscape and starts the column below it (AN:933-936)
    val statusInset = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
    val artwork = item?.mediaMetadata?.artworkUri?.toString()
    val shownItem = TapeDeckReloadBackdrop.captionItem(item, tapeDeck = true)
    val shownArtwork = TapeDeckReloadBackdrop.captionArtwork(artwork, trackKey, tapeDeck = true)
    var seeking by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < 680.dp
        val short = maxHeight < 420.dp
        val leftWidth = maxWidth * if (narrow) 0.45f else 0.50f
        VinylBackdrop(shownArtwork, accent, Modifier.fillMaxSize())
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier.width(leftWidth).fillMaxHeight().clipLandscapeReels(),
                contentAlignment = Alignment.Center,
            ) {
                TapeDeck(
                    artwork = artwork,
                    trackKey = trackKey,
                    palette = accent,
                    spin = player.isPlaying,
                    shown = shown,
                    seeking = { seeking },
                    modifier = Modifier.fillMaxSize(),
                    coastOnPause = true,
                    maxDiscBottom = null,
                    landscape = true,
                    look = look,
                    wholeReels = wholeReels,
                    levelReels = levelReels,
                    item = item,
                )
                TapeDeckScrubber(
                    shown = shown,
                    onScrub = { f -> if (duration > 0L) player.seekTo((f * duration).toLong()) },
                    onFinish = {},
                    onCancel = {},
                    onSeeking = { seeking = it },
                    reduced = false,
                    modifier = Modifier.fillMaxSize(),
                    durationMs = duration,
                    mountTopInset = 0,
                    maxDiscBottom = null,
                    landscape = true,
                    wholeReels = wholeReels,
                    levelReels = levelReels,
                )
            }
            StagedLandscapeColumn(
                player = player,
                graph = graph,
                item = shownItem,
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
                lyricAlpha = { TapeDeckReloadBackdrop.lineAlpha(trackKey, tapeDeck = true) },
                creditsAlpha = { TapeDeckReloadBackdrop.captionAlpha(trackKey, tapeDeck = true) },
            )
        }
    }
}
