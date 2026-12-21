package com.nocturne.music.ui.player

import android.content.res.Configuration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nocturne.music.ui.theme.Au
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.isActive

/**
 * Geometry and shading ratios are copied from
 * `ReChord-main/sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/player/VinylRecord.kt`.
 * Every number below is that file's ratio of the record radius, so the drawing scales with the pane
 * instead of the pixel grid.
 *
 * The vinyl stage: a wax disc with grooves and a turning artwork label, plus the tonearm resting on it.
 *
 * The tonearm tracks [positionMs] over [durationMs]; dragging the record scrubs and reports the target through [onSeek].
 * Only the wax and the label turn; the grooves, their sheen and the needle glint stay fixed. The wax is tinted by the
 * theme palette, darkened the way the reference record darkens its own album colour.
 */
@Composable
fun VinylStage(
    item: MediaItem?,
    playing: Boolean,
    modifier: Modifier = Modifier,
    positionMs: () -> Long = { 0L },
    durationMs: Long = 0L,
    onSeek: ((Long) -> Unit)? = null,
    landscape: Boolean = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE,
) {
    val c = Au.colors
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var lifecycleStarted by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            lifecycleStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Rotation clock: one phase per track, so a new song starts on the outer groove instead of restarting at 0.
    val trackKey = item?.mediaId ?: ""
    var rotation by remember(trackKey) { mutableFloatStateOf(recordPhases[trackKey] ?: 0f) }
    val spin = remember(trackKey) {
        Animatable(if (playing && lifecycleStarted) VINYL_SPIN_DEG_PER_SEC else 0f)
    }
    DisposableEffect(trackKey) {
        onDispose { recordPhases[trackKey] = rotation }
    }
    LaunchedEffect(playing, lifecycleStarted, trackKey) {
        when {
            !lifecycleStarted -> spin.snapTo(0f)
            playing -> spin.animateTo(VINYL_SPIN_DEG_PER_SEC, tween(260, easing = FastOutSlowInEasing))
            else -> spin.animateTo(0f, tween(230))
        }
    }
    LaunchedEffect(playing, lifecycleStarted, trackKey) {
        if (!lifecycleStarted) return@LaunchedEffect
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
    val settled by animateFloatAsState(progress, tween(180, easing = LinearEasing), label = "vinylProgress")
    var scrub by remember { mutableStateOf<Float?>(null) }
    val shown = scrub ?: settled
    val shownLatest by rememberUpdatedState(shown)
    val pauseLift by animateFloatAsState(
        if (playing) 0f else 0.42f,
        spring(dampingRatio = 0.84f, stiffness = 420f),
        label = "vinylPauseLift",
    )
    val seekLift by animateFloatAsState(if (scrub != null) 1f else 0f, tween(180), label = "vinylSeekLift")
    // Wax colour: the palette darkened toward near-black, then tinted and given an accent the way the reference does.
    val palette = c.accent
    val neutral = c.neutral || palette == Color.White || palette == Color.Unspecified
    val waxBase = if (neutral) {
        Color(0xFF17181A)
    } else {
        lerp(palette.copy(alpha = 1f), Color(0xFF141416), if (palette.luminance() > 0.55f) 0.34f else 0.16f)
    }
    val waxTint = lerp(waxBase, Color.White, if (neutral) 0.44f else 0.60f)

    // The stage clips the record: in landscape the disc is bigger than the pane and must bleed, not shrink.
    Box(modifier.clipToBounds()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val bottomInset = with(density) { RecordBottomInset.toPx() }
            val geometry = with(density) { RecordGeometry(Size(maxWidth.toPx(), maxHeight.toPx()), bottomInset) }
            val radiusDp = with(density) { geometry.radius.toDp() }
            val left = with(density) { (geometry.center.x - geometry.radius).toDp() }
            val top = with(density) { (geometry.center.y - geometry.radius).toDp() }
            // Label diameter is 1.032r, i.e. a label radius of 0.516 of the record radius.
            val labelSize = radiusDp * 1.032f

            // Soft resting shadow under the disc.
            Box(
                Modifier.fillMaxSize().drawWithCache {
                    val g = RecordGeometry(size, bottomInset)
                    val at = g.center + Offset(g.radius * 0.024f, g.radius * 0.057f)
                    val outer = (g.radius * 1.16f).coerceAtLeast(1f)
                    val shadow = Brush.radialGradient(
                        0.84f to Color.Black.copy(alpha = 0.70f),
                        0.93f to Color.Black.copy(alpha = 0.19f),
                        1f to Color.Transparent,
                        center = at,
                        radius = outer,
                    )
                    onDrawBehind {
                        if (g.radius <= 0f) return@onDrawBehind
                        drawCircle(shadow, outer, at)
                    }
                },
            )

            Box(
                Modifier.offset(left, top)
                    .wrapContentSize(Alignment.TopStart, unbounded = true)
                    .requiredSize(radiusDp * 2f),
            ) {
                // Wax: the only part of the disc that turns with playback, cached as one display list.
                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer { rotationZ = rotation }
                        .drawWithCache {
                            val r = size.minDimension / 2f
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val wax = Brush.radialGradient(
                                0.44f to waxBase.copy(alpha = 0.82f),
                                0.56f to waxTint.copy(alpha = 0.44f),
                                0.82f to Color.Transparent,
                                0.96f to waxTint.copy(alpha = 0.46f),
                                1f to waxBase.copy(alpha = 0.78f),
                                center = center,
                                radius = r.coerceAtLeast(1f),
                            )
                            onDrawBehind {
                                if (r <= 0f) return@onDrawBehind
                                drawCircle(waxBase, r, center)
                                drawCircle(wax, r, center)
                            }
                        },
                )
                // Grooves, sheen and rim: fixed, so the light never turns with the wax.
                Box(
                    Modifier.fillMaxSize().drawWithCache {
                        val r = size.minDimension / 2f
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val grooveCache = buildGrooveOverlayCache(center, r.coerceAtLeast(1f), 1.2.dp.toPx(), 2.2.dp.toPx())
                        onDrawBehind {
                            if (r <= 0f) return@onDrawBehind
                            drawGrooveOverlay(center, r, false, grooveCache)
                        }
                    },
                )
                // Artwork label, turning on the same phase as the wax.
                Box(Modifier.align(Alignment.Center).size(labelSize)) {
                    Box(Modifier.fillMaxSize().clip(CircleShape).background(c.surfaceHigh)) {
                        AsyncImage(
                            model = artworkRequest,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().graphicsLayer { rotationZ = rotation },
                        )
                    }
                    Canvas(Modifier.fillMaxSize()) {
                        val lr = size.minDimension / 2f
                        val lc = Offset(size.width / 2f, size.height / 2f)
                        drawCircle(Color.Black.copy(alpha = 0.28f), lr - 0.8f, lc, style = Stroke(1.6f))
                        drawCircle(Color.White.copy(alpha = 0.14f), lr * 0.94f, lc, style = Stroke(1f))
                    }
                }
            }

            // Static plinth mount, cue lever and gimbal base of the tonearm.
            Box(
                Modifier.fillMaxSize().drawWithCache {
                    val g = RecordGeometry(size, bottomInset)
                    val u = g.unit
                    val mountSize = Size(u * 0.148f, u * 0.248f)
                    val mount = g.pivot - Offset(mountSize.width * 0.5f, mountSize.height * 0.34f)
                    val round = CornerRadius(mountSize.width * 0.46f)
                    val cueBase = g.pivot + Offset(u * 0.044f, u * 0.095f)
                    val mountFill = Brush.verticalGradient(
                        listOf(Color(0xFF353A43), Color(0xFF1A1D24), Color(0xFF0E1015)),
                        mount.y,
                        mount.y + mountSize.height,
                    )
                    val outerRingFill = Brush.radialGradient(
                        listOf(Color(0xFFDCE3EC), Color(0xFF9EA6B2), Color(0xFF535A66)),
                        center = g.pivot - Offset(u * 0.014f, u * 0.016f),
                        radius = (u * 0.066f).coerceAtLeast(1f),
                    )
                    val bearingWellFill = Brush.radialGradient(
                        listOf(Color(0xFF1F232B), Color(0xFF0D0F14)),
                        center = g.pivot + Offset(u * 0.008f, u * 0.008f),
                        radius = (u * 0.048f).coerceAtLeast(1f),
                    )
                    val innerCapFill = Brush.radialGradient(
                        listOf(Color(0xFFC8D0DA), Color(0xFF7B8390), Color(0xFF3B404A)),
                        center = g.pivot - Offset(u * 0.010f, u * 0.010f),
                        radius = (u * 0.042f).coerceAtLeast(1f),
                    )
                    onDrawBehind {
                        if (g.radius <= 1f) return@onDrawBehind
                        for (i in 1..4) {
                            val spread = i * u * 0.003f
                            drawRoundRect(
                                Color.Black.copy(alpha = 0.07f),
                                mount + Offset(u * 0.011f - spread, u * 0.017f - spread),
                                Size(mountSize.width + spread * 2f, mountSize.height + spread * 2f),
                                round,
                            )
                        }
                        drawRoundRect(mountFill, mount, mountSize, round)
                        drawLine(Color(0xFFB6BFC9), cueBase, cueBase + Offset(u * 0.022f, u * 0.014f), u * 0.0055f, StrokeCap.Round)
                        drawCircle(Color(0xFFE3E8F0), u * 0.0065f, cueBase + Offset(u * 0.024f, u * 0.015f))
                        drawCircle(outerRingFill, u * 0.058f, g.pivot)
                        drawCircle(bearingWellFill, u * 0.047f, g.pivot)
                        drawCircle(innerCapFill, u * 0.039f, g.pivot)
                    }
                },
            )

            // Moving arm and record-only seek target. Empty stage taps and drags do not change playback position.
            Canvas(
                Modifier.fillMaxSize()
                    .then(
                        if (durationMs > 0L) Modifier.semantics {
                            contentDescription = "Vinyl playback position"
                            progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                            if (onSeek != null) setProgress { value ->
                                onSeek((value.coerceIn(0f, 1f) * durationMs).toLong())
                                true
                            }
                        } else Modifier.semantics { contentDescription = "Vinyl record" },
                    )
                    .pointerInput(durationMs, onSeek, landscape) {
                    val seek = onSeek ?: return@pointerInput
                    if (durationMs <= 0L) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val g = RecordGeometry(Size(size.width.toFloat(), size.height.toFloat()), bottomInset)
                        if (!g.containsVisibleRecord(down.position)) return@awaitEachGesture

                        var from = shownLatest
                        var last = down.position
                        var dragging = false
                        try {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed) break
                                if (!change.pressed) break
                                val point = change.position
                                if (!dragging && (point - down.position).getDistance() < viewConfiguration.touchSlop) continue
                                val before = (if (dragging) last else down.position) - g.pivot
                                val after = point - g.pivot
                                val delta = atan2(after.y, after.x) - atan2(before.y, before.x)
                                val next = g.fraction(g.angle(from) + atan2(sin(delta), cos(delta)))
                                dragging = true
                                change.consume()
                                from = next
                                last = point
                                scrub = next
                                seek((next * durationMs).toLong())
                            }
                        } finally {
                            if (dragging) scrub = null
                        }
                    }
                },
            ) {
                val g = RecordGeometry(size, bottomInset)
                if (g.radius <= 1f) return@Canvas
                val u = g.unit
                val raised = maxOf(pauseLift, seekLift)
                // Without a known length the arm rests just outside the outer groove.
                val armProgress = if (durationMs > 0L) shownLatest else TONEARM_REST_EDGE
                // Needle-tip light arc: a soft dynamic glint that follows the stylus over the grooves.
                run {
                    val tip = g.tip(armProgress)
                    val activeRadius = (tip - g.center).getDistance()
                    if (activeRadius > 1f) {
                        val tipAngle = degrees(atan2(tip.y - g.center.y, tip.x - g.center.x))
                        val glint = Brush.sweepGradient(
                            0f to Color.Transparent,
                            0.034f to Color.White.copy(alpha = 0.16f + 0.27f * seekLift),
                            0.073f to Color.Transparent,
                            1f to Color.Transparent,
                            center = g.center,
                        )
                        rotate(tipAngle - 12f, g.center) {
                            drawArc(
                                glint,
                                0f,
                                26f,
                                false,
                                g.center - Offset(activeRadius, activeRadius),
                                Size(activeRadius * 2f, activeRadius * 2f),
                                style = Stroke((1f + seekLift) * 1.dp.toPx()),
                            )
                        }
                    }
                }
                val swing = degrees(g.angle(armProgress))
                val dim = 0.28f
                val shift = u * (0.014f + 0.018f * raised)
                val passAlpha = ((dim - raised * 0.06f).coerceIn(0.10f, 0.30f)) / 3
                for (i in 0 until 3) {
                    val spread = u * i * (0.0035f + 0.002f * raised)
                    val p = g.pivot + Offset(shift + spread, shift * 1.45f + spread * 0.85f)
                    rotate(swing, p) {
                        drawArm(p, g.reach, u, Color.Black.copy(alpha = passAlpha))
                    }
                }
                rotate(swing, g.pivot) {
                    val liftScale = 1f + raised * 0.022f
                    scale(liftScale, liftScale, g.pivot) { drawArm(g.pivot, g.reach, u, null) }
                }
                if (seekLift > 0.01f) {
                    val reach = g.reach * 1.045f
                    val top = g.pivot - Offset(reach, reach)
                    val from = degrees(g.angle(0f))
                    val sweep = degrees(g.angle(1f)) - from
                    val arcSize = Size(reach * 2f, reach * 2f)
                    val ink = Color.White.copy(alpha = 0.65f * seekLift)
                    drawArc(ink.copy(alpha = 0.33f * seekLift), from, sweep, false, top, arcSize, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                    drawArc(ink, from, swing - from, false, top, arcSize, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                }
            }
        }
    }
}

