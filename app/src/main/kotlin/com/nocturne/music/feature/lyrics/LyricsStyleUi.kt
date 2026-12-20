package com.nocturne.music.feature.lyrics

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.music.R
import com.nocturne.music.graph
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.settings.AuAlert
import com.nocturne.music.ui.settings.DialogAction
import com.nocturne.music.ui.settings.SettingsRow
import com.nocturne.music.ui.theme.Au

/** The name of a lyrics animation style. */
@Composable
internal fun lyricsStyleLabel(style: LyricsStyle): String =
    stringResource(
        when (style) {
            LyricsStyle.PLAIN -> R.string.lyrics_style_plain
            LyricsStyle.RISE -> R.string.lyrics_style_rise
            LyricsStyle.LIFT -> R.string.lyrics_style_lift
            LyricsStyle.WAVE -> R.string.lyrics_style_wave
        },
    )

/**
 * "Gaya animasi lirik": the style in use on the right, opening [LyricsStyleDialog]. The row and its picker both live
 * here, so the settings page only has to call this one composable.
 */
@Composable
internal fun LyricsStyleRow() {
    val prefs = LocalContext.current.graph.prefs
    val current by prefs.state(LyricsStylePrefs.Style)
    var open by remember { mutableStateOf(false) }
    SettingsRow(
        stringResource(R.string.lyrics_style),
        icon = AuIcons.Lyrics,
        onClick = { open = true },
        value = lyricsStyleLabel(current),
    )
    if (open) {
        LyricsStyleDialog(
            current = current,
            onPick = {
                prefs.put(LyricsStylePrefs.Style, it)
                open = false
            },
            onDismiss = { open = false },
        )
    }
}

/** The picker: one row per style with its own moving sample; a tap saves and closes, "Batal" leaves it as it was. */
@Composable
internal fun LyricsStyleDialog(current: LyricsStyle, onPick: (LyricsStyle) -> Unit, onDismiss: () -> Unit) {
    val c = Au.colors
    AuAlert(null, null, listOf(DialogAction(stringResource(R.string.look_cancel)) {}), onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LyricsStyle.entries.forEach { style ->
                val picked = style == current
                val shape = RoundedCornerShape(14.dp)
                Column(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .border(1.dp, if (picked) c.text else c.line, shape)
                            .clickable { onPick(style) },
                    ) {
                        LyricsStyleSample(style, c.text, Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(lyricsStyleLabel(style), style = Au.type.caption, color = if (picked) c.accent else c.muted)
                }
            }
        }
    }
}

/** Room around the sample line (dp) and the soft edge it sweeps with (dp), a small copy of the 14 dp of a full line. */
private val SamplePad = 14.dp
private val SampleEdge = 6.dp

/** The word offset of the sample's sweep (dp), the small copy of the body's 7 dp. */
private val SampleWordOffset = 4.dp

/**
 * The preview line of a picker row: one short synthetic line drawn through the renderer of the lyrics body itself
 * ([drawSungLine]), so a row shows the motion the style really has and not a bitmap of it. Nothing animates when the
 * system has animations off: the sample then holds one frame of the line.
 */
@Composable
internal fun LyricsStyleSample(style: LyricsStyle, ink: Color, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val text = stringResource(R.string.lyrics_style_sample)
    val words = remember(text) { sampleWords(text) }
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 4)
    val family = Au.type.title.fontFamily
    val type =
        remember(family) {
            TextStyle(
                fontFamily = family,
                fontSize = 17.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Bold,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
            )
        }
    val layout = remember(text, type) { measurer.measure(text, type, maxLines = 1, softWrap = false, constraints = Constraints()) }
    val painter = remember(density) { with(density) { SweepPainter(SampleEdge.toPx()) } }
    // the halo is one blurred text pass: the sample shows it only where the app's lyric-blur switch allows it
    val animate = remember(context) { LyricsDevice.animationsOn(context) }
    val glow = animate && com.nocturne.music.feature.performance.PerfMode.current.lyricBlur
    val px = remember(style, density, ink, glow) { style.px(density, glow = glow, ink = ink) }
    val edgePx = with(density) { SampleEdge.toPx() }
    val wordOffsetPx = with(density) { SampleWordOffset.toPx() }
    val pad = with(density) { SamplePad.toPx() }
    val lineStart = words.items.firstOrNull()?.startMs ?: 0L
    val lineEnd = words.items.lastOrNull()?.endMs ?: 0L
    val clock = rememberSampleClock(lineEnd + 700L, animate)
    Box(
        modifier
            .height(54.dp)
            .clipToBounds()
            .drawBehind {
                val t = clock.value
                val along = alongOfPlan(layout, words, t, edgePx, wordOffsetPx)
                // the line is drawn in the style's own height, as the body moves it
                val top = (size.height - layout.size.height) / 2f - riseOf(t, lineStart, lineEnd, px.rise)
                translate(left = pad, top = top) {
                    drawSungLine(painter, layout, words, t, along, style, px, lineStart, lineEnd, ink, ink.copy(alpha = 0.4f))
                }
            },
    )
}

/**
 * A short synthetic line for the picker: its words 520 ms apart, the last one held a little longer. The times are made
 * up, exactly as a line-timed lyric makes up its word times, so the sample sweeps like a sung line.
 */
private fun sampleWords(text: String): StyleWords {
    val tokens = Regex("\\S+").findAll(text).toList()
    if (tokens.isEmpty()) return StyleWords(emptyArray())
    val out =
        Array(tokens.size) { i ->
            val start = 260L + i * 520L
            val end = start + if (i == tokens.lastIndex) 900L else 470L
            StyleWord(tokens[i].range.first, tokens[i].range.last + 1, start, end)
        }
    return StyleWords(out)
}

/**
 * The looping clock of one sample. It is a state read only by the draw lambda of the sample, so a picker row redraws
 * without recomposing and the dialog costs no layout per frame. With the system animations off it holds one frame.
 */
@Composable
private fun rememberSampleClock(loopMs: Long, animate: Boolean): State<Long> {
    val clock = remember { mutableLongStateOf(0L) }
    LaunchedEffect(loopMs, animate) {
        if (!animate) {
            clock.longValue = loopMs * 2 / 3
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now -> clock.longValue = ((now - start) / 1_000_000L) % loopMs }
        }
    }
    return clock
}
