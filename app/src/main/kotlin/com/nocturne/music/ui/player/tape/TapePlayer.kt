/*
 * The portrait tape deck skin: the reels fill the window behind the deck, the way ReChord draws its Tape Deck layout
 * (AlternateNowPlaying.kt:1081-1163), and the shared portrait deck carries the credits, the sung line, the pill
 * column, the volume row and the dock's band (staged/StagedPortraitDeck.kt). The deck's bottom limit is the top of
 * the credits column less 8 dp, measured by the deck itself.
 */
package com.nocturne.music.ui.player.tape

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.media3.common.MediaItem
import com.nocturne.music.AppGraph
import com.nocturne.music.feature.appearance.NowPlayingPrefs
import com.nocturne.music.feature.appearance.TapeDeckAppearance
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.player.PlayerSheetState
import com.nocturne.music.ui.player.rememberPositionState
import com.nocturne.music.ui.player.staged.StagedPortraitDeck
import com.nocturne.music.ui.player.vinyl.VinylBackdrop
import com.nocturne.music.ui.player.vinyl.capsuleInk
import com.nocturne.music.ui.player.vinyl.coverAccent
import com.nocturne.music.ui.player.vinyl.pillInk
import com.nocturne.music.ui.player.vinyl.stagedInk

@Composable
internal fun TapePlayer(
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
    val trackKey = item?.mediaId.orEmpty()
    // the reference holds the old song's colour and title while its reels are still on the deck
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
    val topInset = WindowInsets.statusBars.getTop(density)
    val artwork = item?.mediaMetadata?.artworkUri?.toString()
    val shownItem = TapeDeckReloadBackdrop.captionItem(item, tapeDeck = true)
    val shownArtwork = TapeDeckReloadBackdrop.captionArtwork(artwork, trackKey, tapeDeck = true)
    var seeking by remember { mutableStateOf(false) }

    StagedPortraitDeck(
        player = player,
        graph = graph,
        item = shownItem,
        ink = ink,
        glyph = glyph,
        capsule = capsule,
        sheetProgress = { sheet.progress.value },
        vinyl = true,
        onPickLayout = onPickLayout,
        onMore = onMore,
        onRotate = onRotate,
        onOpenLyrics = onOpenLyrics,
        overlayStage = true,
        lyricAlpha = { TapeDeckReloadBackdrop.lineAlpha(trackKey, tapeDeck = true) },
        creditsAlpha = { TapeDeckReloadBackdrop.captionAlpha(trackKey, tapeDeck = true) },
        backdrop = { VinylBackdrop(shownArtwork, accent, Modifier.fillMaxSize()) },
    ) { stageModifier, stageBottom ->
        BoxWithConstraints(stageModifier) {
            TapeDeck(
                artwork = artwork,
                trackKey = trackKey,
                palette = accent,
                spin = player.isPlaying,
                shown = shown,
                seeking = { seeking },
                modifier = Modifier.fillMaxSize(),
                coastOnPause = true,
                maxDiscBottom = stageBottom,
                landscape = false,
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
                mountTopInset = topInset,
                maxDiscBottom = stageBottom,
                landscape = false,
                wholeReels = wholeReels,
                levelReels = levelReels,
            )
        }
    }
}