private const val VINYL_SPIN_DEG_PER_SEC = 28f
private const val RECORD_WIDTH_FRACTION = 0.703f
private const val RECORD_HEIGHT_FRACTION = 0.446f
// The portrait disc is bottom-anchored: its bottom edge rests this far above the stage bottom.
private val RecordBottomInset = 8.dp
// Keep the existing arm's proportions when enlarging the wax, independent of the layout's width cap.
private const val RECORD_ARM_UNIT_FRACTION = 0.703f
// Landscape (stage wider than tall): radius = min(width * 0.62, height * 0.56), centred at 0.30w / 0.50h, so the stage
// edge clips the disc on the left, top and bottom instead of shrinking it to fit the pane.
private const val LANDSCAPE_RECORD_WIDTH_FRACTION = 0.62f
private const val LANDSCAPE_RECORD_HEIGHT_FRACTION = 0.56f
// Arm position for the rest pose: just outside the outer groove, on the same 0..1 groove span as playback.
private const val TONEARM_REST_EDGE = -0.08f

// Latest rotation phase per track, so a track that leaves composition resumes where it stopped.
private val recordPhases = object : LinkedHashMap<String, Float>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?): Boolean = size > 8
}

/**
 * Disc/arm layout for one stage size: the disc sits left, the arm pivot top-right, and [reach] is the arm length in the
 * same unit space as [unit] so the stylus [tip] lands on the groove ring for any progress between 0 and 1.
 * Portrait is an oversized left-clipped close-up; landscape is a wider disc cropped by the stage edge. Orientation comes
 * from the measured stage, so a wide short pane and a tall narrow pane both lay out correctly.
 */
