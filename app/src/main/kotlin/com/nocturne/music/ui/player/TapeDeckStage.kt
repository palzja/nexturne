package com.nocturne.music.ui.player

import android.content.res.Configuration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nocturne.music.ui.theme.Au
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.isActive

/**
 * The tape deck stage: a reel-to-reel deck with two reels turning, the tape path between them, and the playing
 * artwork in the window between the reels. Only the reels turn; the deck plate, the tape path and the window frame
 * stay fixed.
 *
 * Every number is a ratio of the measured stage, so the drawing scales with the pane:
 *  - reel radius, portrait: `min(w * 0.40, 0.5 * h * 0.62)`; landscape: `min(h * 0.42, w * 0.34)`
 *  - the take-up reel sits `2.04r` to the right of the supply reel, so the two never overlap
 *
 * The tape packs conserve area: the supply pack starts at `0.93r` and ends at `0.45r`, the take-up pack runs the
 * other way, and `packSupply² + packTakeUp²` stays at `(0.93r)² + (0.45r)²`, so the two packs always read as the two
 * ends of one tape side.
 *
 * The reels turn at 12 degrees per second in opposite directions while [playing]; the phase is kept per track. A
 * horizontal drag on either reel shuttles the tape: the drag distance over one reel diameter maps to the full
 * [durationMs], and the target is committed through [onSeek] on release.
 */
