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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nocturne.music.ui.theme.Au
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * The tape deck stage: two large reels on a diagonal, the playing artwork set into the supply reel's hub, and the tape
 * running over the rollers and past the head between the two packs.
 *
 * Composition follows the reference deck: the reels are cropped by the stage edges, the radius is
 * `min(0.40w, 0.50h)` (shrunk 3 % at a time until the centres are at least 2.04 radii apart), the supply reel sits at
 * `(0.80w, r)` and the take-up at `(0.18w, h - r)`. Every other ratio is of the radius: hub 0.34r, the flange's
 * windows between 0.43r and 0.95r, a full tape pack at 0.93r. The packs conserve their area, so the supply pack winds
 * down as the take-up pack winds up.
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
    val density = LocalDensity.current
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

    // One metal finish (aluminum) and brown tape; the album accent only dyes the metal, never repaints it.
    val palette = if (c.neutral) Color.Unspecified else c.accent
    val colors = remember(palette) { reelColors(palette) }
    val wound = rememberWoundTape(colors)

    val artworkRequest = remember(item?.mediaMetadata?.artworkUri) {
        ImageRequest.Builder(context).data(item?.mediaMetadata?.artworkUri).size(256).build()
    }

    BoxWithConstraints(modifier.clipToBounds()) {
        val stageW = with(density) { maxWidth.toPx() }
        val stageH = with(density) { maxHeight.toPx() }
        val g = remember(stageW, stageH, landscape) { ReelsGeometry(Size(stageW, stageH), landscape) }
        val hubPx = g.hubRadius
        val supply = g.supply
        val takeUp = g.takeUp
        val deck = remember(g) { DeckArt(g) }
        val supplyArt = remember(g, colors, wound, density.density) {
            ReelArt(g.supply, g.radius, colors, density.density, wound)
        }
        val takeUpArt = remember(g, colors, wound, density.density) {
            ReelArt(g.takeUp, g.radius, colors, density.density, wound)
        }

        Canvas(Modifier.fillMaxSize()) {
            if (g.radius <= 1f) return@Canvas
            val supplyPack = g.supplyPack(shownState.value)
            val takeUpPack = g.takeUpPack(shownState.value)
            val travel = rotation / DEGREES
            drawDeck(deck, travel, tapeInSensor = true)
            drawReelBase(takeUpArt, takeUpPack, -rotation, onto = true)
            drawReelBase(supplyArt, supplyPack, rotation, onto = false)
            drawTape(deck, supplyPack, takeUpPack, travel, colors)
            drawReelFront(takeUpArt, -rotation, blankHub = true)
            drawReelFront(supplyArt, rotation, blankHub = false)
        }

        // the playing artwork, set into the supply reel's hub
        val hubDp = with(density) { (hubPx * 2f).toDp() }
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

        // the hub's rim and turning spindle are drawn over the artwork
        Canvas(Modifier.fillMaxSize()) {
            if (g.radius <= 1f) return@Canvas
            drawHubFittings(supplyArt, rotation)
        }

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(stageW) {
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

// Shares of a reel's radius: the album-art hub, the bare tape core, and a full pack of tape.
internal const val REEL_HUB_FRACTION = 0.34f
internal const val REEL_CORE_FRACTION = 0.455f
internal const val REEL_FULL_FRACTION = 0.93f

// The flange's windows run between these.
private const val WINDOW_INNER_FRACTION = 0.43f
internal const val WINDOW_OUTER_FRACTION = 0.95f

// How many layers of tape a full pack shows, and so how thick the tape is, as a share of a reel's radius.
// The loose tape is drawn exactly this thick, so it and the wound layers are one and the same strip.
private const val WOUND_LAYERS = 28
private const val TAPE_THICKNESS = (REEL_FULL_FRACTION - REEL_CORE_FRACTION) / WOUND_LAYERS

/** Fine machined rings across a reel's face. */
private const val TURNED_RINGS = 44

// Degrees in one radian.
private const val DEGREES = 180f / PI.toFloat()

/** A stop on the tape's path between the reels: a roller of [radius] it wraps round, or a point it passes (0). */
internal class TapeNode(val center: Offset, val radius: Float)

/**
 * The straight run of tape, [from] to [to], that passes the head and the sensor. [padSide] is 1 when the
 * foam pad presses on the clockwise side of the tape's direction, -1 on the other; the head faces it.
 */
internal class DeckRun(val from: Offset, val to: Offset, val padSide: Float) {
    /** The point a share [along] the run and [across] pixels from the tape, toward the pad. */
    fun at(along: Float, across: Float = 0f): Offset {
        val d = to - from
        val len = d.getDistance().coerceAtLeast(1f)
        return from + d * along + Offset(-d.y / len, d.x / len) * (padSide * across)
    }
}

/**
 * Pure layout of the tape deck's two reels and the deck parts the tape runs through. In portrait the supply reel
 * (album art hub) sits top right and the take-up reel lower left, cropped by the stage edges, and the tape runs over
 * two rollers in the open corner with a guide roller tensioning it between them. In landscape the tape runs through a
 * small transport below the reels, ending at the capstan with its pinch roller. In both, one straight [run] passes
 * the tape sensor and then the head, which a foam pad in a magnetic shield presses the tape against.
 */
internal class ReelsGeometry(val size: Size, landscape: Boolean = false) {
    val radius: Float
    val supply: Offset
    val takeUp: Offset
    val hubRadius: Float
    /** Which way the supply reel sits from the take-up reel: 1 to the right (portrait), -1 to the left. */
    val supplySide: Float
    /** True when the tape runs through the landscape transport (rollers, head and capstan). */
    val hasTransport: Boolean = landscape
    /** Portrait's guide roller, which presses the tape in between the two outer [rollers]. */
    val guide: Offset
    val guideRadius: Float
    /** The transport's guide rollers' radius. */
    val rollerRadius: Float
    val capstanRadius: Float
    val pinchRadius: Float
    /** What the head, pad, shield and sensor are measured in; smaller in portrait or compact stages. */
    val partUnit: Float
    /** The rollers where the tape turns: portrait's outer pair, or where it enters and leaves the landscape run. */
    val rollers: List<Offset>
    /** Where the tape passes between the capstan (on the reels' side) and the pinch roller. */
    val capstanGap: Offset?
    val capstan: Offset?
    val pinch: Offset?
    /** The straight run of tape the sensor and the head sit on. */
    val run: DeckRun
    /** Where the sensor and the head sit, as shares of [run]. */
    val sensorAlong: Float = if (hasTransport) 0.26f else 0.2f
    val headAlong: Float = 0.62f
    /** The stops on the tape's path, from the supply reel to the take-up reel. */
    val tapeNodes: List<TapeNode>

    init {
        val w = size.width.coerceAtLeast(0f)
        val h = size.height.coerceAtLeast(0f)
        if (!landscape) {
            var r = minOf(w * 0.40f, h * 0.50f)
            var s: Offset
            var t: Offset
            while (true) {
                s = Offset(w * 0.80f, r)
                t = Offset(w * 0.18f, h - r)
                if ((t - s).getDistance() >= r * 2.04f || r <= w * 0.18f) break
                r *= 0.97f
            }
            radius = r.coerceAtLeast(0f)
            supply = s
            takeUp = t
        } else {
            val s = Offset(w * 0.18f, h * 0.30f)
            val t = Offset(w * 0.62f, h * 0.72f)
            radius = minOf((t - s).getDistance() / 2.04f, w - t.x - w * 0.02f).coerceAtLeast(0f)
            supply = s
            takeUp = t
        }
        hubRadius = radius * REEL_HUB_FRACTION
        supplySide = if (supply.x > takeUp.x) 1f else -1f

        if (!landscape) {
            partUnit = radius * 0.72f
            rollerRadius = radius * 0.06f
            guideRadius = radius * 0.055f
            capstanRadius = 0f
            pinchRadius = 0f
            guide = beside(0f, 0.78f)
            rollers = listOf(beside(-0.75f, 1.07f), beside(0.5f, 0.95f))
            capstanGap = null
            capstan = null
            pinch = null
            // Portrait: the tape crosses from the first roller's corner side to the guide's reel side.
            val d = guide - rollers[0]
            val len = d.getDistance().coerceAtLeast(1f)
            val u = d / len
            val corner = Offset(-u.y, u.x) * supplySide
            val lean = ((rollerRadius + guideRadius) / len).coerceIn(0f, 1f)
            val v = u * lean + corner * sqrt((1f - lean * lean).coerceAtLeast(0f))
            run = DeckRun(rollers[0] + v * rollerRadius, guide - v * guideRadius, -supplySide)
            tapeNodes = listOf(
                TapeNode(rollers[0], rollerRadius),
                TapeNode(guide, guideRadius),
                TapeNode(rollers[1], rollerRadius),
            )
        } else {
            // Keep the left roller inside x >= 0 on narrow landscape stages, and scale the transport
            // unit when the run between the left margin and the take-up reel is compact.
            val leftRollerX = maxOf(supply.x - radius * 0.5f, radius * 0.08f)
            val capstanGapX = takeUp.x - radius * 1.12f
            val runLen = (capstanGapX - leftRollerX).coerceAtLeast(0f)
            val verticalSupplyRoom = (h - supply.y - radius).coerceAtLeast(0f) / 0.44f
            val verticalTakeUpRoom = (h - takeUp.y).coerceAtLeast(0f) / 0.22f
            val u = minOf(radius, runLen * 0.95f, verticalSupplyRoom, verticalTakeUpRoom).coerceAtLeast(0f)
            partUnit = u
            rollerRadius = u * 0.06f
            guideRadius = radius * 0.055f
            capstanRadius = u * 0.032f
            pinchRadius = u * 0.075f
            guide = Offset.Zero
            val cornerY = maxOf(takeUp.y, supply.y + radius + u * 0.22f)
            val runY = cornerY + rollerRadius
            val firstRoller = Offset(leftRollerX, cornerY)
            rollers = listOf(firstRoller)
            val gap = Offset(capstanGapX, runY)
            capstanGap = gap
            capstan = gap - Offset(0f, capstanRadius)
            pinch = gap + Offset(0f, pinchRadius)
            run = DeckRun(Offset(leftRollerX, runY), gap, 1f)
            tapeNodes = listOf(TapeNode(firstRoller, rollerRadius), TapeNode(gap, 0f))
        }
    }

    /** A point [along] the line joining the reels and [out] from it toward the open corner, in radii from its middle. */
    private fun beside(along: Float, out: Float): Offset {
        val d = takeUp - supply
        val len = d.getDistance().coerceAtLeast(1f)
        return (supply + takeUp) / 2f + d * (along * radius / len) +
            Offset(-d.y / len, d.x / len) * (supplySide * out * radius)
    }

    /** About how much tape lies between the reels, in radii. */
    val tapeLength: Float = (listOf(supply) + tapeNodes.map { it.center } + takeUp)
        .zipWithNext { a, b -> (b - a).getDistance() }.sum() / radius.coerceAtLeast(1f)

    /** About how far along the whole tape path the sensor sits (0 to 1). */
    val sensorShare: Float = ((rollers[0] - supply).getDistance() + (run.to - run.from).getDistance() * sensorAlong) /
        (tapeLength * radius).coerceAtLeast(1f)

    fun supplyPack(progress: Float): Float = radius * reelPackFraction(progress)
    fun takeUpPack(progress: Float): Float = radius * reelPackFraction(1f - progress)

    // Compatibility with the previous stage's names.
    val hub: Float get() = hubRadius
    val fullPack: Float get() = radius * REEL_FULL_FRACTION
    val emptyPack: Float get() = radius * REEL_CORE_FRACTION
}

internal typealias TapeLayout = ReelsGeometry

/** Clockwise angle, in degrees, of [point] around [center]. */
internal fun angleAround(center: Offset, point: Offset): Float =
    atan2(point.y - center.y, point.x - center.x) * DEGREES

/**
 * Where a line from [toward] touches the circle of [radius] around [center]. Of the two such points,
 * the one farther from [awayFrom] is used.
 */
internal fun tangentPoint(center: Offset, radius: Float, toward: Offset, awayFrom: Offset): Offset {
    val (p1, p2) = tangentPoints(center, radius, toward) ?: return toward
    return if ((p1 - awayFrom).getDistance() >= (p2 - awayFrom).getDistance()) p1 else p2
}

/** Both points where lines from [toward] touch the circle, or null when [toward] is inside it. */
private fun tangentPoints(center: Offset, radius: Float, toward: Offset): Pair<Offset, Offset>? {
    val d = toward - center
    val dist = d.getDistance()
    if (dist <= radius) return null
    val a = atan2(d.y, d.x)
    val b = acos((radius / dist).coerceIn(-1f, 1f))
    return Pair(
        center + Offset(cos(a + b) * radius, sin(a + b) * radius),
        center + Offset(cos(a - b) * radius, sin(a - b) * radius),
    )
}

/**
 * Where tape on a pack turning counter-clockwise (as both reels do while playing) meets it: where it
 * leaves for [other] when [leaving], or where it arrives from [other].
 */
internal fun packTangent(center: Offset, radius: Float, other: Offset, leaving: Boolean): Offset {
    val (p1, p2) = tangentPoints(center, radius, other) ?: return other
    fun agrees(p: Offset): Boolean {
        val out = p - center
        val travel = if (leaving) other - p else p - other
        // The edge's counter-clockwise direction at p is (out.y, -out.x).
        return out.y * travel.x - out.x * travel.y > 0f
    }
    return if (agrees(p1)) p1 else p2
}

/**
 * Radius of the wound tape, as a share of the reel's radius, at [progress]. The tape's area changes
 * steadily, so a supply pack thins slowly at first and quickly near the end, like a real reel.
 */
internal fun reelPackFraction(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    val core2 = REEL_CORE_FRACTION * REEL_CORE_FRACTION
    val full2 = REEL_FULL_FRACTION * REEL_FULL_FRACTION
    return sqrt(core2 + (full2 - core2) * (1f - p))
}

/** Change in angle from [from] to [to] degrees, taking the short way round. */
internal fun shortestTurn(from: Float, to: Float): Float {
    var d = (to - from) % 360f
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    return d
}

private val tapeDark = Color(0xFF17100B)
private val metalLight = Color(0xFFE9EBEF)
private val metalMid = Color(0xFFA9AEB6)
private val metalDark = Color(0xFF5E636B)

/** The colours one look of reel is drawn in. */
internal class ReelColors(
    val light: Color,
    val mid: Color,
    val dark: Color,
    val tapeMid: Color,
    val tapeEdge: Color,
    /** The tape where light catches it: the loose strand and the edges of its wound layers. */
    val tapeLight: Color,
    /** How strongly the brushed grain shows. */
    val grain: Float,
    /** How much of a cover filling the reel hides the finish under it. */
    val coverInk: Float,
)

/** [tint] as bright as [finish]: a metal dyed that colour keeps its own highlights and shadows. */
internal fun dyed(finish: Color, tint: Color): Color {
    fun Color.brightness() = 0.299f * red + 0.587f * green + 0.114f * blue
    val k = finish.brightness() / tint.brightness().coerceAtLeast(0.05f)
    return Color(
        (tint.red * k).coerceIn(0f, 1f), (tint.green * k).coerceIn(0f, 1f), (tint.blue * k).coerceIn(0f, 1f), finish.alpha,
    )
}

/** Aluminum finish with brown tape; a usable [palette] dyes the metal instead of painting over it. */
internal fun reelColors(palette: Color): ReelColors {
    val tint = palette.takeUnless { it == Color.Unspecified || it == Color.White || it.alpha == 0f }
    fun tinted(c: Color, amount: Float) =
        if (tint == null) c else lerp(c, dyed(c, tint), amount + 0.2f)
    return ReelColors(
        light = tinted(metalLight, 0.30f),
        mid = tinted(metalMid, 0.50f),
        dark = tinted(metalDark, 0.45f),
        tapeMid = Color(0xFF3A2619),
        tapeEdge = tapeDark,
        tapeLight = Color(0xFF8F6646),
        grain = 1f,
        coverInk = 0.80f,
    )
}

/** A reel's flange: a disc with three cut-out windows between [inner] and [outer]. */
private fun flangePath(center: Offset, radius: Float, inner: Float, outer: Float): Path {
    val disc = Path().apply { addOval(Rect(center, radius)) }
    return Path.combine(PathOperation.Difference, disc, flangeWindows(center, inner, outer, 84f))
}

private fun flangeWindows(center: Offset, inner: Float, outer: Float, sweep: Float): Path {
    val windows = Path()
    for (i in 0 until 3) {
        val start = i * 120f - 90f - sweep / 2f
        windows.arcTo(Rect(center, outer), start, sweep, forceMoveTo = true)
        windows.arcTo(Rect(center, inner), start + sweep, -sweep, forceMoveTo = false)
        windows.close()
    }
    return windows
}

// The wound tape's picture: its size in pixels.
private const val WOUND_PX = 1024

/**
 * A full pack of wound tape, painted once and then only turned and cropped, so its many layers cost
 * nothing per frame. The layers sit at fixed distances from the core: as a reel empties its outer ones
 * come off, rather than the pack shrinking. Uneven light along each layer, a few pale joins and faint
 * streaks across them make its turning visible.
 */
private fun woundTape(colors: ReelColors): ImageBitmap {
    val image = ImageBitmap(WOUND_PX, WOUND_PX)
    val half = WOUND_PX / 2f
    val c = Offset(half, half)
    val core = half * REEL_CORE_FRACTION
    val layer = half * TAPE_THICKNESS
    val random = Random(11)
    CanvasDrawScope().draw(
        Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(image),
        Size(WOUND_PX.toFloat(), WOUND_PX.toFloat()),
    ) {
        drawCircle(colors.tapeMid, half, c)
        fun arc(radius: Float, start: Float, sweep: Float, color: Color, width: Float) = drawArc(
            color, start, sweep, false, c - Offset(radius, radius), Size(radius * 2f, radius * 2f), style = Stroke(width),
        )
        // A few layers past full, so the pack's edge is never cut short.
        for (i in 0 until WOUND_LAYERS + 4) {
            val at = core + (i + 0.5f) * layer
            val tone = random.nextFloat()
            drawCircle(lerp(colors.tapeEdge, colors.tapeLight, 0.28f + 0.45f * tone), at, c, style = Stroke(layer))
            repeat(3) {
                val light = random.nextFloat() < 0.55f
                arc(
                    at, random.nextFloat() * 360f, 35f + random.nextFloat() * 75f,
                    if (light) colors.tapeLight.copy(alpha = 0.30f) else colors.tapeEdge.copy(alpha = 0.38f), layer,
                )
            }
            if (i % 9 == 4) arc(at, random.nextFloat() * 360f, 16f, lerp(colors.tapeLight, Color.White, 0.35f).copy(alpha = 0.7f), layer * 0.7f)
        }
        for (i in 0 until 5) {
            drawArc(
                colors.tapeLight.copy(alpha = 0.10f), i * 72f + random.nextFloat() * 40f, 9f + random.nextFloat() * 8f, true,
                Offset.Zero, size,
            )
        }
        // The gap between one turn of the tape and the next is a single spiral, as on a real reel.
        val spiral = Path()
        val steps = (WOUND_LAYERS + 4) * 72
        for (i in 0..steps) {
            val a = -i * 5f / DEGREES
            val radius = core + i / 72f * layer
            val x = half + cos(a) * radius
            val y = half + sin(a) * radius
            if (i == 0) spiral.moveTo(x, y) else spiral.lineTo(x, y)
        }
        drawPath(spiral, Color.Black.copy(alpha = 0.55f), style = Stroke(layer * 0.28f))
    }
    return image
}

/** Everything one reel needs to draw, built once per size and colour; [wound] is the picture from [woundTape]. */
private class ReelArt(center: Offset, val radius: Float, val colors: ReelColors, density: Float, wound: ImageBitmap?) {
    val c = center
    private val safeR = radius.coerceAtLeast(1f)
    private val safeHub = (safeR * REEL_HUB_FRACTION).coerceAtLeast(1f)
    val flange = if (radius <= 0f) Path() else flangePath(center, radius, radius * WINDOW_INNER_FRACTION, radius * WINDOW_OUTER_FRACTION)
    val windows = if (radius <= 0f) Path() else Path.combine(PathOperation.Difference, Path().apply { addOval(Rect(center, radius)) }, flange)
    val brushed = colors.let { k ->
        val hi = lerp(k.mid, k.light, k.grain.coerceAtMost(1f))
        val lo = lerp(k.mid, k.dark, (k.grain * 0.9f).coerceAtMost(1f))
        Brush.sweepGradient(
            0f to k.mid, 0.08f to hi, 0.18f to lo,
            0.32f to k.mid, 0.46f to hi, 0.58f to lo,
            0.70f to k.mid, 0.83f to hi, 0.93f to lo,
            1f to k.mid,
            center = center,
        )
    }
    val dome = Brush.radialGradient(
        0f to Color.White.copy(alpha = 0.18f), 0.6f to Color.Transparent,
        center = center + Offset(-safeR * 0.35f, -safeR * 0.45f), radius = (safeR * 1.3f).coerceAtLeast(1f),
    )
    val tapeSheen = Brush.sweepGradient(
        0f to Color.Transparent, 0.10f to Color(0x40FFE2C4), 0.17f to Color.Transparent,
        0.55f to Color.Transparent, 0.62f to Color(0x2EFFE2C4), 0.69f to Color.Transparent,
        1f to Color.Transparent,
        center = center,
    )
    val tape = if (wound == null) SolidColor(colors.tapeMid) else ShaderBrush(ImageShader(wound))
    val shadow = Brush.radialGradient(
        0.80f to Color.Black.copy(alpha = 0.55f), 1f to Color.Transparent,
        center = center + Offset(0f, safeR * 0.04f), radius = (safeR * 1.10f).coerceAtLeast(1f),
    )
    val hubRing = Brush.sweepGradient(
        0f to colors.mid.copy(alpha = 1f), 0.15f to colors.light.copy(alpha = 1f), 0.35f to colors.dark.copy(alpha = 1f),
        0.6f to colors.light.copy(alpha = 1f), 0.85f to colors.dark.copy(alpha = 1f), 1f to colors.mid.copy(alpha = 1f),
        center = center,
    )
    val hubGloss = Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.22f), 0.45f to Color.Transparent,
        start = center + Offset(-safeHub, -safeHub), end = center + Offset(safeHub, safeHub),
    )
    val spindleBrush = Brush.radialGradient(
        0f to metalLight, 0.7f to metalMid, 1f to metalDark,
        center = center + Offset(-safeHub * 0.04f, -safeHub * 0.04f), radius = (safeHub * 0.2f).coerceAtLeast(1f),
    )
    // The finish's own highlights and shadows, where [brushed] has them, to fall across the hub.
    val coverLight = colors.let { k ->
        val hi = k.light.copy(alpha = 0.34f * k.grain)
        val lo = k.dark.copy(alpha = 0.46f * k.grain)
        val none = k.mid.copy(alpha = 0f)
        Brush.sweepGradient(
            0f to none, 0.08f to hi, 0.18f to lo,
            0.32f to none, 0.46f to hi, 0.58f to lo,
            0.70f to none, 0.83f to hi, 0.93f to lo,
            1f to none,
            center = center,
        )
    }
    // The fine rings a lathe leaves, running on from the hub into the rim.
    val turned = Brush.radialGradient(
        *Array(TURNED_RINGS * 2) { i ->
            val strength = (0.05f + 0.05f * ((i * 7) % 5) / 4f) * colors.grain
            i / (TURNED_RINGS * 2f - 1f) to (if (i % 2 == 0) Color.White else Color.Black).copy(alpha = strength)
        },
        center = center, radius = safeR,
    )
    val coverGloss = Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.20f), 0.42f to Color.Transparent, 0.72f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.22f),
        start = center - Offset(safeR, safeR) * 0.7f, end = center + Offset(safeR, safeR) * 0.7f,
    )
    val rim = 1.2f * density
}

