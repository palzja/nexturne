package com.nocturne.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.feature.LocalPlayerSheet
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.icons.PlayerSkinIcons
import com.nocturne.music.ui.theme.Au
import com.nocturne.music.ui.theme.MenuAnchor
import com.nocturne.music.ui.theme.pressScale

/**
 * The staged player's controls: credits on the left, a rail of pills on the right, and the footer under both.
 *
 * Shared by every staged skin (Vinyl, Poster, and the ones added after it), so all of them put the same button at the
 * same place with the same size; only the stage above them changes. The pill numbers are the reference player's:
 * a 52 dp wide pill whose height is 92 % of that (47.84 dp), a 46 × 38.84 dp capsule inside it filled with the
 * artwork accent at 13 % alpha, no gap between pills in the column, and the menu → like → previous → play → next
 * order from top to bottom. There is no scrubber row here: a staged skin seeks through its own stage (the tonearm on
 * vinyl, the rim on poster).
 */
@Composable
internal fun StagedControls(
    player: PlayerConnection,
    graph: AppGraph,
    item: MediaItem?,
    ink: PlayerInk,
    compact: Boolean,
    landscape: Boolean,
    onToggleOrientation: (() -> Unit)?,
    onMore: (MenuAnchor?) -> Unit,
    title: @Composable () -> Unit,
    lyricLine: @Composable () -> Unit,
    footer: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val liked = rememberLiked(graph, item)
    val position = rememberPositionState(player, paused = LocalPlayerSheet.current?.hidden)
    val controller = player.controller
    var positionChanges by remember(controller) { mutableIntStateOf(0) }
    DisposableEffect(controller) {
        val listener =
            object : Player.Listener {
                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                    positionChanges++
                }
            }
        controller?.addListener(listener)
        onDispose { controller?.removeListener(listener) }
    }
    val currentPosition = remember(position, controller) {
        derivedStateOf {
            val sampled = position.value
            // A paused seek does not restart the position sampler, but Previous still has to see the new place.
            (if (positionChanges > 0) player.positionMs() else sampled).coerceAtLeast(0L)
        }
    }
    val canRestart by remember(currentPosition) { derivedStateOf { currentPosition.value > 3_000L } }
    val ready = item != null && player.controller != null
    val canPrevious = ready && (player.hasPreviousNow() || canRestart)
    val canNext = ready && player.hasNextNow()
    val moreBox = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val more: () -> Unit = {
        val coordinates = moreBox[0]
        val anchor =
            if (coordinates != null && coordinates.isAttached) {
                val topLeft = coordinates.positionOnScreen()
                MenuAnchor(
                    topLeft.x,
                    topLeft.y,
                    topLeft.x + coordinates.size.width,
                    topLeft.y + coordinates.size.height,
                )
            } else {
                null
            }
        onMore(anchor)
    }
    val playIcon =
        when {
            player.endedNow() -> PlayerSkinIcons.Play
            player.isPlaying -> PlayerSkinIcons.Pause
            else -> PlayerSkinIcons.Play
        }

    val orientationButton: @Composable () -> Unit = {
        StagedPill(
            icon = Icons.Rounded.ScreenRotation,
            label = stringResource(if (landscape) R.string.vinyl_portrait else R.string.vinyl_landscape),
            ink = ink,
            enabled = onToggleOrientation != null,
            onClick = { onToggleOrientation?.invoke() },
        )
    }
    val menuButton: @Composable () -> Unit = {
        StagedPill(
            icon = Icons.Rounded.MoreHoriz,
            label = stringResource(R.string.look_player_menu),
            ink = ink,
            enabled = item != null,
            modifier = Modifier.onGloballyPositioned { moreBox[0] = it },
            onClick = more,
        )
    }
    val likeButton: @Composable () -> Unit = {
        StagedPill(
            icon = if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            label = stringResource(R.string.look_like),
            ink = ink,
            enabled = item != null,
            selected = liked,
            onClick = { if (item != null) toggleLike(graph, item, !liked) },
        )
    }
    val previousButton: @Composable () -> Unit = {
        StagedPill(
            icon = PlayerSkinIcons.Previous,
            label = stringResource(R.string.look_previous),
            ink = ink,
            enabled = canPrevious,
            drawable = true,
            onClick = { player.previous() },
        )
    }
    val playButton: @Composable () -> Unit = {
        StagedPill(
            icon = playIcon,
            label = stringResource(R.string.look_play_pause),
            ink = ink,
            enabled = ready,
            drawable = true,
            onClick = { player.playPauseOrReplay() },
        )
    }
    val nextButton: @Composable () -> Unit = {
        StagedPill(
            icon = PlayerSkinIcons.Next,
            label = stringResource(R.string.look_next),
            ink = ink,
            enabled = canNext,
            drawable = true,
            onClick = { player.next() },
        )
    }

    Column(modifier.fillMaxWidth()) {
        if (landscape) {
            // The landscape pane scrolls as a whole, so the controls become one row instead of a rail.
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CompositionLocalProvider(LocalContentColor provides ink.ink, LocalTextStyle provides Au.type.item) {
                    title()
                }
                LyricSlot(ink) { lyricLine() }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                previousButton()
                playButton()
                nextButton()
                likeButton()
                menuButton()
                orientationButton()
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom),
                ) {
                    CompositionLocalProvider(LocalContentColor provides ink.ink, LocalTextStyle provides Au.type.item) {
                        title()
                    }
                    LyricSlot(ink) { lyricLine() }
                }
                if (compact) {
                    // Two shorter columns instead of a rail that would not fit beside the credits.
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            menuButton()
                            likeButton()
                            previousButton()
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            playButton()
                            nextButton()
                        }
                    }
                } else {
                    // five pills, as the reference stacks them; the rotate pill moved to the corner of the stage
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        menuButton()
                        likeButton()
                        previousButton()
                        playButton()
                        nextButton()
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) { footer() }
        Spacer(Modifier.height(6.dp))
    }
}

