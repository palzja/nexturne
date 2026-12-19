package com.nocturne.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.feature.LocalPlayerSheet
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.theme.Au
import com.nocturne.music.ui.theme.MenuAnchor
import com.nocturne.music.ui.theme.pressScale

/** Vinyl credits and action rail; volume and optional quality stay in the footer slot. */
@Composable
internal fun VinylControls(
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
        val listener = object : Player.Listener {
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
            // A paused seek does not restart the position sampler, but the times and Previous still update.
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
        val anchor = if (coordinates != null && coordinates.isAttached) {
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
    val playIcon = when {
        player.endedNow() -> AuIcons.Replay
        player.isPlaying -> AuIcons.Pause
        else -> AuIcons.Play
    }
    val menuButton: @Composable () -> Unit = {
        VinylRailButton(
            icon = AuIcons.MoreHoriz,
            label = stringResource(R.string.look_player_menu),
            ink = ink,
            enabled = item != null,
            subtle = true,
            modifier = Modifier.onGloballyPositioned { moreBox[0] = it },
            onClick = more,
        )
    }
    val likeButton: @Composable () -> Unit = {
        VinylRailButton(
            icon = if (liked) AuIcons.HeartFilled else AuIcons.Heart,
            label = stringResource(R.string.look_like),
            ink = ink,
            enabled = item != null,
            subtle = true,
            selected = liked,
            onClick = { if (item != null) toggleLike(graph, item, !liked) },
        )
    }
    val previousButton: @Composable () -> Unit = {
        VinylRailButton(
            icon = AuIcons.Previous,
            label = stringResource(R.string.look_previous),
            ink = ink,
            enabled = canPrevious,
            compactCircle = true,
            onClick = { player.previous() },
        )
    }
    val playButton: @Composable () -> Unit = {
        VinylRailButton(
            icon = playIcon,
            label = stringResource(R.string.look_play_pause),
            ink = ink,
            enabled = ready,
            prominent = true,
            onClick = { player.playPauseOrReplay() },
        )
    }
    val nextButton: @Composable () -> Unit = {
        VinylRailButton(
            icon = AuIcons.Next,
            label = stringResource(R.string.look_next),
            ink = ink,
            enabled = canNext,
            compactCircle = true,
            onClick = { player.next() },
        )
    }
    val orientationButton: @Composable () -> Unit = {
        VinylRailButton(
            icon = if (landscape) AuIcons.FullscreenExit else AuIcons.Fullscreen,
            label = stringResource(if (landscape) R.string.vinyl_portrait else R.string.vinyl_landscape),
            ink = ink,
            enabled = onToggleOrientation != null,
            subtle = true,
            onClick = { onToggleOrientation?.invoke() },
        )
    }

    Column(modifier.fillMaxWidth()) {
        if (landscape) {
            // The landscape pane scrolls as a whole; no fixed-height rail squeezes the credits.
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CompositionLocalProvider(LocalContentColor provides ink.ink, LocalTextStyle provides Au.type.item) {
                    title()
                }
                CompositionLocalProvider(LocalContentColor provides ink.ink, LocalTextStyle provides Au.type.label) {
                    lyricLine()
                }
                VinylTimeRow(currentPosition, player.durationMs, ink)
            }
            Spacer(Modifier.height(8.dp))
            // Six 48 dp targets and five 4 dp gaps occupy 308 dp, without overlapping touches.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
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
            // Six 48 dp targets plus five 2 dp gaps need 298 dp without overlapping touches.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(if (compact) 156.dp else 298.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(
                    Modifier.weight(1f).fillMaxHeight().padding(end = 16.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    // Credits stay below the overlapping disc; the three lyric lines fill the lower-left area.
                    CompositionLocalProvider(LocalContentColor provides ink.ink, LocalTextStyle provides Au.type.item) {
                        title()
                    }
                    Spacer(Modifier.height(if (compact) 2.dp else 12.dp))
                    Box(Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = Alignment.BottomStart) {
                        CompositionLocalProvider(LocalContentColor provides ink.ink, LocalTextStyle provides Au.type.label) {
                            lyricLine()
                        }
                    }
                    Spacer(Modifier.height(if (compact) 2.dp else 10.dp))
                    VinylTimeRow(currentPosition, player.durationMs, ink)
                }
                if (compact) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            orientationButton()
                            menuButton()
                            likeButton()
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            previousButton()
                            playButton()
                            nextButton()
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        orientationButton()
                        menuButton()
                        likeButton()
                        previousButton()
                        playButton()
                        nextButton()
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        footer()
    }
}

/** Read only rounded seconds, so the credits and controls do not recompose on each 100 ms position tick. */
@Composable
private fun VinylTimeRow(position: State<Long>, duration: Long, ink: PlayerInk) {
    val times by remember(position, duration) {
        derivedStateOf {
            val elapsedSeconds = position.value / 1_000L
            val remainingSeconds = if (duration > 0L) (duration - position.value).coerceAtLeast(0L) / 1_000L else null
            elapsedSeconds to remainingSeconds
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatTime(times.first * 1_000L), style = Au.type.caption, color = ink.sub)
        times.second?.let { Text("-" + formatTime(it * 1_000L), style = Au.type.caption, color = ink.sub) }
    }
}

/** A theme-ink translucent circle with a full 48 dp button target and explicit disabled semantics. */
@Composable
private fun VinylRailButton(
    icon: ImageVector,
    label: String,
    ink: PlayerInk,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    prominent: Boolean = false,
    subtle: Boolean = false,
    compactCircle: Boolean = false,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val active = selected == true
    val discColor = when {
        prominent -> ink.button.copy(alpha = if (enabled) 0.96f else 0.30f)
        active -> ink.button.copy(alpha = 0.16f)
        subtle -> Color.Transparent
        else -> ink.button.copy(alpha = if (enabled) 0.12f else 0.05f)
    }
    val iconTint = when {
        prominent -> ink.onButton
        active -> ink.button
        subtle -> ink.ink.copy(alpha = 0.68f)
        else -> ink.button
    }
    val visual = when {
        prominent -> 48.dp
        compactCircle -> 40.dp
        else -> 34.dp
    }
    val glyph = when {
        prominent -> 26.dp
        compactCircle -> 22.dp
        else -> 20.dp
    }
    Box(
        modifier
            .size(48.dp)
            .pressScale(interactions, normal = 0.9f)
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
                .size(visual)
                .background(discColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                label,
                tint = iconTint.copy(alpha = if (enabled) iconTint.alpha else iconTint.alpha * 0.38f),
                modifier = Modifier.size(glyph),
            )
        }
    }
}