internal class RecordGeometry(private val size: Size, private val bottomInset: Float) {
    val landscape = size.width > size.height
    // Portrait is bottom-anchored in the stage, so the disc uses the pane height instead of leaving a band below it.
    val radius = if (landscape) {
        minOf(size.width * LANDSCAPE_RECORD_WIDTH_FRACTION, size.height * LANDSCAPE_RECORD_HEIGHT_FRACTION)
    } else {
        // A disc taller than half the space above the inset would leave the stage top, so hold it to that half.
        minOf(
            minOf(size.width * RECORD_WIDTH_FRACTION, size.height * RECORD_HEIGHT_FRACTION),
            (size.height - bottomInset).coerceAtLeast(0f) / 2f,
        )
    }
    val unit = radius / RECORD_ARM_UNIT_FRACTION
    val reach = (radius * if (landscape) 1.24f else 1.39f).coerceAtLeast(1f)
    val outer = radius * 0.952f
    val inner = radius * 0.565f
    val center: Offset
    val pivot: Offset

    init {
        if (landscape) {
            center = Offset(size.width * 0.30f, size.height * 0.50f)
            pivot = Offset(
                (center.x + radius * 1.05f).coerceAtMost(size.width - unit * 0.09f),
                (center.y - radius * 0.60f).coerceAtLeast(unit * 0.13f),
            )
        } else {
            // Bottom-anchored: the bottom edge sits one inset above the stage bottom, and the radius clamp keeps the
            // disc's top inside the stage.
            val centerY = (size.height - bottomInset - radius).coerceAtLeast(radius)
            pivot = Offset(
                size.width * 0.895f,
                maxOf(size.width * 0.125f, unit * 0.088f).coerceAtMost(radius * 1.6f),
            )
            val vertical = centerY - pivot.y
            // On short panes move the disc just enough right for the real stylus to reach the inner groove.
            val maxDistance = (reach + inner - radius * 0.02f).coerceAtLeast(0f)
            val maxHorizontal = sqrt((maxDistance * maxDistance - vertical * vertical).coerceAtLeast(0f))
            center = Offset(maxOf(size.width * 0.163f, pivot.x - maxHorizontal), centerY)
        }
    }