/**
 * Draws a reel up to its wound tape of radius [pack]: what lies behind the loose tape joining it. Tape
 * winds [onto] the take-up reel in the opposite sense to the way it comes off the supply reel, so there
 * the picture is mirrored and its layers are seen growing outward instead of coming off.
 */
private fun DrawScope.drawReelBase(art: ReelArt, pack: Float, angle: Float, onto: Boolean) {
    val c = art.c
    val r = art.radius
    if (r <= 0f || pack <= 0f) return
    drawCircle(art.shadow, r * 1.10f, c + Offset(0f, r * 0.04f))
    drawCircle(Color(0xFF0B0B0D), r, c)
    // The pack throws a soft shadow on the reel's back, so it reads as a thick roll.
    drawCircle(Color.Black.copy(alpha = 0.6f), pack + art.rim * 2f, c + Offset(0f, art.rim))
    val half = WOUND_PX / 2f
    withTransform({
        translate(c.x, c.y)
        rotate(angle, Offset.Zero)
        scale(r / half, if (onto) -r / half else r / half, Offset.Zero)
        translate(-half, -half)
    }) { drawCircle(art.tape, pack * half / r, Offset(half, half)) }
    // The light stays put while the tape turns under it.
    drawCircle(art.tapeSheen, pack, c)
    // The outermost turn, in the loose tape's own colour and thickness: the loose tape is its other end.
    val tape = r * TAPE_THICKNESS
    drawCircle(Color.Black.copy(alpha = 0.45f), pack - tape / 2f, c, style = Stroke(tape * 1.5f))
    drawCircle(art.colors.tapeLight, pack - tape / 2f, c, style = Stroke(tape))
}

