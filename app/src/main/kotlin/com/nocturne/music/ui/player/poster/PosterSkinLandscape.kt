/*
 * The landscape poster skin (ReChord's AlternateNowPlaying.kt, GPL-3.0, see licenses/components.json): the picture keeps
 * the portrait card and its rim inside the left pane (45 % under 680 dp, 50 % above), the credits, lyrics, transport and
 * volume sit in the right column with the reference's insets. Deviation: the reference turns the rim sideways along the
 * pane's inner edge; this version reuses the portrait rim - same geometry, one code path.
 */
package com.nocturne.music.ui.player.poster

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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import com.nocturne.music.AppGraph
import com.nocturne.music.core.feature.PlayerSlots
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.player.PlayerSheetState
import com.nocturne.music.ui.player.VolumeRow
import com.nocturne.music.ui.player.artistText
import com.nocturne.music.ui.player.playPauseOrReplay
import com.nocturne.music.ui.player.rememberLiked
import com.nocturne.music.ui.player.rememberPositionState
import com.nocturne.music.ui.player.titleText
import com.nocturne.music.ui.player.toggleLike
import com.nocturne.music.ui.player.vinyl.AdaptivePillRow
import com.nocturne.music.ui.player.vinyl.VinylBackdrop
import com.nocturne.music.ui.player.vinyl.VinylLyricStrip
import com.nocturne.music.ui.player.vinyl.VinylPill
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
) {
    val density = LocalDensity.current
    val accent = coverAccent()
    val darkTheme = Au.colors.dark
    val ink = stagedInk(accent, darkTheme)
    val glyph = pillInk(accent, darkTheme)
    val capsule = capsuleInk(accent, darkTheme)
    val liked = rememberLiked(graph, item)
    val position by rememberPositionState(player)
    val duration = player.durationMs
    val shown: () -> Float = { if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f }
    val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    val artwork = item?.mediaMetadata?.artworkUri?.toString()
    val trackKey = item?.mediaId.orEmpty()
    var expand by remember { mutableStateOf(0f) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth < 680.dp
        val short = maxHeight < 420.dp
        val leftWidth = maxWidth * if (narrow) 0.45f else 0.50f
        VinylBackdrop(artwork, accent, Modifier.fillMaxSize())
        // the band shows this app's lyrics view, whose ticker stays paused unless the player says it is on screen
        DisposableEffect(Unit) {
            com.nocturne.music.ui.player.LyricsBridge.shown = true
            onDispose { com.nocturne.music.ui.player.LyricsBridge.shown = false }
        }
        Row(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.width(leftWidth).fillMaxHeight().padding(12.dp)) {
                val stage = maxHeight
                val curve = (stage - POSTER_SEEK_FOOTER).coerceAtLeast(1.dp)
                val seekFooter = (9.dp + maxOf(23.dp, 16.dp * density.fontScale) + 4.dp).coerceAtLeast(8.dp)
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
                    modifier = Modifier.fillMaxSize(),
                ) {
                    AsyncImage(
                        model = artwork,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(start = if (short) 8.dp else 14.dp, end = if (short) 10.dp else 18.dp, top = 44.dp),
            ) {
                // only the credits and the lyrics scroll; the transport and the volume stay put above the dock
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(if (short) 2.dp else 4.dp),
                ) {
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
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(if (short) 180.dp else 240.dp)
                            // the lyrics view puts its source chip 32 dp above its first row
                            .padding(top = 34.dp)
                            .clipToBounds(),
                    ) {
                        val slot = PlayerSlots.lyrics
                        if (slot != null) slot(player, Modifier.fillMaxSize()) else VinylLyricStrip(player, ink.ink, Modifier.fillMaxWidth(), onOpenLyrics)
                    }
                }
                Spacer(Modifier.height(4.dp))
                AdaptivePillRow(buttonCount = 6, modifier = Modifier.fillMaxWidth()) {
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
                VolumeRow(player, ink, Modifier.fillMaxWidth(), ios = Au.look.iosMotion)
                // the queue dock is drawn over the player at the bottom: keep its room out of the scroll
                Spacer(Modifier.height(bottomInset + 65.dp + 14.dp))
            }
        }
    }
}
