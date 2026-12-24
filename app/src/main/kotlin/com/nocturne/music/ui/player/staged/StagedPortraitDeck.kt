/*
 * The portrait staged player: one deck for every skin, the way the reference keeps one portrait player and
 * switches only the stage (AlternateNowPlaying.kt:1350-1490). A skin supplies the stage — the record and its
 * arm, or the poster picture and its band — and this file owns the credits, the sung line, the pill rail, the
 * rotate control, the volume row, the empty badge slot and the band the dock needs.
 *
 * The two skins differ in exactly two parameters: how tall the deck is (the reference's 240/144 dp for the
 * record, `max(86, 75 x fontScale)` for the poster) and where the rotate control sits (in the poster's rail
 * at its top, floating above the record's footer). Everything else is shared, so a third skin — the tape
 * deck — adds a stage and nothing else.
 */
package com.nocturne.music.ui.player.staged

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.media3.common.MediaItem
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.player.PlayerInk
import com.nocturne.music.ui.player.STAGED_DOCK_HEIGHT
import com.nocturne.music.ui.player.VolumeRow
import com.nocturne.music.ui.player.artistText
import com.nocturne.music.ui.player.playPauseOrReplay
import com.nocturne.music.ui.player.rememberLiked
import com.nocturne.music.ui.player.titleText
import com.nocturne.music.ui.player.toggleLike
import com.nocturne.music.ui.player.vinyl.VinylPill
import com.nocturne.music.ui.theme.Au

/** The line the reference keeps under the volume row for its lossless badge, empty here (PC:386-402). */
private val BADGE_SLOT = 30.dp

/** The reference's deck heights: the record's 240 dp, 144 dp under 465 dp of window (AN:658). */
private val VINYL_DECK = 240.dp
private val VINYL_DECK_SHORT = 144.dp

/**
 * Where the skin's own stage is drawn: the record and arm, or the poster and its band. The float is the stage's
 * bottom limit in pixels (the top of the credits column less 8 dp, as the reference measures it), or null until it
 * has been measured; only a stage that fills the window behind the deck (the tape deck) uses it.
 */
typealias StagedStage = @Composable (Modifier, Float?) -> Unit

/** The last measured stage bottom per stage size, so a skin does not jump on its first frame (AN:771). */
private val lastStageBottom = HashMap<Long, Float>()

/**
 * The portrait player body. [vinyl] only selects the reference's two branches — the deck's height and where
 * the rotate control lives; [stage] is the skin. [overlayStage] draws the stage full-screen behind the deck instead
 * of in the space above it, the way the reference draws the record and the reels; [lyricAlpha] fades the sung line
 * while a tape deck reload still holds the previous song's title.
 */
