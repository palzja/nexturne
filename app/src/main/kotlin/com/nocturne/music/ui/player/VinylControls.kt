package com.nocturne.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.feature.LocalPlayerSheet
import com.nocturne.music.feature.appearance.SliderStyle
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.icons.PlayerSkinIcons
import com.nocturne.music.ui.theme.Au
import com.nocturne.music.ui.theme.MenuAnchor
import com.nocturne.music.ui.theme.pressScale

/**
 * The staged player's controls: portrait keeps the credits beside a five-pill rail; landscape stacks the credits,
 * origin caption, lyric line, scrubber and three-glyph transport like the reference player.
 */
@Suppress("UNUSED_PARAMETER")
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
    val source = remember(item?.mediaId, player.queueTitle) {
        player.queueTitle?.takeIf { it.isNotBlank() } ?: item?.mediaMetadata?.albumTitle?.toString()
    }
    val duration = player.durationMs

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

    if (landscape) {
        Column(
            modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.widthIn(max = LandscapePaneMaxWidth).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    CompositionLocalProvider(LocalContentColor provides ink.ink, LocalTextStyle provides Au.type.item) {
                        title()
                    }
                }
                DiscButton(
                    icon = if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    label = stringResource(R.string.look_like),
                    ink = ink,
                    enabled = item != null,
                    selected = liked,
                    onClick = { if (item != null) toggleLike(graph, item, !liked) },
                )
                Spacer(Modifier.width(8.dp))
                DiscButton(
                    icon = Icons.Rounded.MoreHoriz,
                    label = stringResource(R.string.look_player_menu),
                    ink = ink,
                    enabled = item != null,
                    modifier = Modifier.onGloballyPositioned { moreBox[0] = it },
                    onClick = more,
                )
            }
            if (!source.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.look_playing_from, source),
                    style = Au.type.label,
                    color = ink.ink.copy(alpha = 0.55f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.widthIn(max = LandscapePaneMaxWidth).fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(if (compact) 2.dp else 10.dp))
            Box(Modifier.widthIn(max = LandscapePaneMaxWidth)) { LyricSlot(ink) { lyricLine() } }
            PlayerSeekBar(
                progress = { if (duration > 0) position.value.toFloat() / duration else 0f },
                style = SliderStyle.IOS,
                glass = false,
                played = ink.ink,
                unplayed = Color.White.copy(alpha = 0.25f),
                thumb = ink.ink,
                enabled = duration > 0,
                onScrub = {},
                onSeek = { player.seekTo((it * duration).toLong()) },
                modifier = Modifier.widthIn(max = LandscapePaneMaxWidth),
            )
            Spacer(Modifier.height(if (compact) 0.dp else 8.dp))
            Row(
                Modifier.widthIn(max = LandscapePaneMaxWidth).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TransportGlyph(
                    icon = PlayerSkinIcons.Previous,
                    label = stringResource(R.string.look_previous),
                    ink = ink,
                    iconSize = 44.dp,
                    touchSize = 53.dp,
                    enabled = canPrevious,
                    heightScale = 0.85f,
                    onClick = { player.previous() },
                )
                TransportGlyph(
                    icon = playIcon,
                    label = stringResource(R.string.look_play_pause),
                    ink = ink,
                    iconSize = if (compact) 58.dp else 74.dp,
                    touchSize = if (compact) 76.dp else 92.dp,
                    enabled = ready,
                    onClick = { player.playPauseOrReplay() },
                )
                TransportGlyph(
                    icon = PlayerSkinIcons.Next,
                    label = stringResource(R.string.look_next),
                    ink = ink,
                    iconSize = 44.dp,
                    touchSize = 53.dp,
                    enabled = canNext,
                    heightScale = 0.85f,
                    onClick = { player.next() },
                )
            }
            Spacer(Modifier.height(if (compact) 0.dp else 12.dp))
            Box(Modifier.widthIn(max = LandscapePaneMaxWidth).fillMaxWidth()) { footer() }
        }
    } else {
        Column(modifier.fillMaxWidth()) {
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
                    if (!source.isNullOrBlank()) {
                        Text(
                            stringResource(R.string.look_playing_from, source),
                            style = Au.type.label,
                            color = ink.ink.copy(alpha = 0.55f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    LyricSlot(ink) { lyricLine() }
                }
                PillRail(
                    compact = compact,
                    menu = menuButton,
                    like = likeButton,
                    previous = previousButton,
                    play = playButton,
                    next = nextButton,
                )
            }
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) { footer() }
            Spacer(Modifier.height(6.dp))
        }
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

private val LocalPillWidth = compositionLocalOf { 52.dp }

/**
 * ReChord's `PLAYER_MAX_WIDTH` (560 dp). The landscape pane's content stops here instead of stretching to the pane
 * edge, which is what keeps the transport a centred cluster rather than three glyphs pinned to the corners.
 */
private val LandscapePaneMaxWidth = 560.dp

/**
 * Five pills beside the portrait credits, sized to the reference's adaptive row: the width is the available width
 * split five ways, clamped between 36 and 52 dp, and the height is 92 % of it clamped between 38 and 48 dp.
 */
@Composable
private fun PillRail(
    compact: Boolean,
    menu: @Composable () -> Unit,
    like: @Composable () -> Unit,
    previous: @Composable () -> Unit,
    play: @Composable () -> Unit,
    next: @Composable () -> Unit,
) {
    BoxWithConstraints {
        val count = 5
        val gap = if (maxWidth < 290.dp) 2.dp else 4.dp
        val pillWidth = ((maxWidth - gap * (count - 1)) / count).coerceIn(36.dp, 52.dp)
        CompositionLocalProvider(LocalPillWidth provides pillWidth) {
            if (compact) {
                Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Bottom) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(gap)) {
                        menu()
                        like()
                        previous()
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(gap)) {
                        play()
                        next()
                    }
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(gap)) {
                    menu()
                    like()
                    previous()
                    play()
                    next()
                }
            }
        }
    }
}

