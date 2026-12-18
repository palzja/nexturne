package com.nocturne.music.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nocturne.music.ui.theme.Au

/**
 * The poster Now Playing stage (portrait only).
 *
 * The artwork fills a silhouette whose bottom edge is a rim curving up into the footer, and dragging along
 * that rim seeks: the fraction is projected onto the curve and committed through [onSeek] on release.
 *
 * Ported from nextnocturne's `PosterArtwork` (AlternateNowPlaying.kt). Deliberately dropped: the sideways
 * layout, the rim visualizer, per-track expand peek identities, haptics and platform hooks.
 * Ponytail: the time labels sit in the footer instead of riding the arc ends; add arc-end labels when the
 * stage has a text measurer budget for it.
 */
@Composable
fun PosterStage(
    item: MediaItem?,
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    lyrics: (@Composable () -> Unit)? = null,
) {
    val colors = Au.colors
    val type = Au.type
    val context = LocalContext.current
    val footerPx = with(LocalDensity.current) { PosterFooter.toPx() }
    val uri = item?.mediaMetadata?.artworkUri
    val request = remember(uri, context) { ImageRequest.Builder(context).data(uri).build() }

    var scrub by remember { mutableStateOf<Float?>(null) }
    val canSeek = durationMs > 0L
    val shown = scrub ?: if (canSeek) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val active by animateFloatAsState(if (playing) 1f else 0.55f, label = "posterActive")
    val expanded by animateFloatAsState(
        targetValue = if (scrub != null) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 380f),
        label = "posterRimExpand",
    )
    val mask = remember(footerPx) {
        GenericShape { bounds, _ -> addPosterMask(bounds, footerPx) }
    }

    // The gesture node is keyed on Unit, so its callbacks must read the latest seek/duration through state.
    val seekNow by rememberUpdatedState(onSeek)
    val lengthNow by rememberUpdatedState(durationMs)
    // The draw cache is size-keyed; read the animating values through state so a cached draw never goes stale.
    val progressNow = rememberUpdatedState(shown)
    val expandedNow = rememberUpdatedState(expanded)
    val activeNow = rememberUpdatedState(active)
    val colorsNow = rememberUpdatedState(colors)

    Box(modifier) {
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Box(Modifier.fillMaxSize().clip(mask)) {
                Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(colors.surfaceHigh, colors.surface)))) {
                    if (uri != null) {
                        AsyncImage(
                            model = request,
                            contentDescription = item?.mediaMetadata?.title?.toString(),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            if (lyrics != null) {
                Box(
                    Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(bottom = PosterFooter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, colors.background.copy(alpha = 0.78f))))
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                ) { lyrics() }
            }

            Box(
                Modifier.fillMaxSize()
                    .then(
                        if (canSeek) {
                            Modifier.posterSeekGesture(
                                onScrub = { scrub = it },
                                onFinish = {
                                    scrub?.let { seekNow((it * lengthNow).toLong()) }
                                    scrub = null
                                },
                                onCancel = { scrub = null },
                            )
                        } else {
                            Modifier
                        },
                    )
                    .then(
                        if (canSeek) {
                             Modifier.semantics {
                                 contentDescription = "Poster playback position"
                                 role = Role.ProgressBar
                                 progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                                setProgress { value ->
                                    seekNow((value.coerceIn(0f, 1f) * durationMs).toLong())
                                    true
                                }
                            }
                        } else {
                            Modifier
                        },
                    )
                    .drawWithCache {
                        val arc = posterArc(size, PosterFooter.toPx(), PosterRimGap.toPx())
                        val measure = PathMeasure().apply { setPath(arc.path, false) }
                        val played = Path()
                        onDrawBehind {
                            val progress = progressNow.value.coerceIn(0f, 1f)
                            val expand = expandedNow.value
                            val accent = activeNow.value
                            val ink = colorsNow.value.text
                            val stroke = (2.1f + 2.6f * expand).dp.toPx()
                            drawPath(
                                path = arc.path,
                                color = ink.copy(alpha = 0.30f + 0.15f * accent),
                                style = Stroke(stroke, cap = StrokeCap.Round),
                            )
                            if (measure.length > 0f) {
                                played.reset()
                                if (measure.getSegment(0f, measure.length * progress, played, true)) {
                                    drawPath(
                                        path = played,
                                        color = ink.copy(alpha = 0.60f + 0.40f * accent),
                                        style = Stroke(stroke, cap = StrokeCap.Round),
                                    )
                                }
                                drawCircle(
                                    color = ink.copy(alpha = 0.50f + 0.50f * accent),
                                    radius = (2.5f + 1.5f * expand).dp.toPx(),
                                    center = measure.getPosition(measure.length * progress),
                                )
                            }
                        }
                    },
            )
        }

        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(PosterFooter).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(formatTime((shown * durationMs).toLong()), style = type.caption, color = colors.muted)
            Text(formatTime(durationMs), style = type.caption, color = colors.faint)
        }
    }
}

