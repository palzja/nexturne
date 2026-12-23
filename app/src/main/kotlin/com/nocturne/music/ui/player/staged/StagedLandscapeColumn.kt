/*
 * The right-hand column of the staged landscape player, shared by every skin so that the poster and the vinyl differ only
 * in their picture: the credits, the sung line, the transport, the volume and the quality line, in the reference's order
 * (AlternateNowPlaying.kt:964-1001, GPL-3.0, see licenses/components.json), and the lyrics pane in their place while it
 * is open. The reference keeps this column in one place and swaps only the pane, which is what this file restores: two
 * skins written separately had drifted into different pill counts, different orders and different gaps.
 */
package com.nocturne.music.ui.player.staged

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import com.nocturne.music.AppGraph
import com.nocturne.music.feature.lyrics.LandscapeLyricsPane
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.player.PlayerInk
import com.nocturne.music.ui.player.QualityLabel
import com.nocturne.music.ui.player.VolumeRow
import com.nocturne.music.ui.player.artistText
import com.nocturne.music.ui.player.playPauseOrReplay
import com.nocturne.music.ui.player.rememberLiked
import com.nocturne.music.ui.player.titleText
import com.nocturne.music.ui.player.toggleLike
import com.nocturne.music.ui.player.vinyl.AdaptivePillRow
import com.nocturne.music.ui.player.vinyl.VinylLyricStrip
import com.nocturne.music.ui.player.vinyl.VinylPill
import com.nocturne.music.ui.theme.Au

/**
 * The column beside the picture. [short] is the reference's `shortLandscape` (under 420 dp of height), [dockInset] the
 * band the dock needs at the window's bottom, reserved here so the picture pane can run past it.
 */
@Composable
internal fun StagedLandscapeColumn(
    player: PlayerConnection,
    graph: AppGraph,
    item: MediaItem?,
    ink: PlayerInk,
    glyph: Color,
    capsule: Color,
    lyricsOpen: Boolean,
    short: Boolean,
    dockInset: Dp,
    onMore: () -> Unit,
    onRotate: () -> Unit,
    onOpenLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val liked = rememberLiked(graph, item)
    val duration = player.durationMs
    val origin =
        player.queueTitle?.takeIf { it.isNotBlank() }
            ?: item?.mediaMetadata?.albumTitle?.toString()?.takeIf { it.isNotBlank() }
    val gap = if (short) 2.dp else 4.dp
    Column(modifier.fillMaxSize()) {
        // the reference keeps the picture and swaps this column: the lyrics take it whole
        AnimatedContent(
            targetState = lyricsOpen,
            transitionSpec = { fadeIn(tween(150, delayMillis = 40)) togetherWith fadeOut(tween(90)) },
            label = "stagedPane",
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) { open ->
            if (open) {
                Box(Modifier.fillMaxSize()) {
                    LandscapeLyricsPane(player, ink.ink, Modifier.fillMaxSize())
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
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
                    // the sung line takes whatever the credits and the transport leave; it keeps the last line through
                    // the instrumentals rather than going blank
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.CenterStart) {
                        VinylLyricStrip(player, ink.ink, Modifier.fillMaxWidth(), onOpenLyrics, holdLast = true)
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
        Spacer(Modifier.height(dockInset))
    }
}
