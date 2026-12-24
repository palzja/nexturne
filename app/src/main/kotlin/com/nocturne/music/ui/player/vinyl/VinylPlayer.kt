/*
 * The portrait vinyl skin: the record and its arm fill the stage, and the shared portrait deck below carries the
 * credits, the sung line, the pill column, the volume row and the dock's band (staged/StagedPortraitDeck.kt).
 * The geometry comes from ReChord's own VinylRecord.kt through vinyl/RecordGeometry.kt; the disc is clamped so it
 * never reaches the deck.
 */
package com.nocturne.music.ui.player.vinyl

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import com.nocturne.music.AppGraph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.player.PlayerSheetState
import com.nocturne.music.ui.player.rememberPositionState
import com.nocturne.music.ui.player.staged.StagedPortraitDeck
import com.nocturne.music.ui.theme.Au

@Composable
internal fun VinylPlayer(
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
    val accent = coverAccent()
    val ink = stagedInk(accent, darkTheme = true)
    val glyph = pillInk(accent, darkTheme = true)
    val capsule = capsuleInk(accent, darkTheme = true)
    val disc by graph.prefs.state(com.nocturne.music.feature.appearance.NowPlayingPrefs.Disc)
    val style =
        remember(disc) {
            VinylAppearance(
                finish = if (disc == com.nocturne.music.feature.appearance.VinylDisc.PICTURE) VinylFinish.PICTURE_DISC else VinylFinish.PLAIN,
            )
        }
    val position by rememberPositionState(player)
    val duration = player.durationMs
    val shown: () -> Float = { if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f }
    val topInset = WindowInsets.statusBars.getTop(density)
    val clearance = with(density) { 8.dp.toPx() }
    val artwork = item?.mediaMetadata?.artworkUri?.toString()
    val trackKey = item?.mediaId.orEmpty()

    StagedPortraitDeck(
        player = player,
        graph = graph,
        item = item,
        ink = ink,
        glyph = glyph,
        capsule = capsule,
        sheetProgress = { sheet.progress.value },
        vinyl = true,
        onPickLayout = onPickLayout,
        onMore = onMore,
        onRotate = onRotate,
        onOpenLyrics = onOpenLyrics,
        backdrop = { VinylBackdrop(artwork, accent, Modifier.fillMaxSize()) },
    ) { stageModifier, _ ->
        BoxWithConstraints(stageModifier) {
            // the deck starts right under the stage, so the disc is clamped 8 dp above it
            val maxDiscBottom = constraints.maxHeight - clearance
            VinylDisc(
                artwork = artwork,
                trackKey = trackKey,
                style = style,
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
        }
    }
}