private val PosterFooter = 38.dp
private val PosterRimGap = 9.dp
private val PosterRimTouch = 26.dp

private fun posterRimPoint(size: Size, fraction: Float, curveHeight: Float) =
    Offset(size.width * fraction, size.height * 0.95f - curveHeight * 0.33f * fraction * fraction)

/**
 * The poster silhouette: everything above the rim. The rim is lowest at the left and curves up towards
 * the right, leaving the footer strip free for the seek labels.
 */
private fun Path.addPosterMask(bounds: Size, footer: Float) {
    val size = Size(bounds.width, (bounds.height - footer).coerceAtLeast(1f))
    val curveHeight = size.height
    val left = posterRimPoint(size, 0f, curveHeight).y
    moveTo(0f, left)
    cubicTo(
        size.width / 3f,
        left,
        size.width * 2f / 3f,
        size.height * 0.95f - curveHeight * 0.11f,
        size.width,
        posterRimPoint(size, 1f, curveHeight).y,
    )
    lineTo(size.width, 0f)
    lineTo(0f, 0f)
    close()
}

/** The rim as a polyline with cumulative lengths, so a pointer can be projected onto it. */
private class PosterArc(size: Size, inward: Float, horizontalInset: Float, curveHeight: Float) {
    private val points = Array(49) { index ->
        val x = horizontalInset + (size.width - horizontalInset * 2f) * index / 48f
        posterRimPoint(size, x / size.width.coerceAtLeast(1f), curveHeight) - Offset(0f, inward)
    }
    private val distance = FloatArray(points.size).apply {
        for (i in 1 until this.size) this[i] = this[i - 1] + (points[i] - points[i - 1]).getDistance()
    }
    val length get() = distance.last()
    val path = Path().apply {
        moveTo(points.first().x, points.first().y)
        for (point in points.drop(1)) lineTo(point.x, point.y)
    }

    /** Fraction along the arc and squared distance to it. */
    fun project(position: Offset): Pair<Float, Float> {
        var best = Float.POSITIVE_INFINITY
        var at = 0f
        for (i in 1 until points.size) {
            val delta = position - points[i - 1]
            val edge = points[i] - points[i - 1]
            val t = ((delta.x * edge.x + delta.y * edge.y) /
                (edge.x * edge.x + edge.y * edge.y).coerceAtLeast(1f)).coerceIn(0f, 1f)
            val miss = (delta - edge * t).getDistanceSquared()
            if (miss < best) {
                best = miss
                at = distance[i - 1] + (distance[i] - distance[i - 1]) * t
            }
        }
        return at / length.coerceAtLeast(1f) to best
    }
}

private fun posterArc(size: Size, footer: Float, gap: Float): PosterArc {
    val cover = Size(size.width, (size.height - footer).coerceAtLeast(1f))
    return PosterArc(cover, -gap, size.width * 0.047f, cover.height)
}

/**
 * Drag along the rim: a down within [PosterRimTouch] of the curve starts a scrub, each move projects onto
 * the arc, and release commits through the caller's finish callback. Touches elsewhere pass through.
 */
private fun Modifier.posterSeekGesture(
    onScrub: (Float) -> Unit,
    onFinish: () -> Unit,
    onCancel: () -> Unit,
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val bounds = Size(size.width.toFloat(), size.height.toFloat())
        if (bounds.isEmpty()) return@awaitEachGesture
        val rim = posterArc(bounds, PosterFooter.toPx(), PosterRimGap.toPx())
        val tolerance = PosterRimTouch.toPx()
        if (rim.project(down.position).second > tolerance * tolerance) return@awaitEachGesture

        var dragging = false
        var committed = false
        try {
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                if (!change.pressed) {
                    if (dragging) {
                        onFinish()
                        committed = true
                    }
                    break
                }
                if (!dragging) {
                    if ((change.position - down.position).getDistance() < viewConfiguration.touchSlop) continue
                    dragging = true
                }
                change.consume()
                onScrub(rim.project(change.position).first.coerceIn(0f, 1f))
            }
        } finally {
            if (dragging && !committed) onCancel()
        }
    }
}
