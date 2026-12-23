/*
 * The landscape poster skin, from ReChord's AlternateNowPlaying.kt (GPL-3.0, see licenses/components.json): the picture
 * fills the left pane edge to edge with its rim curving down the inner edge (gutter 42 dp, times at the rim's ends), and
 * the right column carries the credits, the sung line, the transport pills, the quality line and the volume, in that
 * order, above the band the queue dock needs.
 */
package com.nocturne.music.ui.player.poster

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import com.nocturne.music.AppGraph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.player.PlayerSheetState
import com.nocturne.music.ui.player.QualityLabel
import com.nocturne.music.ui.player.STAGED_DOCK_HEIGHT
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
    lyricsOpen: Boolean,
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
    val origin = player.queueTitle?.takeIf { it.isNotBlank() } ?: item?.mediaMetadata?.albumTitle?.toString()?.takeIf { it.isNotBlank() }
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
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(start = if (short) 8.dp else 14.dp, end = if (short) 10.dp else 18.dp, top = 44.dp),
                ) {
                    // pane swap: the credits column and the full-height lyrics share this slot
                    AnimatedContent(
                        targetState = lyricsOpen,
                        transitionSpec = { fadeIn(tween(150, delayMillis = 40)) togetherWith fadeOut(tween(90)) },
                        label = "skinPane",
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    ) { open ->
                        if (open) {
                            Box(Modifier.fillMaxSize()) {
                                com.nocturne.music.feature.lyrics.LandscapeLyricsPane(player, ink.ink, Modifier.fillMaxSize())
                            }
                        } else {
                            Column(Modifier.fillMaxSize()) {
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
                                if (origin != null) {
                                    Text(
                                        origin,
                                        style = Au.type.caption,
                                        color = ink.sub.copy(alpha = 0.6f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                // the sung line takes whatever the credits and the transport leave; the reference gives it
                                // that whole space rather than a fixed band
                                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.CenterStart) {
                                    VinylLyricStrip(player, ink.ink, Modifier.fillMaxWidth(), onOpenLyrics)
                                }
                                AdaptivePillRow(buttonCount = 6, modifier = Modifier.fillMaxWidth()) {
                                    VinylPill(AuIcons.Previous, "Previous", tint = glyph, capsule = capsule, enabled = player.hasPrevious) { player.previous() }
                                    VinylPill(if (player.isPlaying) AuIcons.Pause else AuIcons.Play, "Play", tint = glyph, capsule = capsule) { player.playPauseOrReplay() }
                                    VinylPill(AuIcons.SkipNext, "Next", tint = glyph, capsule = capsule, enabled = player.hasNext) { player.next() }
                                    VinylPill(
                                        if (liked) AuIcons.HeartFilled else AuIcons.Heart,
                                        "Like",
                                        tint = glyph,
                                        capsule = capsule,
                                        onClick = { item?.let { toggleLike(graph, it, liked) } },
                                    )
                                    VinylPill(AuIcons.More, "More", tint = glyph, capsule = capsule, onClick = onMore)
                                    VinylPill(Icons.Rounded.ScreenRotation, "Rotate", tint = glyph, capsule = capsule, onClick = onRotate)
                                }
                                VolumeRow(player, ink, Modifier.fillMaxWidth(), ios = Au.look.iosMotion)
                                QualityLabel(
                                    player,
                                    duration,
                                    Au.type.caption,
                                    ink.sub,
                                    Color.Transparent,
                                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                )
                            }
                        }
                    }
                    // the dock only takes room from this column: the picture pane runs to the window's bottom
                    Spacer(Modifier.height(bottomInset + STAGED_DOCK_HEIGHT + 8.dp))
                }
            }
    }
}