    private val distance = (center - pivot).getDistance()
    private val towardCenter = atan2(center.y - pivot.y, center.x - pivot.x)

    fun angle(progress: Float): Float {
        val groove = outer + (inner - outer) * progress.coerceIn(-0.10f, 1f)
        val cosine = (reach * reach + distance * distance - groove * groove) /
            (2f * reach * distance).coerceAtLeast(1f)
        return towardCenter - acos(cosine.coerceIn(-1f, 1f))
    }

    fun tip(progress: Float): Offset = polar(pivot, reach, angle(progress))

    fun containsVisibleRecord(point: Offset): Boolean = radius > 1f &&
        point.x in 0f..size.width && point.y in 0f..size.height &&
        (point - center).getDistance() <= radius

    fun fraction(angle: Float): Float {
        val point = polar(pivot, reach, angle.coerceIn(angle(0f), angle(1f)))
        return ((outer - (point - center).getDistance()) / (outer - inner).coerceAtLeast(1f)).coerceIn(0f, 1f)
    }
}

private fun polar(center: Offset, radius: Float, radians: Float): Offset =
    center + Offset(cos(radians) * radius, sin(radians) * radius)

private fun degrees(radians: Float) = radians * (180f / PI.toFloat())

private class GrooveOverlayCache(
    val sheen: Brush,
    val bands: Brush,
    val fine: Brush,
    val rimSheen: Brush,
)