/** Draws the front of a reel, over its tape: the turning flange, its edge and a bare hub when [blankHub]. */
private fun DrawScope.drawReelFront(art: ReelArt, angle: Float, blankHub: Boolean) {
    val c = art.c
    val r = art.radius
    if (r <= 0f) return
    val hub = r * REEL_HUB_FRACTION
    rotate(angle, c) {
        clipPath(art.flange) {
            rotate(-angle, c) {
                drawCircle(art.brushed, r, c)
                drawCircle(art.dome, r, c)
            }
        }
        drawPath(art.windows, Color.White.copy(alpha = 0.22f), style = Stroke(art.rim))
    }
    drawCircle(Color.White.copy(alpha = 0.35f), r - art.rim / 2f, c, style = Stroke(art.rim))
    drawCircle(Color.Black.copy(alpha = 0.35f), r * 0.985f, c, style = Stroke(art.rim))
    if (blankHub) {
        // A reel without a cover: a plain brushed hub with a darker centre.
        drawCircle(art.brushed, hub, c)
        drawCircle(Color.Black.copy(alpha = 0.35f), hub * 0.62f, c)
    }
}

/** The last few wound-tape pictures, shared by every reel on screen; the LRU keeps native bitmaps bounded. */
private object WoundTapeCache {
    private val images = object : LinkedHashMap<Color, ImageBitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Color, ImageBitmap>?) = size > 4
    }

    @Synchronized
    fun ready(colors: ReelColors): ImageBitmap? = images[colors.tapeMid]

    @Synchronized
    fun get(colors: ReelColors): ImageBitmap =
        ready(colors) ?: woundTape(colors).also { images[colors.tapeMid] = it }
}

