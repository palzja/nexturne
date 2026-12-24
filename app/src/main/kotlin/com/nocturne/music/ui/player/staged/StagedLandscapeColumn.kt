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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.feature.lyrics.LandscapeLyricsPane
import com.nocturne.music.graph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.player.PlayerInk
import com.nocturne.music.ui.player.VolumeRow
import com.nocturne.music.ui.player.artistText
import com.nocturne.music.ui.player.playPauseOrReplay
import com.nocturne.music.ui.player.rememberLiked
import com.nocturne.music.ui.player.titleText
import com.nocturne.music.ui.player.toggleLike
import com.nocturne.music.ui.player.vinyl.AdaptivePillRow
import com.nocturne.music.ui.player.vinyl.VinylPill
import com.nocturne.music.ui.theme.Au

/**
 * The line the reference keeps under the volume row for its lossless badge, empty here: the slot is held so
 * the volume and the dock sit where the reference puts them (PlayerControls.kt:386-402).
 */
private val BADGE_SLOT = 30.dp

/**
 * The column beside the picture. [short] is the reference's `shortLandscape` (under 420 dp of height) and drives the
 * 2/4 dp block spacing; [dock] is the staged action row, drawn at the foot of this column above [dockBottom], which is
 * the navigation inset plus the reference's footer padding.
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
    /** The band under the dock: the navigation inset plus the reference's footer padding. */
    dockBottom: Dp,
    /** The staged dock, hosted at the foot of this column the way the reference hosts its action row. */
    dock: @Composable () -> Unit,
    onMore: () -> Unit,
    onRotate: () -> Unit,
    onOpenLyrics: () -> Unit,
    modifier: Modifier = Modifier,
    /** Fades the sung line while a tape deck reload still holds the previous song's title. */
    lyricAlpha: () -> Float = { 1f },
    /** Fades the title and artist as a tape deck reload lifts the old reels off and lands the new ones. */
    creditsAlpha: () -> Float = { 1f },
) {
    val liked = rememberLiked(graph, item)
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
                        style = Au.type.playerHeadline.copy(lineHeight = 32.sp),
                        color = ink.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.graphicsLayer { alpha = creditsAlpha() },
                    )
                    Text(
                        item?.artistText.orEmpty(),
                        style = Au.type.small.copy(fontWeight = FontWeight.Normal),
                        color = ink.ink.copy(alpha = 0.74f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.graphicsLayer { alpha = creditsAlpha() },
                    )
                    if (origin != null) {
                        Text(
                            stringResource(R.string.look_playing_from, origin),
                            style = Au.type.label.copy(shadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 1f), 4f)),
                            color = ink.ink.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    // the sung line takes whatever the credits and the transport leave: the reference's
                    // own slab, one line wrapped to two rows with its short word enlarged
                    Box(Modifier.fillMaxWidth().weight(1f).graphicsLayer { alpha = lyricAlpha() }) {
                        StagedLyrics(player, ink.ink, onOpenLyrics, Modifier.fillMaxSize())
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
                    // the reference's order under the pill row: the stream's own description, then the
                    // volume, then the slot it keeps empty for a lossless badge. The stats line sits on the
                    // volume row with no gap between them, so they are one block rather than two siblings.
                    Column(Modifier.fillMaxWidth()) {
                        StagedStreamLine(player, ink.ink, Modifier.fillMaxWidth())
                        VolumeRow(player, ink, Modifier.fillMaxWidth(), ios = Au.look.iosMotion, minimal = true)
                    }
                    Spacer(Modifier.height(BADGE_SLOT))
                }
            }
        }
        // the reference keeps its action row at the foot of this column, above the navigation bar
        dock()
        Spacer(Modifier.height(dockBottom))
    }
}