@Composable
fun TapeDeckStage(
    item: MediaItem?,
    playing: Boolean,
    modifier: Modifier = Modifier,
    positionMs: () -> Long = { 0L },
    durationMs: Long = 0L,
    onSeek: ((Long) -> Unit)? = null,
    landscape: Boolean = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE,
) {
    val c = Au.colors
    // Rotation clock: one phase per track, so a song that comes back resumes instead of restarting at 0.
    val trackKey = item?.mediaId ?: ""
    var rotation by remember(trackKey) { mutableFloatStateOf(tapePhases[trackKey] ?: 0f) }
    val spin = remember(trackKey) { Animatable(if (playing) TAPE_SPIN_DEG_PER_SEC else 0f) }
    DisposableEffect(trackKey) {
        onDispose { tapePhases[trackKey] = rotation }
    }
    LaunchedEffect(playing, trackKey) {
        if (playing) {
            spin.animateTo(TAPE_SPIN_DEG_PER_SEC, tween(TAPE_SPIN_UP_MS, easing = FastOutSlowInEasing))
        } else {
            spin.animateTo(0f, tween(TAPE_COAST_MS))
        }
    }
    LaunchedEffect(playing, trackKey) {
        var previousFrame = withFrameNanos { it }
        while (isActive) {
            val frame = withFrameNanos { it }
            val seconds = ((frame - previousFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
            previousFrame = frame
            val rate = spin.value
            if (rate <= 0f && !playing) break
            rotation = (rotation + rate * seconds) % 360f
        }
    }
    val context = LocalContext.current
    val artworkUri = item?.mediaMetadata?.artworkUri
    val artworkRequest = remember(artworkUri) {
        ImageRequest.Builder(context).data(artworkUri).size(256).build()
    }
    val progress = if (durationMs > 0L) (positionMs().toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val settled by animateFloatAsState(progress, tween(200, easing = LinearEasing), label = "tapeProgress")
    var scrub by remember { mutableStateOf<Float?>(null) }
    val shown = scrub ?: settled
    val shownLatest by rememberUpdatedState(shown)
    val seekLatest by rememberUpdatedState(onSeek)
    // Deck colour follows the vinyl stage: the palette accent darkened toward near-black, so the artwork in the
    // window stays the only saturated element on the stage.
    val palette = c.accent
    val neutral = c.neutral || palette == Color.White || palette == Color.Unspecified
    val deckBase = if (neutral) {
        Color(0xFF17181A)
    } else {
        lerp(palette.copy(alpha = 1f), Color(0xFF141416), if (palette.luminance() > 0.55f) 0.34f else 0.16f)
    }
    val deckTop = lerp(deckBase, Color.White, if (neutral) 0.10f else 0.14f)
    val deckEdge = lerp(deckBase, Color.White, 0.30f)
    val deckDark = lerp(deckBase, Color.Black, 0.55f)
    val reel = remember(deckTop, deckEdge, deckDark) {
        ReelPaint(
            flange = deckTop,
            flangeEdge = deckEdge,
            cutOut = deckDark,
            pack = Color(0xFF0C0D0F),
            packSheen = Color(0xFF24272C),
            hub = lerp(deckTop, Color.White, 0.06f),
            hole = Color(0xFF07080A),
        )
    }

    Box(modifier.clipToBounds()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val g = with(density) { TapeGeometry(Size(maxWidth.toPx(), maxHeight.toPx()), landscape) }
            val windowLeft = with(density) { g.windowLeft.toDp() }
            val windowTop = with(density) { g.windowTop.toDp() }
            val windowWidth = with(density) { g.windowWidth.toDp() }
            val windowHeight = with(density) { g.windowHeight.toDp() }
            val windowCorner = with(density) { g.windowCorner.toDp() }

            // Drop shadow, deck plate, reels and the tape path. The reel layer is the only one that turns.
            Box(
                Modifier.fillMaxSize().drawWithCache {
                    val deck = TapeGeometry(size, landscape)
                    val r = deck.radius
                    val plate = deck.plateTopLeft
                    val plateSize = deck.plateSize
                    val plateRound = CornerRadius(r * 0.14f)
                    val shadowOffset = Offset(r * 0.02f, r * 0.05f)
                    val plateFill = Brush.verticalGradient(
                        listOf(deckTop, deckBase, deckDark),
                        startY = plate.y,
                        endY = plate.y + plateSize.height,
                    )
                    val shadowFill = Brush.radialGradient(
                        0.58f to Color.Black.copy(alpha = 0.30f),
                        1f to Color.Transparent,
                        center = deck.plateCenter + shadowOffset,
                        radius = (plateSize.width * 0.60f).coerceAtLeast(1f),
                    )
                    val cutOutsSupply = reelCutOuts(deck.supply, r)
                    val cutOutsTakeUp = reelCutOuts(deck.takeUp, r)
                    val rimStroke = Stroke(maxOf(r * 0.03f, 1f))
                    val hubStroke = Stroke(maxOf(r * 0.02f, 1f))
                    val packStroke = Stroke(maxOf(r * 0.012f, 0.8f))
                    onDrawBehind {
                        if (r <= 1f) return@onDrawBehind
                        drawOval(shadowFill, plate + shadowOffset, plateSize)
                        drawRoundRect(plateFill, plate, plateSize, plateRound)
                        drawRoundRect(deckEdge.copy(alpha = 0.08f), plate, plateSize, plateRound, style = rimStroke)
                        val packSupply = deck.packSupply(shownLatest)
                        val packTakeUp = deck.packTakeUp(shownLatest)
                        drawReel(deck.supply, r, packSupply, rotation, cutOutsSupply, reel, rimStroke, hubStroke, packStroke)
                        drawReel(deck.takeUp, r, packTakeUp, -rotation, cutOutsTakeUp, reel, rimStroke, hubStroke, packStroke)
                        drawTapePath(
                            supply = deck.supply,
                            takeUp = deck.takeUp,
                            radius = r,
                            packSupply = packSupply,
                            packTakeUp = packTakeUp,
                            tapeInk = TAPE_INK,
                            roller = deckTop,
                            rollerEdge = deckDark,
                            rollerStroke = hubStroke,
                        )
                    }
                },
            )

            // The playing artwork in the window between the reels, cropped, with the deck frame on top.
            Box(
                Modifier.offset(windowLeft, windowTop)
                    .size(windowWidth, windowHeight)
                    .clip(RoundedCornerShape(windowCorner))
                    .background(deckDark),
            ) {
                AsyncImage(
                    model = artworkRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Window frame on top of the artwork, plus the tape shuttle gesture over both reels.
            Box(
                Modifier.fillMaxSize()
                    .drawWithCache {
                        val deck = TapeGeometry(size, landscape)
                        val r = deck.radius
                        val topLeft = deck.windowTopLeft
                        val windowSize = deck.windowSize
                        val bezelGrow = r * 0.11f
                        val bezel = Brush.linearGradient(
                            listOf(deckEdge, deckDark),
                            start = topLeft - Offset(bezelGrow, bezelGrow),
                            end = topLeft + Offset(windowSize.width + bezelGrow, windowSize.height + bezelGrow),
                        )
                        val bezelStroke = Stroke(maxOf(r * 0.06f, 1.4f))
                        val hairline = Stroke(maxOf(r * 0.012f, 0.8f))
                        val inset = r * 0.045f
                        onDrawBehind {
                            if (r <= 1f) return@onDrawBehind
                            drawRoundRect(
                                bezel,
                                topLeft - Offset(bezelGrow, bezelGrow),
                                Size(windowSize.width + bezelGrow * 2f, windowSize.height + bezelGrow * 2f),
                                CornerRadius(deck.windowCorner + bezelGrow),
                                style = bezelStroke,
                            )
                            drawRoundRect(
                                Color.Black.copy(alpha = 0.55f),
                                topLeft,
                                windowSize,
                                CornerRadius(deck.windowCorner),
                                style = hairline,
                            )
                            drawRoundRect(
                                Color.White.copy(alpha = 0.10f),
                                topLeft + Offset(inset, inset),
                                Size(windowSize.width - inset * 2f, windowSize.height - inset * 2f),
                                CornerRadius(maxOf(deck.windowCorner - inset, 0f)),
                                style = hairline,
                            )
                        }
                    }
                    .then(
                        if (durationMs > 0L) {
                            Modifier.semantics {
                                contentDescription = "Tape deck playback position"
                                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                                if (onSeek != null) {
                                    setProgress { value ->
                                        onSeek((value.coerceIn(0f, 1f) * durationMs).toLong())
                                        true
                                    }
                                }
                            }
                        } else {
                            Modifier.semantics { contentDescription = "Tape deck" }
                        },
                    )
                    .pointerInput(durationMs, landscape) {
                        if (durationMs <= 0L) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val deck = TapeGeometry(Size(size.width.toFloat(), size.height.toFloat()), landscape)
                            // Only a press that lands on one of the reels starts a shuttle.
                            if (!deck.onReel(down.position)) return@awaitEachGesture
                            val start = shownLatest
                            val diameter = deck.radius * 2f
                            var dragging = false
                            try {
                                while (true) {
                                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.isConsumed || !change.pressed) break
                                    val dx = change.position.x - down.position.x
                                    if (!dragging && abs(dx) < viewConfiguration.touchSlop) continue
                                    dragging = true
                                    change.consume()
                                    scrub = (start + dx / diameter).coerceIn(0f, 1f)
                                }
                            } finally {
                                val target = if (dragging) scrub else null
                                scrub = null
                                if (target != null) seekLatest?.invoke((target * durationMs).toLong())
                            }
                        }
                    },
            )
        }
    }
}

private const val TAPE_SPIN_DEG_PER_SEC = 12f
private const val TAPE_SPIN_UP_MS = 300
private const val TAPE_COAST_MS = 250
private const val REEL_GAP = 2.04f
private const val PACK_START_FILL = 0.93f
private const val PACK_END_FILL = 0.45f
// Pack area, kept constant so packSupply² + packTakeUp² never changes while the side plays.
private const val PACK_AREA = PACK_START_FILL * PACK_START_FILL + PACK_END_FILL * PACK_END_FILL
private val TAPE_INK = Color(0xFF0A0B0D)

// Latest rotation phase per track, so a track that leaves composition resumes where it stopped.
private val tapePhases = object : LinkedHashMap<String, Float>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?): Boolean = size > 8
}

