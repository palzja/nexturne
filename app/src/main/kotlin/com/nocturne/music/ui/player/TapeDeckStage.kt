package com.nocturne.music.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nocturne.music.ui.theme.Au
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.isActive

/**
 * The tape deck stage: two large reels on a diagonal, the playing artwork set into the supply reel's hub, and the tape
 * running between the two packs.
 *
 * Composition follows the reference deck rather than a plate with two small reels: the reels are cropped by the stage
 * edges, the radius is `min(0.40w, 0.50h)` (shrunk 3 % at a time until the centres are at least 2.04 radii apart), the
 * supply reel sits at `(0.80w, r)` and the take-up at `(0.18w, h - r)`. Every other ratio is of the radius: hub 0.34r,
 * the flange's windows between 0.43r and 0.95r, a full tape pack at 0.93r. The packs conserve their area, so the supply
 * pack winds down as the take-up pack winds up.
 *
 * The reels turn at 12 degrees per second in opposite directions while playing, keeping a phase per song. Dragging
 * across the stage shuttles the tape and commits through [onSeek] on release.
 */
@Composable
fun TapeDeckStage(
    item: MediaItem?,
    playing: Boolean,
    modifier: Modifier = Modifier,
    positionMs: () -> Long = { 0L },
    durationMs: Long = 0L,
    onSeek: ((Long) -> Unit)? = null,
    landscape: Boolean = false,
) {
    val c = Au.colors
    val context = LocalContext.current
    val trackKey = item?.mediaId ?: ""
    var rotation by remember(trackKey) { mutableFloatStateOf(tapePhases[trackKey] ?: 0f) }
    var rate by remember(trackKey) { mutableFloatStateOf(if (playing) TapeSpinDegPerSec else 0f) }

    // One phase per track, so a song that comes back resumes instead of restarting at 0.
    LaunchedEffect(trackKey, playing) {
        val target = if (playing) TapeSpinDegPerSec else 0f
        val step = if (playing) 12f else -24f
        while (abs(rate - target) > 0.5f) {
            rate = (rate + step).coerceIn(0f, TapeSpinDegPerSec)
            withFrameNanos { }
        }
        rate = target
    }
    LaunchedEffect(trackKey, playing) {
        var previous = withFrameNanos { it }
        while (isActive) {
            val frame = withFrameNanos { it }
            val seconds = ((frame - previous) / 1_000_000_000f).coerceIn(0f, 0.05f)
            previous = frame
            if (rate > 0f) rotation = (rotation + rate * seconds) % 360f else if (!playing) break
        }
        tapePhases[trackKey] = rotation
    }

    val progress = if (durationMs > 0L) (positionMs().toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    var scrub by remember { mutableStateOf<Float?>(null) }
    val shown = scrub ?: progress
    // read through State objects: the draw scope and the gesture lambda outlive a recomposition
    val shownState = rememberUpdatedState(shown)
    val seekState = rememberUpdatedState(onSeek)
    val lengthState = rememberUpdatedState(durationMs)

    // Deck colours step up from the artwork's accent so the deck reads as dark metal, never as a flat block.
    val palette = c.accent
    val neutral = c.neutral || palette == Color.White || palette == Color.Unspecified
    val base = if (neutral) {
        Color(0xFF17181A)
    } else {
        lerp(palette.copy(alpha = 1f), Color(0xFF141416), if (palette.luminance() > 0.55f) 0.34f else 0.16f)
    }
    val flange = lerp(base, Color.White, 0.24f)
    val flangeRim = lerp(base, Color.White, 0.52f)
    val window = lerp(base, Color.Black, 0.62f)
    val pack = lerp(base, Color.Black, 0.78f)
    val packRim = lerp(base, Color.White, 0.14f)
    val hole = Color(0xFF0A0B0D)
    val tape = lerp(base, Color.Black, 0.5f)

    val artworkRequest = remember(item?.mediaMetadata?.artworkUri) {
        ImageRequest.Builder(context).data(item?.mediaMetadata?.artworkUri).size(256).build()
    }

    BoxWithConstraints(modifier.clipToBounds()) {
        val metrics = LocalDensity.current
        val stageW = with(metrics) { maxWidth.toPx() }
        val stageH = with(metrics) { maxHeight.toPx() }
        val g = remember(stageW, stageH) { TapeLayout(Size(stageW, stageH)) }
        val hubPx = g.hub
        val supply = g.supply
        val takeUp = g.takeUp

        Canvas(Modifier.fillMaxSize()) {
            // the tape first: it runs behind both packs
            drawTape(supply, takeUp, g.radius, shownState.value, tape)
            drawReel(takeUp, g.radius, -rotation, g.takeUpPack(shownState.value), flange, flangeRim, window, pack, packRim, hole)
            drawReel(supply, g.radius, rotation, g.supplyPack(shownState.value), flange, flangeRim, window, pack, packRim, hole)
            // the hub's rim and centre hole are drawn over the artwork, which is a composable below
            drawCircle(flangeRim, radius = hubPx, center = supply, style = Stroke(width = hubPx * 0.06f))
            drawCircle(hole, radius = g.radius * 0.075f, center = supply)
        }

        // the playing artwork, set into the supply reel's hub
        val hubDp = with(metrics) { (hubPx * 2f).toDp() }
        Box(
            Modifier
                .offset { IntOffset((supply.x - hubPx).toInt(), (supply.y - hubPx).toInt()) }
                .size(hubDp)
                .clip(CircleShape),
        ) {
            AsyncImage(
                artworkRequest,
                contentDescription = item?.mediaMetadata?.title?.toString(),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dx = 0f
                        var dragging = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            dx += change.positionChange().x
                            if (!dragging && abs(dx) > viewConfiguration.touchSlop) dragging = true
                            if (dragging) {
                                scrub = (shownState.value + dx / (stageW * 0.9f)).coerceIn(0f, 1f)
                                change.consume()
                            }
                            if (!change.pressed) break
                        }
                        if (dragging) {
                            val target = scrub ?: return@awaitEachGesture
                            if (lengthState.value > 0L) seekState.value?.invoke((target * lengthState.value).toLong())
                        }
                        scrub = null
                    }
                },
        )
    }
}