@Composable
internal fun StagedPortraitDeck(
    player: PlayerConnection,
    graph: AppGraph,
    item: MediaItem?,
    ink: PlayerInk,
    glyph: Color,
    capsule: Color,
    sheetProgress: () -> Float,
    vinyl: Boolean,
    onPickLayout: () -> Unit,
    onMore: () -> Unit,
    onRotate: () -> Unit,
    onOpenLyrics: () -> Unit,
    modifier: Modifier = Modifier,
    overlayStage: Boolean = false,
    lyricAlpha: () -> Float = { 1f },
    creditsAlpha: () -> Float = { 1f },
    /** The whole window behind everything: the skin's blurred cover. */
    backdrop: @Composable () -> Unit,
    stage: StagedStage,
) {
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val liked = rememberLiked(graph, item)
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    val origin =
        player.queueTitle?.takeIf { it.isNotBlank() }
            ?: item?.mediaMetadata?.albumTitle?.toString()?.takeIf { it.isNotBlank() }
    var footerHeightPx by remember { mutableIntStateOf(0) }
    // the footer already reserves the dock's band inside itself (the Spacer at its end), so the rail is
    // lifted by the footer alone: adding the band again put the rail and the rotate pill ~100 dp too high
    val railLiftPx = footerHeightPx
    var rootTopPx by remember { mutableIntStateOf(0) }
    var creditsTopPx by remember { mutableIntStateOf(0) }

    BoxWithConstraints(
        modifier.fillMaxSize().onGloballyPositioned { rootTopPx = it.positionInRoot().y.roundToInt() },
    ) {
        backdrop()
        val compactDeck = maxHeight < 465.dp
        val deckHeight = if (vinyl) (if (compactDeck) VINYL_DECK_SHORT else VINYL_DECK) else maxOf(86.dp, 75.dp * fontScale)
        val sizeKey = (maxWidth.value.roundToInt().toLong() shl 32) or (maxHeight.value.roundToInt().toLong() and 0xFFFFFFFFL)
        val clearancePx = with(density) { 8.dp.toPx() }
        val measured = if (creditsTopPx > 0) creditsTopPx - rootTopPx - clearancePx else 0f
        val stageBottom: Float? = if (measured > 1f) measured else lastStageBottom[sizeKey]?.takeIf { it > 1f }
        LaunchedEffect(sizeKey, measured) { if (measured > 1f) lastStageBottom[sizeKey] = measured }
        // the reference draws the record and the reels behind the deck, so a skin that asks for it gets the whole
        // window; the deck column then starts with a spacer where the stage used to sit
        if (overlayStage) stage(Modifier.fillMaxSize(), stageBottom)
        Column(Modifier.fillMaxSize()) {
            // the stage takes what the deck leaves
            if (overlayStage) Spacer(Modifier.weight(1f).fillMaxWidth()) else stage(Modifier.weight(1f).fillMaxWidth(), stageBottom)
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(deckHeight)
                    .padding(start = 20.dp, end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    Modifier
                        .weight(1f)
                        .align(Alignment.Bottom)
                        .padding(bottom = if (vinyl) 10.dp else 0.dp)
                        .onGloballyPositioned { creditsTopPx = it.positionInRoot().y.roundToInt() }
                        .pointerInput(onPickLayout) { detectTapGestures(onLongPress = { onPickLayout() }) },
                    verticalArrangement = Arrangement.spacedBy(if (vinyl) 6.dp else 4.dp),
                ) {
                    Text(
                        item?.titleText.orEmpty(),
                        style = Au.type.playerHeadline.copy(lineHeight = 32.sp),
                        color = ink.ink,
                        maxLines = if (vinyl) 1 else 2,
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
                    if (vinyl) {
                        // the record's own band for the sung line, 38 dp (32 dp cut the descenders)
                        Box(
                            Modifier.fillMaxWidth().height(38.dp).graphicsLayer { alpha = lyricAlpha() },
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            StagedLyrics(player, ink.ink, onOpenLyrics, Modifier.fillMaxWidth(), maxLines = 1)
                        }
                    }
                }
                if (vinyl) {
                    // a 144 dp deck holds three pills, so the reference splits them into two columns there
                    // (AN:1433-1437); a 240 dp deck holds all five in one column
                    val menu = @Composable { VinylPill(AuIcons.More, "More", tint = glyph, capsule = capsule, onClick = onMore) }
                    val like = @Composable {
                        VinylPill(
                            if (liked) AuIcons.HeartFilled else AuIcons.Heart,
                            "Like",
                            tint = glyph,
                            capsule = capsule,
                            onClick = { item?.let { toggleLike(graph, it, liked) } },
                        )
                    }
                    val previous = @Composable {
                        VinylPill(AuIcons.Previous, "Previous", tint = glyph, capsule = capsule, enabled = player.hasPrevious) { player.previous() }
                    }
                    val play = @Composable {
                        VinylPill(if (player.isPlaying) AuIcons.Pause else AuIcons.Play, "Play", tint = glyph, capsule = capsule) { player.playPauseOrReplay() }
                    }
                    val next = @Composable {
                        VinylPill(AuIcons.SkipNext, "Next", tint = glyph, capsule = capsule, enabled = player.hasNext) { player.next() }
                    }
                    if (compactDeck) {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            Column { menu(); like(); previous() }
                            Column(Modifier.align(Alignment.Bottom)) { play(); next() }
                        }
                    } else {
                        Column { menu(); like(); previous(); play(); next() }
                    }
                } else {
                    // the poster puts its rail at the bottom end of the screen instead (see below)
                    Spacer(Modifier.padding(end = 52.dp))
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { footerHeightPx = it.size.height }
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                VolumeRow(player, ink, Modifier.fillMaxWidth(), ios = Au.look.iosMotion)
                Spacer(Modifier.height(BADGE_SLOT))
                Spacer(Modifier.height(STAGED_DOCK_HEIGHT + navInset))
            }
        }

        // the poster's rail: rotate at its top, then menu, like, previous, play, next (AN:1475)
        if (!vinyl) {
            Column(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp)
                    .offset { IntOffset(0, -railLiftPx) },
            ) {
                VinylPill(Icons.Rounded.ScreenRotation, "Rotate", tint = glyph, capsule = capsule, onClick = onRotate)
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
            }
        } else {
            // the record floats its rotate control above the footer (AN:1477-1489)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp)
                    .offset { IntOffset(0, -(railLiftPx + deckHeight.roundToPx())) },
            ) {
                VinylPill(Icons.Rounded.ScreenRotation, "Rotate", tint = glyph, capsule = capsule, onClick = onRotate)
            }
            // the handle strip: 44 dp with the reference's 32 x 3.5 dp grabber, a long press opens the picker
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .pointerInput(onPickLayout) { detectTapGestures(onLongPress = { onPickLayout() }) },
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(
                    Modifier
                        .padding(top = 8.dp)
                        .size(width = 32.dp, height = 3.5.dp)
                        .background(Color.White.copy(alpha = 0.28f), CircleShape),
                )
            }
        }

        // the status scrim over the stage while the sheet is open
        if (sheetProgress() > 0.01f) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(80.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.45f * sheetProgress()), Color.Transparent),
                        ),
                    ),
            )
        }
    }
}