/** The wound-tape picture for [colors], painted off the main thread; null for the moment before it is ready. */
@Composable
private fun rememberWoundTape(colors: ReelColors): ImageBitmap? {
    val image = remember(colors.tapeMid) { mutableStateOf(WoundTapeCache.ready(colors)) }
    LaunchedEffect(image) {
        if (image.value == null) image.value = withContext(Dispatchers.Default) { WoundTapeCache.get(colors) }
    }
    return image.value
}

/** The metal ring and turning spindle over a hub (drawn above the album art on the supply reel). */
private fun DrawScope.drawHubFittings(art: ReelArt, angle: Float) {
    if (art.radius <= 0f) return
    val c = art.c
    val hub = art.radius * REEL_HUB_FRACTION
    drawCircle(art.hubGloss, hub, c)
    drawCoverFinish(art, hub)
    drawCircle(art.hubRing, hub * 1.03f, c, style = Stroke(hub * 0.09f))
    drawSpindle(art, angle)
}

/**
 * The finish over the artwork in a reel's hub, so the two read as one piece: its light, which stays put as
 * the reel turns, its grain, and the machined rings of the metal around it.
 */
private fun DrawScope.drawCoverFinish(art: ReelArt, radius: Float) {
    val c = art.c
    if (radius <= 0f) return
    drawCircle(art.coverLight, radius, c)
    drawCircle(art.turned, radius, c)
    drawCircle(art.coverGloss, radius, c)
}

