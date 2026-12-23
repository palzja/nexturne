/*
 * The stream description under the pill row, as the reference draws it (PlayerControls.kt:2210-2252):
 * codec, bit depth, sample rate, bit rate and channels, joined with the reference's own separator and
 * drawn in the small label style at 65 % of the ink. The reference's line reads
 * "Opus - 48.0 kHz - Stereo" once the sample rate and the channel count are measured and no bit rate is;
 * this app already carries all five numbers on NowQuality, so the line says whatever was measured and
 * drops the rest.
 */
package com.nocturne.music.ui.player.staged

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.music.playback.NowQuality
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.playback.QualityText
import com.nocturne.music.ui.theme.Au
import java.util.Locale

/** The middle dot the reference joins its parts with. */
private const val SEPARATOR = " \u00B7 "

/** The line's own height, held even when there is nothing to say so nothing below it moves. */
private val LINE_HEIGHT = 11.dp

/**
 * "Opus · 24-bit · 96.0 kHz · 141 kbps · Stereo", without the parts the stream did not report.
 * Null when there is nothing to say.
 */
internal fun streamDescription(q: NowQuality?): String? {
    q ?: return null
    val parts = buildList {
        q.codec.takeIf { it.isNotBlank() }?.let(::add)
        q.bitDepth?.takeIf { it > 0 }?.let { add("$it-bit") }
        q.sampleRate?.takeIf { it > 0 }?.let { add(String.format(Locale.ROOT, "%.1f kHz", it / 1000f)) }
        q.bitrate?.takeIf { it > 0 }?.let { add("${QualityText.kbps(it)} kbps") }
        q.channels?.let {
            add(
                when (it) {
                    1 -> "Mono"
                    2 -> "Stereo"
                    else -> "$it ch"
                },
            )
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(SEPARATOR)
}

/**
 * The stream line of the staged landscape column: centred, one line, ellipsised, with the reference's
 * soft shadow so it stays readable over a pale cover.
 */
@Composable
internal fun StagedStreamLine(player: PlayerConnection, ink: Color, modifier: Modifier = Modifier) {
    val now by player.nowQuality.collectAsState()
    val text = streamDescription(now?.takeIf { it.mediaId == player.current?.mediaId })
    if (text == null) {
        Spacer(modifier.height(LINE_HEIGHT))
        return
    }
    Text(
        text,
        // the line box is the glyphs and almost nothing else: the reference stacks this line on the volume row
        style = Au.type.label.copy(lineHeight = 11.sp, shadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 1f), 4f)),
        color = ink.copy(alpha = 0.65f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}
