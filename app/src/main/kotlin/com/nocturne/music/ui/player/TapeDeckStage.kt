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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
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
 * artwork in the window between the reels. Only the reels turn; the deck plate, the tape path and the window rim
 * stay fixed.
 *
 * Every number is a ratio of the measured stage, so the drawing scales with the pane:
 *  - reel radius, portrait: `min(w * 0.26, h * 0.26)`; landscape: `min(w * 0.22, h * 0.30)`
 *  - reel centres, portrait: `(w * 0.32, deckTop + 1.05r)` and `(w * 0.68, deckTop + 1.05r)`; landscape:
 *    `(w * 0.26, deckTop + 1.05r)` and `(w * 0.56, deckTop + 1.05r)`
 *  - the deck body spans `(8 dp, deckTop)` to `(w - 8 dp, deckTop + 2.6r + 24 dp)`, corner radius 18 dp
 *  - artwork window, portrait: from `supply.x + 1.15r` to `takeUp.x - 1.15r`; landscape: from `takeUp.x + 1.15r` to
 *    `w - 24 dp`; both `1.5r` high, vertically centred on the reel centres, corner radius 10 dp
 *
 * The base radius is fitted down so the guarantees always hold on a square or narrow stage: both reels stay 12 dp
 * clear of the stage edge, the centres keep `2.1r` between them so the flanges never touch, the window keeps at
 * least `1.1r` of width, and the deck body keeps 8 dp above and below inside the stage height.
 *
 * The deck is bottom-anchored: `deckBottom = h - 8 dp`. The slack therefore sits above the deck, never between the
 * deck and the credits underneath.
 *
 * The artwork window is a hole cut into the deck, not a card on top of it: the artwork is drawn in the hole and the
 * deck rim is stroked over the hole's edge. The tape path is one dark strip `0.06r` thick from the supply pack's
 * bottom tangent, under the window, to the take-up pack's bottom tangent, with two pinch rollers of `0.11r` standing
 * on that strip inside the body.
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
            // named so it never shadows the `density` (pixels per dp) that the draw scopes expose
            val metrics = LocalDensity.current
            val unit = metrics.density
            val g = TapeGeometry(with(metrics) { Size(maxWidth.toPx(), maxHeight.toPx()) }, landscape, unit)
            val windowLeft = with(metrics) { g.windowLeft.toDp() }
            val windowTop = with(metrics) { g.windowTop.toDp() }
            val windowWidth = with(metrics) { g.windowWidth.toDp() }
            val windowHeight = with(metrics) { g.windowHeight.toDp() }
            val windowCorner = with(metrics) { g.windowCorner.toDp() }

            // Shadow, deck body, tape path and reels. The reel layer is the only one that turns.
            Box(
                Modifier.fillMaxSize().drawWithCache {
                    val deck = TapeGeometry(size, landscape, density)
                    val r = deck.radius
                    val plate = deck.plateTopLeft
                    val plateSize = deck.plateSize
                    val plateRound = CornerRadius(deck.plateCorner)
                    val shadowShift = Offset(0f, density * 4f)
                    val plateFill = Brush.verticalGradient(
                        listOf(deckTop, deckBase, deckDark),
                        startY = plate.y,
                        endY = plate.y + plateSize.height,
                    )
                    val shadowFill = Brush.radialGradient(
                        0.50f to Color.Black.copy(alpha = 0.34f),
                        1f to Color.Transparent,
                        center = deck.plateCenter + shadowShift,
                        radius = (plateSize.width * 0.52f).coerceAtLeast(1f),
                    )
                    val cutOutsSupply = reelCutOuts(deck.supply, r)
                    val cutOutsTakeUp = reelCutOuts(deck.takeUp, r)
                    val rimStroke = Stroke(maxOf(r * 0.03f, density))
                    val plateRim = Stroke(density)
                    val hubStroke = Stroke(maxOf(r * 0.02f, density))
                    val packStroke = Stroke(maxOf(r * 0.012f, density * 0.8f))
                    onDrawBehind {
                        if (r <= 1f) return@onDrawBehind
                        // One soft shadow under the body, then the body itself with its 1 dp lighter rim.
                        drawOval(shadowFill, plate + shadowShift, plateSize)
                        drawRoundRect(plateFill, plate, plateSize, plateRound)
                        drawRoundRect(deckEdge.copy(alpha = 0.55f), plate, plateSize, plateRound, style = plateRim)
                        drawTapePath(
                            supply = deck.supply,
                            takeUp = deck.takeUp,
                            radius = r,
                            packSupply = deck.packSupply(shownLatest),
                            packTakeUp = deck.packTakeUp(shownLatest),
                            tapeInk = TAPE_INK,
                            roller = deckTop,
                            rollerEdge = deckDark,
                            rollerStroke = hubStroke,
                        )
                        drawReel(deck.supply, r, deck.packSupply(shownLatest), rotation, cutOutsSupply, reel, rimStroke, hubStroke, packStroke)
                        drawReel(deck.takeUp, r, deck.packTakeUp(shownLatest), -rotation, cutOutsTakeUp, reel, rimStroke, hubStroke, packStroke)
                    }
                },
            )

            // The playing artwork, cropped into the hole the deck body leaves between the reels.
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

            // The deck rim over the hole's edge, plus the tape shuttle gesture over both reels.
            Box(
                Modifier.fillMaxSize()
                    .drawWithCache {
                        val deck = TapeGeometry(size, landscape, density)
                        val topLeft = deck.windowTopLeft
                        val windowSize = deck.windowSize
                        val corner = CornerRadius(deck.windowCorner)
                        val rim = Stroke(density * 1.5f)
                        val depth = Stroke(density)
                        val inset = density * 1.5f
                        onDrawBehind {
                            if (deck.radius <= 1f) return@onDrawBehind
                            // The body's rim runs over the edge of the hole, so the artwork is cut into the deck.
                            drawRoundRect(deckEdge.copy(alpha = 0.90f), topLeft, windowSize, corner, style = rim)
                            drawRoundRect(
                                Color.Black.copy(alpha = 0.50f),
                                topLeft + Offset(inset, inset),
                                Size(
                                    (windowSize.width - inset * 2f).coerceAtLeast(0f),
                                    (windowSize.height - inset * 2f).coerceAtLeast(0f),
                                ),
                                CornerRadius(maxOf(deck.windowCorner - inset, 0f)),
                                style = depth,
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
                    .pointerInput(durationMs, landscape, unit) {
                        if (durationMs <= 0L) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val deck = TapeGeometry(Size(size.width.toFloat(), size.height.toFloat()), landscape, unit)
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
 * Deck layout for one stage size, in stage pixels, with [unit] as the pixels of one dp.
 *
 * [radius] starts at `min(w * 0.26, h * 0.26)` in portrait and `min(w * 0.22, h * 0.30)` in landscape, then only
 * shrinks so the reels keep 12 dp to the stage edge and `2.1r` between the centres, the window keeps `1.1r` of
 * width and the body keeps 8 dp above and below. [deckTop] follows from the bottom anchor `h - 8 dp`.
 *
 * [supply] and [takeUp] are the reel centres at `deckTop + 1.05r`; the window sits between them in portrait and to
 * the right of [takeUp] in landscape.
 */
internal class TapeGeometry(
    private val stage: Size,
    private val landscape: Boolean = false,
    private val unit: Float = 1f,
) {
    private val deckInset = unit * 8f
    private val edgeInset = unit * 12f
    private val deckPad = unit * 24f
    private val windowRightInset = unit * 24f
    private val supplyX = stage.width * (if (landscape) 0.26f else 0.32f)
    private val takeUpX = stage.width * (if (landscape) 0.56f else 0.68f)
    private val reelSpan = takeUpX - supplyX

    val radius: Float = minOf(
        if (landscape) minOf(stage.width * 0.22f, stage.height * 0.30f) else minOf(stage.width * 0.26f, stage.height * 0.26f),
        supplyX - edgeInset,
        stage.width - takeUpX - edgeInset,
        // the flanges never touch, so each reel stays a reel
        reelSpan / 2.1f,
        // the window keeps 1.1r: 1.15r + 1.1r + 1.15r between the centres, or 1.15r + 1.1r past the second reel
        if (landscape) (stage.width - windowRightInset - takeUpX) / 2.25f else reelSpan / 3.4f,
        // the body fits the stage height with 8 dp above and below, so a short stage shrinks r instead of clipping
        (stage.height - deckInset * 2f - deckPad) / 2.6f,
    ).coerceAtLeast(0f)

    val deckHeight: Float = radius * 2.6f + deckPad
    val deckTop: Float = stage.height - deckInset - deckHeight
    val plateTopLeft: Offset = Offset(deckInset, deckTop)
    val plateSize: Size = Size((stage.width - deckInset * 2f).coerceAtLeast(0f), deckHeight)
    val plateCenter: Offset get() = plateTopLeft + Offset(plateSize.width * 0.5f, plateSize.height * 0.5f)
    val plateCorner: Float = unit * 18f

    private val reelY: Float = deckTop + radius * 1.05f
    val supply: Offset = Offset(supplyX, reelY)
    val takeUp: Offset = Offset(takeUpX, reelY)

    val windowLeft: Float = if (landscape) takeUpX + radius * 1.15f else supplyX + radius * 1.15f
    val windowRight: Float = if (landscape) stage.width - windowRightInset else takeUpX - radius * 1.15f
    val windowTop: Float = reelY - radius * 0.75f
    val windowBottom: Float = reelY + radius * 0.75f
    val windowWidth: Float = (windowRight - windowLeft).coerceAtLeast(0f)
    val windowHeight: Float = radius * 1.5f
    val windowSize: Size get() = Size(windowWidth, windowHeight)
    val windowTopLeft: Offset get() = Offset(windowLeft, windowTop)
    val windowCorner: Float = unit * 10f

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

/**
 * The tape: one strip `0.06r` thick from the supply pack's bottom tangent, down and across under the window, back up
 * to the take-up pack's bottom tangent. The two pinch rollers of `0.11r` stand on the crossing, a quarter of the run
 * from each reel, so they are always inside the deck body and just clear of both flanges.
 */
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
    val pathY = supply.y + maxOf(packSupply, packTakeUp) + radius * 0.14f
    val tape = Path().apply {
        moveTo(supply.x, supply.y + packSupply)
        lineTo(supply.x, pathY)
        lineTo(takeUp.x, pathY)
        lineTo(takeUp.x, takeUp.y + packTakeUp)
    }
    drawPath(
        tape,
        tapeInk,
        style = Stroke(width = maxOf(radius * 0.06f, 1f), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    val rollerRadius = radius * 0.11f
    val span = takeUp.x - supply.x
    val first = Offset(supply.x + span * 0.25f, pathY)
    val second = Offset(takeUp.x - span * 0.25f, pathY)
    drawCircle(roller, rollerRadius, first)
    drawCircle(rollerEdge, rollerRadius, first, style = rollerStroke)
    drawCircle(rollerEdge, rollerRadius * 0.26f, first)
    drawCircle(roller, rollerRadius, second)
    drawCircle(rollerEdge, rollerRadius, second, style = rollerStroke)
    drawCircle(rollerEdge, rollerRadius * 0.26f, second)
}