private fun buildGrooveOverlayCache(center: Offset, radius: Float, finePeriodPx: Float, bandWidthPx: Float): GrooveOverlayCache {
    val sheen = Brush.sweepGradient(
        0.00f to Color.Transparent,
        0.10f to Color.Black.copy(alpha = 0.24f),
        0.22f to Color.Transparent,
        0.34f to Color.White.copy(alpha = 0.20f),
        0.44f to Color.Transparent,
        0.64f to Color.Black.copy(alpha = 0.18f),
        0.82f to Color.White.copy(alpha = 0.16f),
        0.92f to Color.Transparent,
        1.00f to Color.Transparent,
        center = center,
    )
    val rimSheen = Brush.sweepGradient(
        0.00f to Color.White.copy(alpha = 0.04f),
        0.32f to Color.White.copy(alpha = 0.28f),
        0.50f to Color.White.copy(alpha = 0.04f),
        0.82f to Color.White.copy(alpha = 0.22f),
        1.00f to Color.White.copy(alpha = 0.04f),
        center = center,
    )
    val from = 0.56f
    val to = 0.968f
    val count = ((to - from) * radius / bandWidthPx.coerceAtLeast(1f)).toInt().coerceIn(10, 96)
    val stops = ArrayList<Pair<Float, Color>>(count + 3)
    stops += 0f to Color.Transparent
    for (i in 0..count) {
        val slow = 0.5f + 0.5f * sin(i * 0.29f + 1.5f * sin(i * 0.07f))
        val dark = (0.04f + 0.16f * slow).coerceAtMost(0.28f)
        stops += (from + (to - from) * i / count) to Color.Black.copy(alpha = dark)
    }
    stops += 1f to Color.Transparent
    val bands = Brush.radialGradient(*stops.toTypedArray(), center = center, radius = radius)
    val fine = Brush.radialGradient(
        0f to Color.Transparent,
        0.52f to Color.Black.copy(alpha = 0.16f),
        1f to Color.Transparent,
        center = center,
        radius = finePeriodPx.coerceAtLeast(1.8f),
        tileMode = TileMode.Repeated,
    )
    return GrooveOverlayCache(sheen, bands, fine, rimSheen)
}

