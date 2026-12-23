/*
 * The staged player's sung line, sized the reference's way: a base of 30 sp (34 in portrait), the active line wrapped
 * into at most two rows, per-word sizes (three-letter words grow to 1.55, nine characters 0.86, eleven 0.74), the sung
 * part in full ink and the rest at 32 %, and each new line rising 6 dp while it fades in over 260 ms.
 *
 * This is the bounded version of ReChord's PosterExpressiveLyrics: no per-letter rise, no glow layer, no interlude dots.
 */
package com.nocturne.music.ui.player.poster

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.music.core.feature.LocalPlayerSheet
import com.nocturne.music.feature.lyrics.LyricsRepository
import com.nocturne.music.feature.lyrics.LyricsState
import com.nocturne.music.feature.lyrics.rememberLyricsTicker
import com.nocturne.music.graph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.theme.Au

private const val SHORT_WORD_SCALE = 1.55f
private const val LONG_WORD_SCALE = 0.86f
private const val LONGEST_WORD_SCALE = 0.74f
private const val WORD_SPACE_RATIO = 0.26f
private const val UNSUNG_ALPHA = 0.32f
private const val TWO_ROWS = 2

/**
 * The sung line in a band of [heightDp]: base 34 sp in portrait, 30 sp in landscape, held between 14 and 62 sp so it can
 * never grow to fill the screen the way the first attempt did.
 */
@Composable
internal fun PosterLyricLine(
    player: PlayerConnection,
    ink: Color,
    portrait: Boolean,
    modifier: Modifier = Modifier,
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
    val rise = remember { Animatable(0f) }
    LaunchedEffect(index) {
        rise.snapTo(0f)
        rise.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
    }
    Box(
        modifier.fillMaxWidth().graphicsLayer {
            alpha = rise.value
            translationY = (1f - rise.value) * 6.dp.toPx()
        }.drawBehind {
            // ReChord's own chain: the base comes from the lyric box (width*0.34, height*0.68, 22..116 sp, 14 below
            // 100 dp), then the type is shrunk until the wrapped line fits the box's height budget (0.92, 0.86 under
            // 150 dp) - without that second step a 50 sp line spills out of the band.
            val wDp = size.width / density.density
            val hDp = size.height / density.density
            val base = posterBaseSp(wDp, hDp)
            val budget = size.height * (if (hDp < 150f) 0.86f else 0.92f)
            val style = fitStyle(measurer, family, density.density, base, budget, timeline.lines[index].text, size.width)
            val space = with(density) { (style.fontSize.value * WORD_SPACE_RATIO).sp.toPx() }
            val line = layout(measurer, style, space, timeline.lines[index].text, size.width)
            drawLine(this, style, line, timeline.filledChars(index, ticker.time), ink, space)
        },
    )
}

/** The reference's `posterMaxBaseSp`: 22 sp, 14 under 100 dp of height, held by the box and clamped at 116 sp. */
private fun posterBaseSp(widthDp: Float, heightDp: Float): Float {
    val floor = if (heightDp < 100f) 14f else 22f
    return minOf(widthDp * 0.34f, heightDp * 0.68f).coerceIn(floor, 116f)
}

/**
 * Eight-step binary search between `min(base, 12 sp)` and [base], as the reference's fitter does: the largest type whose
 * wrapped line still fits [budget] px of height.
 */
private fun fitStyle(
    measurer: TextMeasurer,
    family: androidx.compose.ui.text.font.FontFamily?,
    density: Float,
    baseSp: Float,
    budgetPx: Float,
    text: String,
    maxWidthPx: Float,
): TextStyle {
    fun styleOf(sp: Float) = TextStyle(
        fontFamily = family,
        fontSize = sp.sp,
        lineHeight = (sp * 0.96f).sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.035f * sp).sp,
    )
    fun fits(sp: Float): Boolean {
        val st = styleOf(sp)
        val space = (sp * WORD_SPACE_RATIO).sp.value * density
        return layout(measurer, st, space, text, maxWidthPx).rows * (sp * 0.96f) * density <= budgetPx + 0.5f
    }
    var low = minOf(baseSp, 12f)
    var high = baseSp
    repeat(8) {
        val mid = (low + high) / 2f
        if (fits(mid)) low = mid else high = mid
    }
    return styleOf(low)
}

private class Word(val text: String, val layout: TextLayoutResult, val x: Float, val row: Int, val fromChar: Int)
private class Line(val words: List<Word>, val rows: Int, val tallest: Float)

private fun layout(measurer: TextMeasurer, style: TextStyle, space: Float, text: String, maxWidth: Float): Line {
    val parts = text.split(' ').filter { it.isNotBlank() }
    var x = 0f
    var row = 0
    var at = 0
    var tallest = 0f
    val words = ArrayList<Word>(parts.size)
    for (word in parts) {
        val scale = when {
            parts.size > 1 && word.length == 3 -> SHORT_WORD_SCALE
            word.length >= 11 -> LONGEST_WORD_SCALE
            word.length >= 9 -> LONG_WORD_SCALE
            else -> 1f
        }
        val wordStyle = style.copy(
            fontSize = (style.fontSize.value * scale).sp,
            lineHeight = (style.fontSize.value * scale * 0.96f).sp,
        )
        val laid = measurer.measure(word, wordStyle, maxLines = 1, softWrap = false, constraints = Constraints())
        if (x > 0f && x + laid.size.width > maxWidth && row < TWO_ROWS - 1) {
            row++
            x = 0f
            at += 1
        }
        words += Word(word, laid, x, row, at)
        tallest = maxOf(tallest, laid.size.height.toFloat())
        x += laid.size.width + space
        at += word.length + 1
    }
    return Line(words, row + 1, tallest)
}

private fun drawLine(scope: DrawScope, style: TextStyle, line: Line, reached: Float, ink: Color, space: Float) = with(scope) {
    val dim = ink.copy(alpha = UNSUNG_ALPHA)
    val pitch = line.tallest * 0.96f
    for (word in line.words) {
        val y = word.row * pitch
        val sung = (reached - word.fromChar).coerceIn(0f, word.text.length.toFloat())
        when {
            sung >= word.text.length -> drawText(word.layout, ink, topLeft = Offset(word.x, y))
            sung <= 0f -> drawText(word.layout, dim, topLeft = Offset(word.x, y))
            else -> {
                drawText(word.layout, dim, topLeft = Offset(word.x, y))
                val cut = word.layout.size.width * (sung.toInt().toFloat() / word.text.length.coerceAtLeast(1))
                clipRect(left = word.x, top = y, right = word.x + cut, bottom = y + word.layout.size.height) {
                    drawText(word.layout, ink, topLeft = Offset(word.x, y))
                }
            }
        }
    }
}
