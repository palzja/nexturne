/*
 * The poster picture and its rim, from ReChord's AlternateNowPlaying.kt (GPL-3.0, see licenses/components.json).
 * Portrait: the picture's bottom edge is one cubic and the rim runs along it. Landscape ([sideways]): the rim runs down
 * the picture's inner edge, 42 dp of gutter to its right, and the times sit at the rim's two ends in both cases.
 */
package com.nocturne.music.ui.player.poster

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.music.ui.player.formatTime
import kotlin.math.abs

/**
 * The picture, its rim and the rim's two times. Portrait mode takes [curveHeight] and [seekFooter]; [sideways] ignores
 * both and runs the rim down the inner edge with a [gutter] to its right, the reference's landscape form.
 */
@Composable
internal fun PosterCard(
    shown: () -> Float,
    durationMs: Long,
    isPlaying: Boolean,
    trackKey: String?,
    reduced: Boolean,
    ink: Color,
    curveHeight: Dp,
    seekFooter: Dp,
    onScrub: ((Float) -> Unit)?,
    onFinish: () -> Unit,
    onCancel: () -> Unit,
    onSeekExpand: (Float) -> Unit,
    modifier: Modifier,
    sideways: Boolean = false,
    gutter: Dp = 42.dp,
    cover: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val timeStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = if (sideways) 10.sp else 11.sp)
    val timeColor = ink.copy(alpha = if (sideways) 0.72f else 0.65f)
    var seeking by remember { mutableStateOf(false) }
    val expand = rememberPosterRimExpand(
        seeking = seeking,
        isPlaying = isPlaying,
        trackKey = trackKey,
        enabled = onScrub != null && durationMs > 0L,
        reduced = reduced,
    )
    SideEffect { onSeekExpand(expand) }

    val footerPx = with(density) { seekFooter.toPx() }
    val referencePx = with(density) { curveHeight.toPx() }
    val gapPx = with(density) { 9.dp.toPx() }
    val gutterPx = with(density) { gutter.toPx() }
    val labelMarginPx = with(density) { 4.dp.toPx() }
    val tolerancePx = with(density) { POSTER_RIM_TOUCH_DP.dp.toPx() }
    val endLabel = remember(durationMs, timeStyle) {
        if (durationMs > 0L) measurer.measure(formatTime(durationMs), timeStyle) else null
    }

    fun portraitArc(size: Size): Pair<PosterArc, Size> {
        val cover = Size(size.width, (size.height - footerPx).coerceAtLeast(1f))
        val inset = if (endLabel == null) size.width * 0.047f else {
            (endLabel.size.width + gapPx * 1.7f).coerceAtMost(size.width * 0.25f)
        }
        val curve = minOf(referencePx, cover.height)
        return PosterArc(cover, -gapPx, inset, curve) to cover
    }
    fun sidewaysArc(size: Size): PosterSidewaysArc {
        val cover = Size((size.width - gutterPx).coerceAtLeast(1f), size.height)
        val original = (endLabel?.let { it.size.height + gapPx * 2.2f } ?: (cover.height * 0.08f))
            .coerceAtLeast(18f).coerceAtMost(cover.height * 0.22f)
        val clearance = (endLabel?.size?.height ?: 0) + labelMarginPx + gapPx * 0.55f
        val inset = maxOf(original, clearance).coerceAtMost(cover.height * 0.45f)
        return PosterSidewaysArc(cover, gapPx, inset)
    }

    val mask = remember(footerPx, referencePx, gutterPx, sideways) {
        if (sideways) {
            GenericShape { bounds, _ -> addPosterSidewaysMask(bounds, gutterPx) }
        } else {
            GenericShape { bounds, _ -> addPosterMask(bounds, footerPx, 1f, referencePx) }
        }
    }

    BoxWithConstraints(modifier.clipToBounds()) {
        Box(Modifier.fillMaxSize().clip(mask)) { cover() }
        val gesture = if (onScrub == null || durationMs <= 0L) Modifier else Modifier.pointerInput(durationMs, referencePx, sideways) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val size = Size(this.size.width.toFloat(), this.size.height.toFloat())
                val hit = if (sideways) sidewaysArc(size).project(down.position) else portraitArc(size).first.project(down.position)
                if (hit.second > tolerancePx * tolerancePx) return@awaitEachGesture
                seeking = true
                onScrub(hit.first)
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    val motion = change.positionChange()
                    if (motion != Offset.Zero) {
                        // the drag must follow the rim, or it is someone trying to swipe the song
                        val along = if (sideways) {
                            abs(motion.y) >= abs(motion.x) * 0.6f
                        } else {
                            val (arc, cover) = portraitArc(size)
                            val slope = -0.66f * minOf(referencePx, cover.height) * down.position.x / (size.width * size.width)
                            val followsRim = abs(motion.y - slope * motion.x) < abs(motion.x) * 1.3f
                            followsRim && arc.length > 0f
                        }
                        if (along) {
                            val fraction = if (sideways) {
                                sidewaysArc(size).project(change.position).first
                            } else {
                                portraitArc(size).first.project(change.position).first
                            }
                            onScrub(fraction)
                            change.consume()
                        }
                    }
                    if (!change.pressed) break
                }
                seeking = false
                onFinish()
            }
        }
        Canvas(Modifier.fillMaxSize().then(gesture)) {
            val amount = expand.coerceIn(0f, 1f)
            val progress = shown().coerceIn(0f, 1f)
            val width = (POSTER_RIM_REST_DP + POSTER_RIM_EXPAND_DP * amount).dp.toPx()
            val path = if (sideways) sidewaysArc(size).path else portraitArc(size).first.path
            val measure = PathMeasure().apply { setPath(path, false) }
            val length = measure.length
            drawPath(path, ink.copy(alpha = 0.59f), style = Stroke(width, cap = StrokeCap.Round))
            if (length > 0f) {
                val played = Path()
                if (measure.getSegment(0f, length * progress, played, true)) {
                    drawPath(played, ink, style = Stroke(width, cap = StrokeCap.Round))
                }
                // the two times park at the rim's ends: elapsed where the song starts, total at the far end
                val start = measure.getPosition(0f)
                val end = measure.getPosition(length)
                val elapsed = measurer.measure(formatTime((durationMs * progress).toLong()), timeStyle)
                if (sideways) {
                    // the arc runs bottom to top: elapsed at the bottom end, what is left above the top end
                    drawText(elapsed, timeColor, topLeft = Offset(start.x + 2.dp.toPx(), start.y + 2.dp.toPx()))
                    // a live stream or a song of unknown length has nothing to count down from
                    if (durationMs > 0L) {
                        val left = (durationMs - (durationMs * progress).toLong()).coerceAtLeast(0L)
                        val remaining = measurer.measure("-" + formatTime(left), timeStyle)
                        drawText(remaining, timeColor, topLeft = Offset(end.x + 2.dp.toPx(), end.y - remaining.size.height - 2.dp.toPx()))
                    }
                } else {
                    drawText(elapsed, timeColor, topLeft = Offset(start.x + 2.dp.toPx(), start.y + 6.dp.toPx()))
                    endLabel?.let { label ->
                        drawText(label, timeColor, topLeft = Offset(size.width - label.size.width - 2.dp.toPx(), end.y + 6.dp.toPx()))
                    }
                }
            }
        }
    }
}