/** Reel placement and its ratios, all of them of the stage or of the radius. */
internal class TapeLayout(stage: Size) {
    val radius: Float
    val supply: Offset
    val takeUp: Offset

    init {
        val w = stage.width.coerceAtLeast(1f)
        val h = stage.height.coerceAtLeast(1f)
        var r = minOf(w * 0.40f, h * 0.50f)
        var s: Offset
        var t: Offset
        while (true) {
            s = Offset(w * 0.80f, r)
            t = Offset(w * 0.18f, h - r)
            val d = (t - s).getDistance()
            if (d >= r * 2.04f || r <= w * 0.18f) break
            r *= 0.97f
        }
        radius = r.coerceAtLeast(0f)
        supply = s
        takeUp = t
    }

    val hub: Float get() = radius * 0.34f
    val fullPack: Float get() = radius * 0.93f
    val emptyPack: Float get() = radius * 0.45f


}

private fun TapeLayout.supplyPack(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    return fullPack + (emptyPack - fullPack) * p
}

private fun TapeLayout.takeUpPack(progress: Float): Float {
    val supply = supplyPack(progress)
    val rest = (fullPack * fullPack + emptyPack * emptyPack - supply * supply).coerceAtLeast(0f)
    return sqrt(rest).coerceIn(emptyPack * 0.6f, fullPack)
}

/** The tape's straight run between the two packs, laid across the line joining the reels. */
private fun DrawScope.drawTape(supply: Offset, takeUp: Offset, radius: Float, progress: Float, colour: Color) {
    val angle = atan2(takeUp.y - supply.y, takeUp.x - supply.x)
    val nx = -sin(angle)
    val ny = cos(angle)
    val off = radius * (0.72f + 0.08f * progress.coerceIn(0f, 1f))
    drawLine(
        colour,
        start = Offset(supply.x + nx * off, supply.y + ny * off),
        end = Offset(takeUp.x + nx * off, takeUp.y + ny * off),
        strokeWidth = (radius * 0.05f).coerceAtLeast(1f),
        cap = StrokeCap.Round,
    )
}

/** A flange with its six windows, the wound pack on top of it, and the hub ring. */
private fun DrawScope.drawReel(
    centre: Offset,
    radius: Float,
    degrees: Float,
    packRadius: Float,
    flange: Color,
    flangeRim: Color,
    window: Color,
    pack: Color,
    packRim: Color,
    hole: Color,
) {
    drawCircle(flange, radius = radius, center = centre)
    drawCircle(flangeRim, radius = radius, center = centre, style = Stroke(width = radius * 0.012f))
    val cut = Path()
    repeat(6) { i ->
        val a0 = degrees + i * 60f + 6f
        val a1 = a0 + 42f
        val inner = radius * 0.43f
        val outer = radius * 0.95f
        cut.moveTo(centre.x + cos(Math.toRadians(a0.toDouble())).toFloat() * outer, centre.y + sin(Math.toRadians(a0.toDouble())).toFloat() * outer)
        cut.lineTo(centre.x + cos(Math.toRadians(a1.toDouble())).toFloat() * outer, centre.y + sin(Math.toRadians(a1.toDouble())).toFloat() * outer)
        cut.lineTo(centre.x + cos(Math.toRadians(a1.toDouble())).toFloat() * inner, centre.y + sin(Math.toRadians(a1.toDouble())).toFloat() * inner)
        cut.lineTo(centre.x + cos(Math.toRadians(a0.toDouble())).toFloat() * inner, centre.y + sin(Math.toRadians(a0.toDouble())).toFloat() * inner)
        cut.close()
    }
    drawPath(cut, window)
    drawCircle(pack, radius = packRadius, center = centre)
    drawCircle(packRim, radius = packRadius, center = centre, style = Stroke(width = radius * 0.008f))
    drawCircle(hole, radius = radius * 0.075f, center = centre)
}

/** Degrees per second of the reels while the tape plays. */
private const val TapeSpinDegPerSec = 12f

/** Last phase per song, so a returning track does not restart its reels. */
private val tapePhases = object : LinkedHashMap<String, Float>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?) = size > 8
}
