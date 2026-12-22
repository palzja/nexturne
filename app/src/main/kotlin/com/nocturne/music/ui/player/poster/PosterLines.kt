/*
 * The poster's lyric block, from ReChord (PosterExpressiveLyrics.kt, GPL-3.0, see licenses/components.json): the current
 * line set large with per-word sizes, the sung part in full ink and the rest at 32 %, the next line dim under it.
 *
 * The sizes are the reference's own: base between 22 sp (14 sp under 100 dp of height) and 116 sp, ceilings width*0.34
 * and height*0.68, per-word scale 1.55 for a short word, 0.86 from 9 characters, 0.74 from 11, the word space at 0.26 of
 * the base, and the line fitted to 94 % of the width. The original's per-letter rise and glow are not ported yet.
 */
package com.nocturne.music.ui.player.poster

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.music.core.feature.LocalPlayerSheet
import com.nocturne.music.feature.lyrics.LyricsRepository
import com.nocturne.music.feature.lyrics.LyricsState
import com.nocturne.music.feature.lyrics.rememberLyricsTicker
import com.nocturne.music.graph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.theme.Au
import kotlin.math.min

private const val SHORT_WORD_SCALE = 1.55f
private const val LONG_WORD_SCALE = 0.86f
private const val LONGEST_WORD_SCALE = 0.74f
private const val WORD_SPACE_RATIO = 0.26f
private const val UNSUNG_ALPHA = 0.32f
private const val NEXT_LINE_SCALE = 0.62f
private const val FIT_WIDTH = 0.94f

/** ReChord's `posterMaxBaseSp`: 22 sp, 14 sp under 100 dp of height, held by the width and the height. */
internal fun posterBaseSp(widthDp: Float, heightDp: Float): Float {
    val floor = if (heightDp < 100f) 14f else 22f
    val ceiling = min(widthDp * 0.34f, heightDp * 0.68f)
    return min(ceiling, 116f).coerceAtLeast(floor)
}

/** ReChord's per-word size: a short word grows, an 9/11-character word shrinks. */
internal fun posterWordScale(word: String, words: Int): Float = when {
    words > 1 && word.length == 3 -> SHORT_WORD_SCALE
    word.length >= 11 -> LONGEST_WORD_SCALE
    word.length >= 9 -> LONG_WORD_SCALE
    else -> 1f
}

@Composable
internal fun PosterLines(player: PlayerConnection, ink: Color, modifier: Modifier = Modifier) {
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
    val index by remember(timeline) {
        derivedStateOf {
            val t = ticker.time
            val i = timeline.singleLineAt(t, 120)
            if (i >= 0) return@derivedStateOf i
            val last = timeline.latestStarted(t)
            if (last >= 0 && t - timeline.singleLineEnd(last) < 3_000) last else -1
        }
    }
    if (index < 0) return
    val measurer = rememberTextMeasurer(cacheSize = 16)
    val density = LocalDensity.current
    val family = Au.type.playerHeadline.fontFamily

    Box(
        modifier.fillMaxWidth().drawBehind {
            val base = posterBaseSp(size.width / density.density, size.height / density.density)
            val style = TextStyle(
                fontFamily = family,
                fontSize = base.sp,
                lineHeight = (base * 0.96f).sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.035f * base).sp,
            )
            val space = with(density) { (base * WORD_SPACE_RATIO).sp.toPx() }
            val current = layoutLine(measurer, density, style, space, timeline.lines[index].text, size.width * FIT_WIDTH)
            val reached = timeline.filledChars(index, ticker.time)
            val below = drawPosterLine(this, style, current, reached, ink, space, top = 0f)
            val next = timeline.lines.getOrNull(index + 1)?.text
            if (!next.isNullOrBlank()) {
                val nextStyle = style.copy(
                    fontSize = (base * NEXT_LINE_SCALE).sp,
                    lineHeight = (base * NEXT_LINE_SCALE * 0.96f).sp,
                    letterSpacing = (-0.035f * base * NEXT_LINE_SCALE).sp,
                )
                val laid = layoutLine(measurer, density, nextStyle, space * NEXT_LINE_SCALE, next, size.width * FIT_WIDTH)
                drawPosterLine(this, nextStyle, laid, 0f, ink.copy(alpha = 0.55f), space * NEXT_LINE_SCALE, top = below + 12.dp.toPx())
            }
        },
    )
}