private fun DrawScope.drawGrooveOverlay(
    c: Offset,
    r: Float,
    pictureCover: Boolean,
    cache: GrooveOverlayCache,
    gapStrokePx: Float = 1.dp.toPx(),
    sheenStrokePx: Float = 1.3.dp.toPx(),
) {
    val grooveAlpha = if (pictureCover) 0.58f else 1f
    val band = Stroke(r * 0.415f)
    drawCircle(cache.sheen, r * 0.755f, c, alpha = grooveAlpha, style = band)
    drawCircle(cache.bands, r * 0.755f, c, alpha = grooveAlpha, style = band)
    drawCircle(cache.fine, r * 0.755f, c, alpha = grooveAlpha, style = band)
    val gapStroke = Stroke(gapStrokePx)
    val sheenStroke = Stroke(sheenStrokePx)
    for (i in 0..5) {
        val gap = 0.585f + i * 0.064f
        drawCircle(Color.Black.copy(alpha = 0.30f * grooveAlpha), r * gap, c, style = gapStroke)
        drawCircle(cache.sheen, r * (gap + 0.004f), c, alpha = grooveAlpha, style = sheenStroke)
    }
    drawCircle(Color.Black.copy(alpha = 0.42f * grooveAlpha), r * 0.534f, c, style = Stroke(r * 0.042f))
    drawCircle(Color.Black.copy(alpha = 0.72f), r * 0.992f, c, style = Stroke(r * 0.015f))
    drawCircle(cache.rimSheen, r * 0.985f, c, style = Stroke(r * 0.014f))
}