/** The turning spindle at the middle of a reel. */
private fun DrawScope.drawSpindle(art: ReelArt, angle: Float) {
    val c = art.c
    val hub = art.radius * REEL_HUB_FRACTION
    if (hub <= 0f) return
    drawCircle(Color.Black.copy(alpha = 0.5f), hub * 0.2f, c)
    drawCircle(art.spindleBrush, hub * 0.17f, c)
    rotate(angle, c) {
        for (i in 0 until 3) {
            rotate(i * 120f, c) {
                drawLine(metalDark, c, c + Offset(0f, -hub * 0.17f), strokeWidth = hub * 0.05f, cap = StrokeCap.Round)
            }
        }
    }
    drawCircle(Color(0xFF111215), hub * 0.05f, c)
}

// Just short of a full turn, which an arc would treat as none at all.
private const val WRAP_DEGREES = 359f

/** Cached brushes, paths, and scratch buffers for the fixed deck parts and tape strip at one size. */
private class RollerArt(val center: Offset, val radius: Float) {
    val brush: Brush = Brush.radialGradient(
        0f to metalLight, 0.6f to metalMid, 1f to metalDark,
        center = center + Offset(-radius * 0.3f, -radius * 0.3f),
        radius = (radius * 1.2f).coerceAtLeast(1f),
    )
}