private class PosterWord(val text: String, val layout: TextLayoutResult, val origin: Float, val fromChar: Int)
private class PosterLine(val words: List<PosterWord>, val height: Float)

private fun layoutLine(
    measurer: TextMeasurer,
    density: Density,
    style: TextStyle,
    spacePx: Float,
    text: String,
    maxWidthPx: Float,
): PosterLine {
    val parts = text.split(' ').filter { it.isNotBlank() }
    var x = 0f
    var at = 0
    var tallest = 0f
    val placed = ArrayList<PosterWord>(parts.size)
    for (word in parts) {
        val scale = posterWordScale(word, parts.size)
        val wordStyle = style.copy(
            fontSize = (style.fontSize.value * scale).sp,
            lineHeight = (style.fontSize.value * scale * 0.96f).sp,
        )
        val layout = measurer.measure(word, wordStyle, maxLines = 1, softWrap = false, constraints = Constraints())
        placed += PosterWord(word, layout, x, at)
        tallest = maxOf(tallest, layout.size.height.toFloat())
        x += layout.size.width + spacePx
        at += word.length + 1
    }
    val width = (x - spacePx).coerceAtLeast(1f)
    // a line wider than the box is scaled down as a whole, as the reference's fitter does
    val shrink = if (width > maxWidthPx) maxWidthPx / width else 1f
    val words = if (shrink >= 1f) {
        placed
    } else {
        placed.map { w ->
            PosterWord(
                w.text,
                measurer.measure(w.text, w.layout.layoutInput.style, maxLines = 1, softWrap = false, constraints = Constraints()),
                w.origin,
                w.fromChar,
            )
        }
    }
    return PosterLine(words, tallest)
}

/** Draws [line]; returns the y of its bottom edge. */
private fun drawPosterLine(
    scope: DrawScope,
    style: TextStyle,
    line: PosterLine,
    reached: Float,
    ink: Color,
    spacePx: Float,
    top: Float,
): Float = with(scope) {
    var x = 0f
    var tallest = 0f
    val dim = ink.copy(alpha = UNSUNG_ALPHA)
    for (word in line.words) {
        val sung = (reached - word.fromChar).coerceIn(0f, word.text.length.toFloat())
        when {
            sung >= word.text.length -> drawText(word.layout, ink, topLeft = Offset(x, top))
            sung <= 0f -> drawText(word.layout, dim, topLeft = Offset(x, top))
            else -> {
                drawText(word.layout, dim, topLeft = Offset(x, top))
                // the sung prefix in full ink: clip to its measured width
                val head = layoutPrefix(word, sung.toInt())
                clipRect(left = x, top = top, right = x + head, bottom = top + word.layout.size.height) {
                    drawText(word.layout, ink, topLeft = Offset(x, top))
                }
            }
        }
        tallest = maxOf(tallest, word.layout.size.height.toFloat())
        x += word.layout.size.width + spacePx
    }
    top + tallest
}

/** The width of the first [chars] characters of a word, in its own style (measured once per call by the caller's need). */
private fun layoutPrefix(word: PosterWord, chars: Int): Float {
    if (chars <= 0) return 0f
    val full = word.layout
    if (chars >= word.text.length) return full.size.width.toFloat()
    // proportional estimate inside the word: the reference splits per letter for the same reason
    val ratio = chars.toFloat() / word.text.length.coerceAtLeast(1)
    return full.size.width * ratio
}