/** Draws the tonearm at [pivot] pointing right; [shadow] replaces every fill with one flat ink. */
private fun DrawScope.drawArm(pivot: Offset, length: Float, unit: Float, shadow: Color?) {
    val tip = pivot + Offset(length, 0f)
    val bend = 13f
    val radians = bend * (PI / 180).toFloat()
    val headLength = unit * 0.096f
    val socket = polar(tip, -unit * 0.128f, radians)
    val tangent = polar(socket, -unit * 0.047f, radians)
    val shaftWidth = unit * 0.020f
    val shaftAt = pivot.y - unit * 0.045f

    // Rear counterweight stub.
    val stubEnd = pivot.x - unit * 0.125f
    val stubBrush = if (shadow != null) {
        Brush.linearGradient(listOf(shadow, shadow))
    } else {
        Brush.verticalGradient(
            0f to Color(0xFF9EA6B2),
            0.28f to Color(0xFFF2F6FA),
            0.55f to Color(0xFFC2CAD4),
            1f to Color(0xFF6B737E),
            startY = shaftAt - shaftWidth * 0.45f,
            endY = shaftAt + shaftWidth * 0.45f,
        )
    }
    drawLine(stubBrush, Offset(stubEnd, shaftAt), Offset(pivot.x, shaftAt), shaftWidth * 0.85f, StrokeCap.Round)

    // Counterweight.
    val cwWidth = unit * 0.068f
    val cwHeight = unit * 0.052f
    val cwPos = Offset(pivot.x - unit * 0.118f, shaftAt - cwHeight * 0.5f)
    val cwCorner = CornerRadius(unit * 0.012f)
    drawRoundRect(
        shadow?.let { Brush.linearGradient(listOf(it, it)) } ?: Brush.verticalGradient(
            0f to Color(0xFFB8C0CA),
            0.22f to Color(0xFFF3F6FA),
            0.52f to Color(0xFFB4BCC7),
            0.84f to Color(0xFF6E7682),
            1f to Color(0xFF8C94A0),
            startY = cwPos.y,
            endY = cwPos.y + cwHeight,
        ),
        cwPos,
        Size(cwWidth, cwHeight),
        cwCorner,
    )
    if (shadow == null) {
        val dialX = cwPos.x + cwWidth * 0.72f
        drawRect(
            Brush.verticalGradient(
                listOf(Color(0xFF2D3139), Color(0xFF14171D), Color(0xFF22262E)),
                startY = cwPos.y,
                endY = cwPos.y + cwHeight,
            ),
            Offset(dialX, cwPos.y + cwHeight * 0.02f),
            Size(cwWidth * 0.18f, cwHeight * 0.96f),
        )
        drawLine(
            Color.White.copy(alpha = 0.72f),
            Offset(dialX + cwWidth * 0.09f, cwPos.y + cwHeight * 0.24f),
            Offset(dialX + cwWidth * 0.09f, cwPos.y + cwHeight * 0.46f),
            unit * 0.0020f,
            StrokeCap.Round,
        )
    }

    // Arm tube.
    val tube = Path().apply {
        moveTo(pivot.x, shaftAt)
        lineTo(tangent.x - unit * 0.02f, shaftAt)
        quadraticTo(tangent.x, shaftAt, socket.x, socket.y)
    }
    val tubeStroke = Stroke(shaftWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    if (shadow != null) {
        drawPath(tube, shadow, style = tubeStroke)
    } else {
        val tubeTop = minOf(shaftAt, socket.y) - shaftWidth * 0.55f
        val tubeBottom = maxOf(shaftAt, socket.y) + shaftWidth * 0.55f
        val silverTubeBrush = Brush.verticalGradient(
            0f to Color(0xFF9AA2AE),
            0.26f to Color(0xFFF6F9FC),
            0.52f to Color(0xFFC9D1DC),
            0.84f to Color(0xFF7B8390),
            1f to Color(0xFF9AA2AE),
            startY = shaftAt - shaftWidth * 0.5f,
            endY = shaftAt + shaftWidth * 0.5f,
            tileMode = TileMode.Clamp,
        )
        drawPath(tube, silverTubeBrush, style = tubeStroke)
        if (tubeBottom > tubeTop) {
            drawPath(
                tube,
                Color.White.copy(alpha = 0.34f),
                style = Stroke(shaftWidth * 0.22f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }

    // Gimbal yoke and pivot screw.
    val bearing = Size(unit * 0.104f, unit * 0.084f)
    val bearingAt = pivot - Offset(bearing.width * 0.5f, bearing.height * 0.64f)
    drawRoundRect(
        shadow?.let { Brush.linearGradient(listOf(it, it)) } ?: Brush.verticalGradient(
            0f to Color(0xFFCCD4DE),
            0.26f to Color(0xFFF0F4F9),
            0.60f to Color(0xFFA2AAB6),
            1f to Color(0xFF636B77),
            startY = bearingAt.y,
            endY = bearingAt.y + bearing.height,
        ),
        bearingAt,
        bearing,
        CornerRadius(unit * 0.020f),
    )
    if (shadow == null) {
        drawCircle(Color(0xFF565E6A), unit * 0.012f, pivot - Offset(unit * 0.017f, unit * 0.009f))
        drawCircle(Color(0xFF1F232B), unit * 0.0065f, pivot - Offset(unit * 0.017f, unit * 0.009f))
        drawCircle(Color(0xFF6E7682), unit * 0.0085f, pivot + Offset(unit * 0.022f, -unit * 0.009f))
        drawCircle(Color(0xFFE4EBF3), unit * 0.0038f, pivot + Offset(unit * 0.021f, -unit * 0.010f))
    }

    rotate(bend, tip) {
        // Locking collar.
        val collarAt = tip - Offset(unit * 0.138f, unit * 0.015f)
        val collarSize = Size(unit * 0.040f, unit * 0.030f)
        drawRoundRect(
            shadow?.let { Brush.linearGradient(listOf(it, it)) } ?: Brush.verticalGradient(
                0f to Color(0xFFAEB6C2),
                0.28f to Color(0xFFF0F4F9),
                0.62f to Color(0xFF9EA6B2),
                1f to Color(0xFF666E7A),
                startY = collarAt.y,
                endY = collarAt.y + collarSize.height,
            ),
            collarAt, collarSize, CornerRadius(unit * 0.005f),
        )
        if (shadow == null) {
            for (k in 0..2) {
                val rx = collarAt.x + unit * (0.009f + k * 0.009f)
                drawRect(
                    Color.Black.copy(alpha = 0.14f),
                    Offset(rx, collarAt.y + unit * 0.002f),
                    Size(unit * 0.0025f, collarSize.height - unit * 0.004f),
                )
            }
        }

        val left = tip - Offset(unit * 0.109f, unit * 0.024f)
        val height = unit * 0.048f
        val nose = left + Offset(headLength, height * 0.14f)

        // Finger lift.
        val liftPath = Path().apply {
            moveTo(left.x + headLength * 0.56f, left.y + height * 0.85f)
            quadraticTo(
                left.x + headLength * 0.78f,
                left.y + height * 1.48f,
                left.x + headLength * 1.12f,
                left.y + height * 1.38f,
            )
        }
        val liftStroke = Stroke(unit * 0.0068f, cap = StrokeCap.Round)
        if (shadow != null) {
            drawPath(liftPath, shadow, style = liftStroke)
        } else {
            drawPath(
                liftPath,
                Brush.linearGradient(
                    listOf(Color(0xFF9EA6B2), Color(0xFFECF1F7), Color(0xFFB5BDC8)),
                    start = Offset(left.x + headLength * 0.56f, left.y + height * 0.85f),
                    end = Offset(left.x + headLength * 1.12f, left.y + height * 1.38f),
                ),
                style = liftStroke,
            )
        }

        val shell = Path().apply {
            moveTo(left.x + unit * 0.01f, left.y)
            lineTo(nose.x - unit * 0.012f, left.y)
            quadraticTo(nose.x, left.y, nose.x, nose.y)
            lineTo(nose.x, left.y + height * 0.78f)
            quadraticTo(nose.x, left.y + height, nose.x - unit * 0.014f, left.y + height)
            lineTo(left.x + unit * 0.01f, left.y + height * 0.83f)
            quadraticTo(left.x, left.y + height * 0.8f, left.x, left.y + height * 0.65f)
            lineTo(left.x, left.y + height * 0.24f)
            quadraticTo(left.x, left.y, left.x + unit * 0.01f, left.y)
            close()
        }
        // Cantilever and stylus glint.
        drawLine(
            shadow ?: Color(0xFFD5DCE5), tip - Offset(unit * 0.024f, -unit * 0.005f), tip,
            unit * 0.0046f, StrokeCap.Round,
        )
        if (shadow == null) {
            drawCircle(Color(0xFFF8FAFC), unit * 0.0036f, tip)
        }
        // Cartridge body.
        drawRoundRect(
            shadow ?: Color(0xFF0E1014), tip - Offset(unit * 0.075f, unit * 0.014f),
            Size(unit * 0.064f, unit * 0.033f), CornerRadius(unit * 0.005f),
        )
        // Headshell.
        if (shadow != null) {
            drawPath(shell, shadow)
        } else {
            drawPath(
                shell,
                Brush.verticalGradient(
                    0f to Color(0xFF2D3139),
                    0.26f to Color(0xFF1C1F25),
                    0.72f to Color(0xFF111317),
                    1f to Color(0xFF0A0B0E),
                    startY = left.y,
                    endY = left.y + height,
                ),
            )
            for (row in listOf(0.32f, 0.64f)) {
                val fastener = left + Offset(headLength * 0.44f, height * row)
                drawCircle(Color(0xFF9EA6B2), unit * 0.0038f, fastener)
                drawCircle(Color(0xFF23272F), unit * 0.0018f, fastener)
            }
        }
    }
}