/** The deck colours, built once per theme so the draw pass allocates nothing. */
private class ReelPaint(
    val flange: Color,
    val flangeEdge: Color,
    val cutOut: Color,
    val pack: Color,
    val packSheen: Color,
    val hub: Color,
    val hole: Color,
)

/**
 * Deck layout for one stage size, in stage pixels. [radius] is the reel radius, [supply] and [takeUp] are the reel
 * centres ([takeUp] is `2.04r` to the right of [supply], so the reels never overlap), and the window between them
 * spans `0.94r` by `1.24r`.
 */
internal class TapeGeometry(private val stage: Size, landscape: Boolean = false) {
    val radius = if (landscape) {
        minOf(stage.height * 0.42f, stage.width * 0.34f)
    } else {
        minOf(stage.width * 0.40f, 0.5f * stage.height * 0.62f)
    }
    val supply: Offset = if (landscape) {
        Offset(stage.width * 0.20f, stage.height * 0.36f)
    } else {
        Offset(stage.width * 0.30f, stage.height * 0.34f)
    }
    val takeUp: Offset = Offset(supply.x + radius * REEL_GAP, supply.y)

    val windowLeft: Float get() = supply.x + radius * 0.55f
    val windowTop: Float get() = supply.y - radius * 0.62f
    val windowRight: Float get() = takeUp.x - radius * 0.55f
    val windowBottom: Float get() = supply.y + radius * 0.62f
    val windowWidth: Float get() = windowRight - windowLeft
    val windowHeight: Float get() = windowBottom - windowTop
    val windowSize: Size get() = Size(windowWidth, windowHeight)
    val windowTopLeft: Offset get() = Offset(windowLeft, windowTop)
    val windowCorner: Float get() = radius * 0.10f

