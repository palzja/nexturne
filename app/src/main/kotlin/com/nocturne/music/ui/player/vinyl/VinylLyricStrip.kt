/*
 * The sung line under the title on the vinyl skin. Same timeline and sweep the small lyric line uses, with the
 * reference's motion: the line rises 6 dp and fades in over 260 ms when it changes, and the sung part is drawn twice -
 * a soft halo under the full-strength sweep - so the karaoke fill reads as glow, not as a colour change.
 * The ink is the skin's, not the theme's: on the cover's veil the theme's ink was dim (Build 47 screenshot).
 */
package com.nocturne.music.ui.player.vinyl

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.music.core.feature.LocalPlayerSheet
import com.nocturne.music.feature.lyrics.LyricsRepository
import com.nocturne.music.feature.lyrics.LyricsState
import com.nocturne.music.feature.lyrics.SweepPainter
import com.nocturne.music.feature.lyrics.rememberLyricsTicker
import com.nocturne.music.graph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.theme.Au

@Composable
internal fun VinylLyricStrip(
    player: PlayerConnection,
    tint: Color,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
    /** Keep the last line through long instrumentals instead of letting the strip go blank after three seconds. */
    holdLast: Boolean = false,
) {
    val context = LocalContext.current
    val graph = context.graph
    val item = player.current ?: return
    val repo = remember { LyricsRepository.get(graph) }
    val hidden = LocalPlayerSheet.current?.hidden?.value == true
    val state by remember(item.mediaId, hidden) { repo.state(item, lookUp = !hidden) }
        .collectAsState(initial = LyricsState.Loading)
    val lyrics = (state as? LyricsState.Ready)?.lyrics
        ?.takeIf { it.synced && it.timeline.mainLines.isNotEmpty() && it.songId == item.mediaId }
        ?: return
    val ticker = rememberLyricsTicker(player, lyrics.offsetMs)
    val timeline = lyrics.timeline
    // the shown line; a short pause between lines keeps the last one
    val index by remember(timeline) {
        derivedStateOf {
            val t = ticker.time
            val i = timeline.singleLineAt(t, 120)
            if (i >= 0) return@derivedStateOf i
            val last = timeline.latestStarted(t)
            if (last >= 0 && (holdLast || t - timeline.singleLineEnd(last) < 3_000)) last else -1
        }
    }
    val measurer = rememberTextMeasurer(cacheSize = 8)
    val density = LocalDensity.current
    val painter = remember(density) { with(density) { SweepPainter(10.dp.toPx()) } }
    val family = Au.type.title.fontFamily
    val style = remember(family) {
        TextStyle(fontFamily = family, fontSize = 15.sp, lineHeight = 18.75.sp, fontWeight = FontWeight.SemiBold)
    }
    val rise = remember { Animatable(0f) }
    LaunchedEffect(index) {
        rise.snapTo(0f)
        rise.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
    }
    Box(
        modifier
            .height(38.dp)
            .padding(top = 14.dp)
            .clickable(
                enabled = onOpen != null,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onOpen?.invoke() },
        contentAlignment = Alignment.CenterStart,
    ) {
        if (index >= 0) {
            val text = timeline.lines[index].text
            val layout = remember(text, style) {
                measurer.measure(text, style, softWrap = false, maxLines = 1, constraints = Constraints())
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .graphicsLayer {
                        alpha = rise.value
                        translationY = (1f - rise.value) * 6.dp.toPx()
                    }
                    .drawBehind {
                        val over = (layout.size.width - size.width).coerceAtLeast(0f)
                        val filled = timeline.filledChars(index, ticker.time)
                        val p = if (text.isEmpty()) 0f else filled.toFloat() / text.length
                        // a line wider than the space slides left while it is sung
                        val slide = if (over > 0f) over * ((p - 0.25f) / 0.6f).coerceIn(0f, 1f) else 0f
                        translate(left = -slide) {
                            with(painter) {
                                // the halo: the sung part once more, faint, before the full-strength sweep
                                drawSwept(layout, filled, tint.copy(alpha = 0.30f), Color.Transparent)
                                // the unsung part stays readable: the reference paints it at 32 %, not nothing
                                drawSwept(layout, filled, tint, tint.copy(alpha = 0.32f))
                            }
                        }
                    },
            )
        }
    }
}