private class DeckArt(val g: ReelsGeometry) {
    private val u = g.partUnit.coerceAtLeast(1f)
    val headSteel: Brush = Brush.horizontalGradient(
        0f to metalMid, 0.35f to metalLight, 0.7f to metalMid, 1f to metalDark,
        startX = -0.17f * u, endX = 0.17f * u,
    )
    val shade: Brush = SolidColor(Color.Black.copy(alpha = 0.4f))
    val shieldPlate: Brush = Brush.verticalGradient(
        0f to Color(0xFF17181B), 1f to Color(0xFF2A2C31),
        startY = 0f, endY = (0.12f * u).coerceAtLeast(1f),
    )
    val foamPad: Brush = Brush.verticalGradient(
        0f to Color(0xFFE9DDBF), 1f to Color(0xFFB9A67F),
        startY = 0f, endY = (0.07f * u).coerceAtLeast(1f),
    )
    val headCan: Brush = Brush.verticalGradient(
        0f to metalMid, 0.6f to metalDark, 1f to Color(0xFF26272B),
        startY = -0.17f * u, endY = -0.02f * u,
    )
    val headFace: Brush = Brush.horizontalGradient(
        0f to metalMid, 0.5f to Color.White, 1f to metalMid,
        startX = -0.1f * u, endX = 0.1f * u,
    )
    val spring: Path = Path().apply {
        moveTo(-0.145f * u, 0.095f * u)
        quadraticTo(0f, 0.055f * u, 0.145f * u, 0.095f * u)
    }
    val springStroke: Stroke = Stroke(0.016f * u, cap = StrokeCap.Round)

    val sensorBody: Brush = Brush.verticalGradient(
        0f to Color(0xFF45474E), 1f to Color(0xFF17181B),
        startY = -0.14f * u, endY = 0.09f * u,
    )
    val sensorLamp: Offset = Offset(0f, -0.095f * u)
    val sensorGlow: Brush = Brush.radialGradient(
        0f to Color(0x9959F08A), 1f to Color.Transparent,
        center = sensorLamp, radius = (0.07f * u).coerceAtLeast(1f),
    )

    val rollers: List<RollerArt> = g.rollers.map { RollerArt(it, g.rollerRadius) }
    val guide: RollerArt? = if (!g.hasTransport) RollerArt(g.guide, g.guideRadius) else null
    val pinchRubber: Brush? = g.pinch?.let { p ->
        val r = g.pinchRadius
        Brush.radialGradient(
            0f to Color(0xFF3A3B40), 0.7f to Color(0xFF18181B), 1f to Color(0xFF0B0B0D),
            center = p + Offset(-r * 0.3f, -r * 0.3f), radius = (r * 1.2f).coerceAtLeast(1f),
        )
    }
    val pinchHub: RollerArt? = g.pinch?.let { RollerArt(it, g.pinchRadius * 0.38f) }
    val capstan: RollerArt? = g.capstan?.let { RollerArt(it, g.capstanRadius) }

