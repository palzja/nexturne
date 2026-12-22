/*
 * The poster picture and its rim, from ReChord's AlternateNowPlaying.kt (GPL-3.0, see licenses/components.json).
 * The picture is clipped by the reference's cubic, the rim runs along that edge and is also the seek bar: a touch within
 * 30 dp of it scrubs, a touch further out does nothing here (the swipe between songs is a later wave).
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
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
 * The picture, its rim and the rim's time labels. [seekFooter] is the strip under the picture the rim lives in;
 * [curveHeight] is how deep the edge dips (the caller computes both, the reference's own way).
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
    cover: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val timeStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
    val timeColor = ink.copy(alpha = 0.65f)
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
    val tolerancePx = with(density) { POSTER_RIM_TOUCH_DP.dp.toPx() }
    val endLabel = remember(durationMs, timeStyle) {
        if (durationMs > 0L) measurer.measure(formatTime(durationMs), timeStyle) else null
    }

    fun coverSizeOf(size: Size) = Size(size.width, (size.height - footerPx).coerceAtLeast(1f))
    fun arcOf(size: Size): Pair<PosterArc, Size> {
        val cover = coverSizeOf(size)
        val inset = if (endLabel == null) size.width * 0.047f else {
            (endLabel.size.width + gapPx * 1.7f).coerceAtMost(size.width * 0.25f)
        }
        val curve = minOf(referencePx, cover.height)
        return PosterArc(cover, -gapPx, inset, curve) to cover
    }

    val mask = remember(footerPx, referencePx) {
        GenericShape { bounds, _ -> addPosterMask(bounds, footerPx, 1f, referencePx) }
    }

    BoxWithConstraints(modifier.clipToBounds()) {
        Box(Modifier.fillMaxSize().clip(mask)) { cover() }
        val gesture = if (onScrub == null || durationMs <= 0L) Modifier else Modifier.pointerInput(durationMs, referencePx) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val size = Size(this.size.width.toFloat(), this.size.height.toFloat())
                val (arc, cover) = arcOf(size)
                if (arc.project(down.position).second > tolerancePx * tolerancePx) return@awaitEachGesture
                seeking = true
                onScrub(arc.project(down.position).first)
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    val motion = change.positionChange()
                    if (motion != Offset.Zero) {
                        // the drag must follow the rim's own slope, or it is someone trying to swipe the song
                        val slope = -0.66f * minOf(referencePx, cover.height) * down.position.x / (size.width * size.width)
                        val along = abs(motion.y - slope * motion.x) < abs(motion.x) * 1.3f
                        if (along) {
                            onScrub(arc.project(change.position).first)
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
            val (arc, _) = arcOf(size)
            val amount = expand.coerceIn(0f, 1f)
            val progress = shown().coerceIn(0f, 1f)
            val width = (POSTER_RIM_REST_DP + POSTER_RIM_EXPAND_DP * amount).dp.toPx()
            drawPath(arc.path, ink.copy(alpha = 0.59f), style = Stroke(width, cap = StrokeCap.Round))
            if (arc.length > 0f) {
                val played = androidx.compose.ui.graphics.Path()
                val measure = androidx.compose.ui.graphics.PathMeasure().apply { setPath(arc.path, false) }
                if (measure.getSegment(0f, measure.length * progress, played, true)) {
                    drawPath(played, ink, style = Stroke(width, cap = StrokeCap.Round))
                }
                // the reference parks the two times at the rim's ends, not under the stylus
                val start = rimAt(arc, 0f)
                val end = rimAt(arc, 1f)
                val elapsed = measurer.measure(formatTime((durationMs * progress).toLong()), timeStyle)
                drawText(
                    elapsed,
                    timeColor,
                    topLeft = Offset(start.x + 2.dp.toPx(), start.y + 6.dp.toPx()),
                )
                endLabel?.let { label ->
                    drawText(
                        label,
                        timeColor,
                        topLeft = Offset(size.width - label.size.width - 2.dp.toPx(), end.y + 6.dp.toPx()),
                    )
                }
            }
        }
    }
}

/** The point on [arc] at [fraction] of its length. */
private fun rimAt(arc: PosterArc, fraction: Float): Offset {
    val measure = androidx.compose.ui.graphics.PathMeasure().apply { setPath(arc.path, false) }
    return measure.getPosition(measure.length * fraction.coerceIn(0f, 1f))
}