/** One pill of the rail; the capsule inside leaves 3 dp either side and 4.5 dp above and below. */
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
    val pillWidth = LocalPillWidth.current
    val pillHeight = (pillWidth * 0.92f).coerceIn(38.dp, 48.dp)
    val iconSize: Dp =
        if (drawable) {
            if (pillWidth < 44.dp) 19.dp else 22.dp
        } else {
            if (pillWidth < 44.dp) 20.dp else 23.dp
        }
    val active = selected == true
    val capsule =
        when {
            active -> ink.button.copy(alpha = 0.22f)
            enabled -> ink.button.copy(alpha = 0.13f)
            else -> ink.button.copy(alpha = 0.05f)
        }
    Box(
        modifier
            .width(pillWidth)
            .height(pillHeight)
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
                .width(pillWidth - 6.dp)
                .height(pillHeight - 9.dp)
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

/** Like and menu in the landscape credits row: a 40 dp ink-tinted disc with a 22 dp glyph. */
@Composable
private fun DiscButton(
    icon: ImageVector,
    label: String,
    ink: PlayerInk,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(ink.ink.copy(alpha = 0.12f))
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
        Icon(
            icon,
            label,
            tint = ink.ink.copy(alpha = if (enabled) 1f else 0.32f),
            modifier = Modifier.size(22.dp),
        )
    }
}

/** One glyph of the landscape transport: a touch-sized box with a press-scale and ripple, and the icon inside. */
@Composable
private fun TransportGlyph(
    icon: ImageVector,
    label: String,
    ink: PlayerInk,
    iconSize: Dp,
    touchSize: Dp,
    enabled: Boolean,
    heightScale: Float = 1f,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(touchSize)
            .pressScale(interactions, normal = 0.84f)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactions,
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = ink.ink.copy(alpha = if (enabled) 1f else 0.32f),
            modifier = Modifier
                .size(iconSize)
                .then(if (heightScale != 1f) Modifier.graphicsLayer { scaleY = heightScale } else Modifier),
        )
    }
}