    val wholeTapePath: Path = Path()
    val tapeWidth: Float = g.radius * TAPE_THICKNESS
    val tapeShadowStroke: Stroke = Stroke(tapeWidth * 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val tapeMainStroke: Stroke = Stroke(tapeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val glint: Float = g.radius * 0.22f
    val gap: Float = g.radius * 0.33f
    private val dashIntervals: FloatArray = floatArrayOf(glint.coerceAtLeast(1f), gap.coerceAtLeast(1f))
    private val glintStrokes = arrayOfNulls<Stroke>(64)

    fun glintStroke(phase: Float): Stroke {
        val slot = ((phase / (glint + gap) * glintStrokes.size).toInt()).coerceIn(0, glintStrokes.lastIndex)
        glintStrokes[slot]?.let { return it }
        return Stroke(
            tapeWidth * 0.4f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
            pathEffect = PathEffect.dashPathEffect(dashIntervals, (slot + 0.5f) * (glint + gap) / glintStrokes.size),
        ).also {
            glintStrokes[slot] = it
        }
    }
}

/**
 * Populates [out] with the seated tape as one unbroken line: the outermost turn of the supply pack,
 * over the deck's rollers (and through the landscape transport), and on round the outermost turn of
 * the take-up pack.
 */
private fun fillTapePath(out: Path, g: ReelsGeometry, supplyPack: Float, takeUpPack: Float) {
    out.reset()
    val nodes = g.tapeNodes
    val start = packTangent(g.supply, supplyPack, nodes.first().center, leaving = true)
    val end = packTangent(g.takeUp, takeUpPack, nodes.last().center, leaving = false)
    out.arcTo(Rect(g.supply, supplyPack), angleAround(g.supply, start) + WRAP_DEGREES, -WRAP_DEGREES, forceMoveTo = true)
    out.lineTo(start.x, start.y)
    var previous = start
    for (i in nodes.indices) {
        val node = nodes[i]
        val next = nodes.getOrNull(i + 1)?.center ?: end
        val c = node.center
        if (node.radius < 0.5f) {
            out.lineTo(c.x, c.y)
            previous = c
            continue
        }
        // Wrap the outside of the roller: the side away from the corner the tape turns through.
        val toPrevious = (previous - c).let { it / it.getDistance().coerceAtLeast(0.001f) }
        val toNext = (next - c).let { it / it.getDistance().coerceAtLeast(0.001f) }
        val inside = c + (toPrevious + toNext) * (g.radius * 4f)
        val entry = tangentPoint(c, node.radius, previous, inside)
        val exit = tangentPoint(c, node.radius, next, inside)
        out.lineTo(entry.x, entry.y)
        val from = angleAround(c, entry)
        out.arcTo(Rect(c, node.radius), from, shortestTurn(from, angleAround(c, exit)), false)
        previous = exit
    }
    out.lineTo(end.x, end.y)
    out.arcTo(Rect(g.takeUp, takeUpPack), angleAround(g.takeUp, end), -WRAP_DEGREES, forceMoveTo = false)
}

/** Draws the tape between the packs; [travel] is how far it has run, in reel radii, for the moving glints. */
private fun DrawScope.drawTape(
    deck: DeckArt,
    supplyPack: Float,
    takeUpPack: Float,
    travel: Float,
    colors: ReelColors,
) {
    val g = deck.g
    if (g.radius <= 1f) return
    val width = deck.tapeWidth
    val supplyTurn = (supplyPack - width / 2f).coerceAtLeast(0.5f)
    val takeUpTurn = (takeUpPack - width / 2f).coerceAtLeast(0.5f)
    fillTapePath(deck.wholeTapePath, g, supplyTurn, takeUpTurn)
    drawPath(deck.wholeTapePath, Color.Black.copy(alpha = 0.45f), style = deck.tapeShadowStroke)
    drawPath(deck.wholeTapePath, colors.tapeLight, style = deck.tapeMainStroke)
    val period = deck.glint + deck.gap
    if (period > 0.5f && deck.glint >= 1f && deck.gap >= 1f) {
        val raw = -travel * g.radius
        val phase = ((raw % period) + period) % period
        drawPath(deck.wholeTapePath, Color(0x66FFE2C4), style = deck.glintStroke(phase))
    }
}

/** A polished steel roller turned by [angle] degrees, with a dark axle and three marks. */
private fun DrawScope.drawSteelRoller(roller: RollerArt, angle: Float = 0f) {
    val c = roller.center
    val r = roller.radius
    if (r <= 0f) return
    drawCircle(Color.Black.copy(alpha = 0.4f), r * 1.25f, c + Offset(0f, r * 0.3f))
    drawCircle(roller.brush, r, c)
    for (i in 0 until 3) {
        val a = (angle + i * 120f) / DEGREES
        drawCircle(metalDark, r * 0.13f, c + Offset(cos(a), sin(a)) * (r * 0.64f))
    }
    drawCircle(Color(0xFF1A1B1F), r * 0.3f, c)
}

/** Draws [block] with the tape running left to right through the origin at [along] the run, the pad side down. */
private inline fun DrawScope.onRun(g: ReelsGeometry, along: Float, crossinline block: DrawScope.() -> Unit) {
    val run = g.run
    val at = run.at(along)
    withTransform({
        translate(at.x, at.y)
        rotate(angleAround(run.from, run.to), Offset.Zero)
        scale(1f, run.padSide, Offset.Zero)
    }) { block() }
}

/**
 * The tape head with, across the tape from it, the foam pad that presses the tape on: a pale felt block on
 * a bronze leaf spring, inside the magnetic shield's bent metal plate.
 */
private fun DrawScope.drawHeadAndPad(deck: DeckArt) {
    val u = deck.g.partUnit
    if (u <= 0f) return
    fun box(l: Float, t: Float, w: Float, h: Float, brush: Brush, corner: Float) =
        drawRoundRect(brush, Offset(l * u, t * u), Size(w * u, h * u), CornerRadius(corner * u))

    // The shield: a plate along the back with an arm up each side of the pad.
    box(-0.175f, 0.03f, 0.35f, 0.115f, deck.shade, 0.02f)
    box(-0.17f, 0.035f, 0.34f, 0.09f, deck.shieldPlate, 0.015f)
    box(-0.17f, 0.105f, 0.34f, 0.025f, deck.headSteel, 0.01f)
    box(-0.17f, 0.03f, 0.022f, 0.1f, deck.headSteel, 0.008f)
    box(0.148f, 0.03f, 0.022f, 0.1f, deck.headSteel, 0.008f)

    // The leaf spring, bowed toward the tape under the pad.
    drawPath(deck.spring, Color(0xFFC98B4A), style = deck.springStroke)

    // The foam pad, with its open pores.
    box(-0.075f, 0f, 0.15f, 0.07f, deck.foamPad, 0.014f)
    for (i in 0 until 12) {
        val x = -0.062f + (i % 6) * 0.025f + (i / 6) * 0.008f
        val y = 0.03f + (i / 6) * 0.02f + (i % 2) * 0.006f
        drawCircle(Color(0xFF8C7A56).copy(alpha = 0.75f), 0.0055f * u, Offset(x * u, y * u))
    }

    // The head: its can, polished face, and the gap that reads the tape.
    box(-0.135f, -0.165f, 0.27f, 0.17f, deck.shade, 0.03f)
    box(-0.13f, -0.17f, 0.26f, 0.15f, deck.headCan, 0.025f)
    box(-0.1f, -0.055f, 0.2f, 0.055f, deck.headFace, 0.02f)
    drawLine(Color(0xFF1A1B1F), Offset(0f, -0.055f * u), Offset.Zero, strokeWidth = (0.01f * u).coerceAtLeast(1f))
    drawCircle(metalLight, 0.016f * u, Offset(-0.085f * u, -0.125f * u))
    drawCircle(Color(0xFF3A3C42), 0.007f * u, Offset(-0.085f * u, -0.125f * u))
    drawCircle(metalLight, 0.016f * u, Offset(0.085f * u, -0.125f * u))
    drawCircle(Color(0xFF3A3C42), 0.007f * u, Offset(0.085f * u, -0.125f * u))
}

/** The optical tape sensor: a dark fork round the tape, its lamp on one side and its eye on the other. */
private fun DrawScope.drawTapeSensor(deck: DeckArt, tape: Boolean) {
    val u = deck.g.partUnit
    if (u <= 0f) return
    val w = 0.13f * u
    val corner = CornerRadius(0.018f * u)
    drawRoundRect(Color.Black.copy(alpha = 0.4f), Offset(-w * 0.54f, -0.135f * u), Size(w * 1.08f, 0.235f * u), corner)
    drawRoundRect(deck.sensorBody, Offset(-w / 2f, -0.14f * u), Size(w, 0.11f * u), corner)
    drawRoundRect(deck.sensorBody, Offset(-w / 2f, 0.03f * u), Size(w, 0.06f * u), corner)
    // The beam's lens on each side of the tape.
    drawCircle(Color(0xFF7A2B2B), 0.014f * u, Offset(0f, -0.036f * u))
    drawCircle(Color(0xFF7A2B2B), 0.014f * u, Offset(0f, 0.036f * u))
    if (tape) drawCircle(deck.sensorGlow, 0.07f * u, deck.sensorLamp)
    drawCircle(if (tape) Color(0xFF7CF7A3) else Color(0xFF2B4A35), 0.02f * u, deck.sensorLamp)
}

/**
 * The deck's fixed parts, which stay put while the tape runs: portrait's three rollers, or the
 * landscape transport's guide rollers, capstan and rubber pinch roller, and on both the sensor, head, foam
 * pad and magnetic shield. The rollers turn with the tape that has run over them ([travel], in reel
 * radii), and the sensor's light is on while there is tape in it ([tapeInSensor]).
 */
private fun DrawScope.drawDeck(deck: DeckArt, travel: Float, tapeInSensor: Boolean) {
    val g = deck.g
    if (g.radius <= 1f) return
    fun turned(r: Float) = (travel * g.radius / r.coerceAtLeast(0.5f) * DEGREES) % 360f
    onRun(g, g.headAlong) { drawHeadAndPad(deck) }
    onRun(g, g.sensorAlong) { drawTapeSensor(deck, tapeInSensor) }
    val rollerAngle = -turned(g.rollerRadius)
    for (i in deck.rollers.indices) drawSteelRoller(deck.rollers[i], rollerAngle)
    if (!g.hasTransport) {
        // The tape runs over its other side, so it turns the other way.
        deck.guide?.let { drawSteelRoller(it, turned(g.guideRadius)) }
        return
    }
    val pinchCenter = g.pinch
    val pinchRubber = deck.pinchRubber
    val pinchHub = deck.pinchHub
    if (pinchCenter != null && pinchRubber != null && pinchHub != null && g.pinchRadius > 0f) {
        val r = g.pinchRadius
        drawCircle(Color.Black.copy(alpha = 0.4f), r * 1.15f, pinchCenter + Offset(0f, r * 0.25f))
        drawCircle(pinchRubber, r, pinchCenter)
        drawSteelRoller(pinchHub, turned(r))
    }
    deck.capstan?.let { drawSteelRoller(it) }
}

/** Degrees per second of the reels while the tape plays. */
private const val TapeSpinDegPerSec = 12f

/** Last phase per song, so a returning track does not restart its reels. */
private val tapePhases = object : LinkedHashMap<String, Float>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?) = size > 8
}
