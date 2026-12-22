/*
 * The staged pill row, ported from ReChord's AlternateNowPlaying.kt (GPL-3.0, see licenses/components.json).
 *
 * The row divides the width it is given: gap 2 dp under 290 dp else 4 dp, pill width clamped 36..52 dp, height 92 % of
 * it clamped 38..48 dp, capsule inset 6/9 dp, press 0.84. The accent is the playing cover's colour.
 */
package com.nocturne.music.ui.player.vinyl

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nocturne.music.ui.theme.CoverColor

internal val LocalPillWidth = compositionLocalOf { 52.dp }

/** The accent a staged skin paints with: the playing cover's colour, white when there is none. */
@Composable
internal fun coverAccent(): Color = CoverColor.current ?: Color.White

/** One row of pills that divides whatever width it is given (ReChord's AdaptivePlaybackPillRow). */
@Composable
internal fun AdaptivePillRow(
    buttonCount: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier) {
        val count = buttonCount.coerceAtLeast(1)
        val gap = if (maxWidth < 290.dp) 2.dp else 4.dp
        val pillWidth = ((maxWidth - gap * (count - 1)) / count).coerceIn(36.dp, 52.dp)
        CompositionLocalProvider(LocalPillWidth provides pillWidth) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                content()
            }
        }
    }
}

@Composable
internal fun VinylPill(
    icon: ImageVector,
    label: String,
    tint: Color,
    capsule: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val pillW = LocalPillWidth.current
    val pillH = (pillW * 0.92f).coerceIn(38.dp, 48.dp)
    val capsuleW: Dp = (pillW - 6.dp).coerceAtLeast(32.dp)
    val capsuleH: Dp = (pillH - 9.dp).coerceAtLeast(31.dp)
    val iconSize = if (pillW < 44.dp) 20.dp else 23.dp
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.84f else 1f,
        animationSpec = spring(dampingRatio = 0.54f, stiffness = 720f),
        label = "pillPressScale",
    )
    val accent = tint
    Box(
        modifier
            .size(pillW, pillH)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(capsuleW, capsuleH)
                .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
                .clip(CircleShape)
                .background(capsule),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                label,
                tint = accent.copy(alpha = if (enabled) 1f else 0.32f),
                modifier = Modifier.size(iconSize),
            )
        }
    }
}
