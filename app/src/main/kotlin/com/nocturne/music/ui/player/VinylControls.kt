package com.nocturne.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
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
    onMore: (MenuAnchor?) -> Unit,
    title: @Composable () -> Unit,
    lyricLine: @Composable () -> Unit,
    footer: @Composable () -> Unit,
) {
    val liked = rememberLiked(graph, item)
    val position = rememberPositionState(player, paused = LocalPlayerSheet.current?.hidden)
    val canRestart by remember(position) { derivedStateOf { position.value > 3_000L } }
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
            onClick = { player.next() },
        )
    }

    Column(Modifier.fillMaxWidth()) {
        // Five 48 dp targets plus four 2 dp gaps need 248 dp without overlapping touches.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(if (compact) 156.dp else 248.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(
                Modifier.weight(1f).fillMaxHeight().padding(end = 16.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.Bottom,
            ) {
                CompositionLocalProvider(LocalContentColor provides ink.ink, LocalTextStyle provides Au.type.item) {
                    title()
                }
                CompositionLocalProvider(LocalContentColor provides ink.sub, LocalTextStyle provides Au.type.label) {
                    lyricLine()
                }
            }
            if (compact) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        menuButton()
                        likeButton()
                        previousButton()
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        playButton()
                        nextButton()
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    menuButton()
                    likeButton()
                    previousButton()
                    playButton()
                    nextButton()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        footer()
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
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val tint = if (selected == true) ink.button else ink.ink
    Box(
        modifier
            .size(48.dp)
            .pressScale(interactions, normal = 0.9f)
            .clip(CircleShape)
            .background(ink.ink.copy(alpha = if (prominent) 0.18f else 0.10f))
            .border(1.dp, ink.ink.copy(alpha = 0.12f), CircleShape)
            .semantics { if (selected != null) this.selected = selected }
            .clickable(
                interactionSource = interactions,
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = tint.copy(alpha = if (enabled) tint.alpha else tint.alpha * 0.38f), modifier = Modifier.size(if (prominent) 28.dp else 24.dp))
    }
}