/** The 32 dp lyric line under the credits, in the accent ink the reference uses for it. */
@Composable
private fun LyricSlot(ink: PlayerInk, line: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().height(32.dp), contentAlignment = Alignment.CenterStart) {
        CompositionLocalProvider(LocalContentColor provides ink.ink, LocalTextStyle provides Au.type.label) {
            line()
        }
    }
}

/**
 * One pill of the rail: a 52 dp wide, 47.84 dp tall touch target whose 46 × 38.84 dp capsule is the artwork accent at
 * 13 % alpha. Transport glyphs are drawn at 22 dp and the vector icons at 23 dp, as the reference sizes them.
 */
@Composable
private fun StagedPill(
    icon: ImageVector,
    label: String,
    ink: PlayerInk,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    drawable: Boolean = false,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val active = selected == true
    val capsule = when {
        active -> ink.button.copy(alpha = 0.22f)
        enabled -> ink.button.copy(alpha = 0.13f)
        else -> ink.button.copy(alpha = 0.05f)
    }
    val iconSize: Dp = if (drawable) 22.dp else 23.dp
    Box(
        modifier
            .width(PillWidth)
            .height(pillHeight())
            .pressScale(interactions, normal = 0.84f)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactions,
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { if (selected != null) this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .width(PillWidth - 6.dp)
                .height(pillHeight() - 9.dp)
                .background(capsule, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                label,
                tint = ink.button.copy(alpha = if (enabled) ink.button.alpha else ink.button.alpha * 0.32f),
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** 52 dp wide pill; the capsule inside leaves 3 dp either side. */
private val PillWidth = 52.dp

/** The reference's pill height: 92 % of its width, clamped between 38 and 48 dp. */
private fun pillHeight(): Dp = (PillWidth.value * 0.92f).coerceIn(38f, 48f).dp
