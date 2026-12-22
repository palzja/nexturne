/*
 * The staged player's bottom dock, from ReChord's PlayerControls.kt (GPL-3.0, see licenses/components.json):
 * three 44 dp targets (lyrics, output, queue) evenly spread, a 26 dp glyph, the lit tile 35 dp with a 7 dp corner at
 * 62 % of the ink, and the current output's name under the row at 13 sp. The Default layout keeps its own four-icon
 * dock; this one is what a staged skin shows.
 */
package com.nocturne.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.theme.Au

/** Height the staged dock takes from the screen, label included: the band a skin must leave empty. */
internal val STAGED_DOCK_HEIGHT = 78.dp

private val DOCK_TARGET = 44.dp
private val DOCK_GLYPH = 26.dp
private val DOCK_TILE = 35.dp
private val DOCK_CAPSULE_CORNER = 18.dp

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
) {
    Column(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .height(STAGED_DOCK_HEIGHT),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // the reference's row is one capsule, not three bare glyphs: a rounded bar at 12 % of the ink, held to a
        // readable width instead of running the whole window
        Row(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .height(DOCK_TARGET)
                .clip(RoundedCornerShape(DOCK_CAPSULE_CORNER))
                .background(ink.ink.copy(alpha = 0.12f)),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasLyrics) {
                DockGlyph(AuIcons.Lyrics, "Lyrics", ink, active = lyricsOpen, onClick = onLyrics)
            }
            DockGlyph(AuIcons.Cast, "Output", ink, active = false, onClick = onOutput)
            DockGlyph(AuIcons.Queue, "Queue", ink, active = false, onClick = onQueue)
        }
        Text(
            outputLabel,
            style = Au.type.caption,
            color = ink.sub,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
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