    val plateTopLeft: Offset get() = Offset(supply.x - radius * 1.06f, supply.y - radius * 1.06f)
    val plateSize: Size get() = Size(takeUp.x + radius * 1.06f - plateTopLeft.x, radius * 2.12f)
    val plateCenter: Offset get() = plateTopLeft + Offset(plateSize.width * 0.5f, plateSize.height * 0.5f)

    /** Radius of the tape pack on the supply reel: full at the start of the side, empty at the end. */
    fun packSupply(progress: Float): Float =
        radius * (PACK_START_FILL + (PACK_END_FILL - PACK_START_FILL) * progress.coerceIn(0f, 1f))

    /** Radius of the tape pack on the take-up reel, sharing the same total area as the supply pack. */
    fun packTakeUp(progress: Float): Float {
        val supplyFill = PACK_START_FILL + (PACK_END_FILL - PACK_START_FILL) * progress.coerceIn(0f, 1f)
        return radius * sqrt((PACK_AREA - supplyFill * supplyFill).coerceAtLeast(0f))
    }

    /** True when [point] lands on either reel, which is where the shuttle gesture starts. */
    fun onReel(point: Offset): Boolean =
        (point - supply).getDistance() <= radius || (point - takeUp).getDistance() <= radius
}

/** A point on a circle, in degrees, clockwise from three o'clock, matching [DrawScope.drawArc]. */
private fun pointOnCircle(center: Offset, radius: Float, degrees: Float): Offset {
    val radians = degrees * PI.toFloat() / 180f
    return Offset(center.x + radius * cos(radians), center.y + radius * sin(radians))
}

/** The six spoke cut-outs of a reel: wedges from `0.40r` to `0.86r`, one every 60 degrees. */
private fun reelCutOuts(center: Offset, radius: Float): Path {
    val path = Path()
    val inner = radius * 0.40f
    val outer = radius * 0.86f
    val outerRect = Rect(center - Offset(outer, outer), Size(outer * 2f, outer * 2f))
    val innerRect = Rect(center - Offset(inner, inner), Size(inner * 2f, inner * 2f))
    for (i in 0 until 6) {
        val start = i * 60f + 7f
        val sweep = 46f
        val open = pointOnCircle(center, inner, start)
        val wide = pointOnCircle(center, outer, start)
        val shut = pointOnCircle(center, inner, start + sweep)
        path.moveTo(open.x, open.y)
        path.lineTo(wide.x, wide.y)
        path.arcTo(outerRect, start, sweep, false)
        path.lineTo(shut.x, shut.y)
        path.arcTo(innerRect, start + sweep, -sweep, false)
        path.close()
    }
    return path
}

