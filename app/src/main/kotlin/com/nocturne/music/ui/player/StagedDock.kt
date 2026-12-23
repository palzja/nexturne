/*
 * The staged player's bottom row, from ReChord's PlayerActionRow (PlayerControls.kt:743, GPL-3.0, see
 * licenses/components.json): three glyphs - lyrics at the start, the output in the middle, the queue at the end - each in
 * a 44 dp touch box with a 26 dp glyph and a 35 dp lit tile at a 7 dp corner and 62 % of the ink. There is no capsule
 * around the three: the reference's capsule belongs to the queue-mode group that replaces the output glyph when the queue
 * is open, which this app does not draw here. The row's margins are a quarter of what the three glyphs leave over, and
 * the output's name sits under the middle glyph, not inside the row.
 */
package com.nocturne.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.theme.Au

/** Height the staged row takes from the screen, the output's name included: the band a skin leaves empty. */
internal val STAGED_DOCK_HEIGHT = 72.dp

private val DOCK_TARGET = 44.dp
private val DOCK_GLYPH = 26.dp
private val DOCK_TILE = 35.dp

/** ReChord's `pillWidth(3, PILL_SEGMENT_WIDTH)`: three 64 dp segments and two dividers. */
private val MODE_PILL_WIDTH = 194.dp

@Composable
internal fun StagedDock(
    ink: PlayerInk,
    hasLyrics: Boolean,
    lyricsOpen: Boolean,
    outputLabel: String,
    onLyrics: () -> Unit,
    onQueue: () -> Unit,
    onOutput: () -> Unit,
    modifier: Modifier = Modifier,
    /** In landscape the row belongs to the right column: the picture pane's width is kept clear on the left. */
    startInset: androidx.compose.ui.unit.Dp = 0.dp,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = startInset)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .height(STAGED_DOCK_HEIGHT),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // the reference's edge margin: a quarter of what the three glyphs leave over
            val edge = ((maxWidth - DOCK_TARGET * 2 - MODE_PILL_WIDTH) / 4).coerceAtLeast(0.dp)
            Box(Modifier.fillMaxWidth().padding(horizontal = edge).height(DOCK_TARGET)) {
                if (hasLyrics) {
                    Box(Modifier.align(Alignment.CenterStart)) {
                        DockGlyph(AuIcons.Lyrics, "Lyrics", ink, active = lyricsOpen, onClick = onLyrics)
                    }
                }
                Box(Modifier.align(Alignment.Center)) {
                    DockGlyph(AuIcons.Cast, "Output", ink, active = false, onClick = onOutput)
                }
                Box(Modifier.align(Alignment.CenterEnd)) {
                    DockGlyph(AuIcons.Queue, "Queue", ink, active = false, onClick = onQueue)
                }
            }
        }
        Text(
            outputLabel,
            style = Au.type.caption,
            color = ink.sub,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp, start = 16.dp, end = 16.dp),
        )
    }
}

@Composable
private fun DockGlyph(icon: ImageVector, label: String, ink: PlayerInk, active: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(DOCK_TARGET)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (active) {
            Box(Modifier.size(DOCK_TILE).background(ink.ink.copy(alpha = 0.62f), RoundedCornerShape(7.dp)))
        }
        Icon(icon, label, tint = if (active) Color.White else ink.ink, modifier = Modifier.size(DOCK_GLYPH))
    }
}