/** One reel: flange, spoke cut-outs, tape pack, hub and rim. [spinDegrees] turns the whole reel around [center]. */
private fun DrawScope.drawReel(
    center: Offset,
    radius: Float,
    packRadius: Float,
    spinDegrees: Float,
    cutOuts: Path,
    paint: ReelPaint,
    rimStroke: Stroke,
    hubStroke: Stroke,
    packStroke: Stroke,
) {
    rotate(spinDegrees, center) {
        drawCircle(paint.flange, radius, center)
        drawPath(cutOuts, paint.cutOut)
        drawCircle(paint.pack, packRadius, center)
        drawCircle(paint.packSheen.copy(alpha = 0.30f), packRadius * 0.70f, center, style = packStroke)
        drawCircle(paint.packSheen.copy(alpha = 0.22f), packRadius * 0.86f, center, style = packStroke)
        drawCircle(paint.hub, radius * 0.34f, center)
        drawCircle(paint.flangeEdge, radius * 0.34f, center, style = hubStroke)
        drawCircle(paint.hole, radius * 0.09f, center)
    }
    drawCircle(paint.flangeEdge.copy(alpha = 0.55f), radius, center, style = rimStroke)
}

/** The tape: pack tangent, down to the path under the window, across to the take-up pack, with two pinch rollers. */
private fun DrawScope.drawTapePath(
    supply: Offset,
    takeUp: Offset,
    radius: Float,
    packSupply: Float,
    packTakeUp: Float,
    tapeInk: Color,
    roller: Color,
    rollerEdge: Color,
    rollerStroke: Stroke,
) {
    val pathY = supply.y + maxOf(packSupply, packTakeUp) + radius * 0.05f
    val a = Offset(supply.x, supply.y + packSupply)
    val b = Offset(supply.x, pathY)
    val c = Offset(takeUp.x, pathY)
    val d = Offset(takeUp.x, takeUp.y + packTakeUp)
    val tapeWidth = maxOf(radius * 0.06f, 1.4f)
    drawLine(tapeInk, a, b, tapeWidth)
    drawLine(tapeInk, b, c, tapeWidth)
    drawLine(tapeInk, c, d, tapeWidth)

    val rollerRadius = radius * 0.11f
    val first = polylinePoint(a, b, c, d, 0.30f)
    val second = polylinePoint(a, b, c, d, 0.70f)
    drawCircle(roller, rollerRadius, first)
    drawCircle(rollerEdge, rollerRadius, first, style = rollerStroke)
    drawCircle(rollerEdge, rollerRadius * 0.26f, first)
    drawCircle(roller, rollerRadius, second)
    drawCircle(rollerEdge, rollerRadius, second, style = rollerStroke)
    drawCircle(rollerEdge, rollerRadius * 0.26f, second)
}

/** Point at [fraction] of the a-b-c-d tape polyline, measured by length. */
private fun polylinePoint(a: Offset, b: Offset, c: Offset, d: Offset, fraction: Float): Offset {
    val first = (b - a).getDistance()
    val second = (c - b).getDistance()
    val third = (d - c).getDistance()
    val total = first + second + third
    if (total <= 0f) return a
    val target = total * fraction.coerceIn(0f, 1f)
    return when {
        target <= first -> a + (b - a) * (target / first.coerceAtLeast(0.0001f))
        target <= first + second -> b + (c - b) * ((target - first) / second.coerceAtLeast(0.0001f))
        else -> c + (d - c) * ((target - first - second) / third.coerceAtLeast(0.0001f))
    }
}
