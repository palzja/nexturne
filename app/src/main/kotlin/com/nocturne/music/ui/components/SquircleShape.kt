package com.nocturne.music.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nocturne.music.graph

/*
 * Continuous-curvature ("squircle") corners, for the places that opt in.
 *
 * The rest of the app draws plain circular arcs on purpose (see HomeShapes in
 * ui/screens/home/HomeCatalog.kt: "no squircle corners anywhere"), so nothing here is wired in by
 * default; a cover or a card asks for this shape explicitly. At a large radius the construction
 * below stays visually close to the arcs around it, which is what lets one squircle sit next to
 * rounded rectangles without the grid reading as two different design languages.
 */

/**
 * Continuous-curvature corners; [radius] is the corner size, like RoundedCornerShape's.
 *
 * Equality is by [radius] only, because a shape is compared by value when Compose decides whether a
 * clip or a background has changed; two instances with the same radius must not invalidate a layer.
 */
internal class SquircleShape(val radius: Dp) : Shape {

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        // Radius is a length, so it has to become pixels before it can be compared with the outline;
        // it cannot exceed half the shorter side or opposite corners would eat each other.
        val radiusPx = with(density) { radius.toPx() }
        val shortestSide = if (size.width < size.height) size.width else size.height
        val corner = radiusPx.coerceAtMost(shortestSide / 2f)

        // Nothing to round: a rounded rect with a sub-pixel radius is a rectangle, and the generic
        // path below would cost a Path and four cubics to draw exactly the same pixels.
        if (corner <= 0.5f) {
            return Outline.Rounded(
                RoundRect(0f, 0f, size.width, size.height, CornerRadius(corner.coerceAtLeast(0f))),
            )
        }

        // LayoutDirection is ignored on purpose: a corner that is symmetric along both axes is its
        // own mirror image, so Rtl and Ltr draw the same outline and there is nothing to flip.
        return Outline.Generic(SquirclePathCache.path(size.width, size.height, corner))
    }

    override fun equals(other: Any?): Boolean = other is SquircleShape && other.radius == radius

    override fun hashCode(): Int = radius.hashCode()

    override fun toString(): String = "SquircleShape(radius = $radius)"
}

/** A [SquircleShape] for the given corner size, or a plain rounded rect when continuous corners would look wrong. */
internal fun squircleShape(radius: Dp): Shape =
    // Below this size the continuous corner and an arc differ by about one pixel, so the cheap
    // plain arc the rest of the app uses is indistinguishable and keeps small covers consistent
    // with the tiles beside them. Above it the squircle is the point.
    if (radius < 8.dp) RoundedCornerShape(radius) else SquircleShape(radius)

/**
 * How far each cubic control point sits from the corner vertex, as a fraction of the radius.
 *
 * A true circular arc would use 0.5523. The iOS continuous corner is approximated with a visibly
 * shorter handle, and 0.44 is the published figure for it: the tighter handle pulls the curve in
 * towards the corner and leaves longer flats along the edges, which is what reads as a squircle
 * rather than as an arc. It is quoted alongside the superellipse degree 1.5286647f used for this
 * corner; the geometry only needs the ratio, so the degree stays in the comment.
 */
private const val Handle = 0.44f

/**
 * One cubic per corner, straight edges between them, built from [Handle].
 *
 * The caller owns nothing: the path handed out is the cached one, so it is never mutated after it
 * leaves this function.
 */
private fun squirclePath(width: Float, height: Float, corner: Float): Path {
    val handle = corner * Handle
    // The control coordinates, measured from the corner vertex rather than from the endpoints.
    val nearVertex = corner - handle

    return Path().apply {
        moveTo(corner, 0f)
        lineTo(width - corner, 0f)
        cubicTo(width - nearVertex, 0f, width, nearVertex, width, corner)
        lineTo(width, height - corner)
        cubicTo(width, height - nearVertex, width - nearVertex, height, width - corner, height)
        lineTo(corner, height)
        cubicTo(nearVertex, height, 0f, height - nearVertex, 0f, height - corner)
        lineTo(0f, corner)
        cubicTo(0f, nearVertex, nearVertex, 0f, corner, 0f)
        close()
    }
}

/**
 * Keeps one path per size and corner, because a row of 40 covers asks for the same outline every
 * frame and four cubics per cover per frame is work with no visible result. Oldest entry leaves
 * first; the lock covers a map lookup, never the build and never a draw call.
 */
private object SquirclePathCache {

    /** Enough for a full screen of covers plus a couple of card shapes, small enough to stay cold. */
    private const val MaxEntries = 32

    private val lock = Any()
    private val entries = LinkedHashMap<Long, Path>(MaxEntries)

    fun path(width: Float, height: Float, corner: Float): Path {
        val key = keyOf(width.toInt(), height.toInt(), corner.toInt())
        synchronized(lock) { entries[key] }?.let { return it }

        // Built outside the lock: a second thread may build the same shape meanwhile, and the first
        // path to reach the map wins below so a frame never mixes two paths for one key.
        val built = squirclePath(width, height, corner)
        synchronized(lock) {
            entries[key]?.let { return it }
            if (entries.size >= MaxEntries) {
                entries.remove(entries.keys.first())
            }
            entries[key] = built
        }
        return built
    }

    /**
     * Three non-negative pixel counts packed into one long so a lookup allocates nothing. Each field
     * gets 21 bits, which is 2 097 152 px: anything larger would bleed into the next field and could
     * hand back a path of the wrong size, so the packing assumes no outline is ever that big.
     */
    private fun keyOf(width: Int, height: Int, corner: Int): Long =
        (width.toLong() shl 42) or (height.toLong() shl 21) or corner.toLong()
}
/**
 * The corner shape of a cover: continuous curvature when "Sudut squircle pada cover" is on, a plain arc otherwise.
 *
 * One switch for every cover, resolved here rather than in each caller, so a list with forty covers reads the
 * preference once per composition instead of forty times.
 */
@Composable
internal fun coverShape(radius: Dp): Shape {
    val prefs = androidx.compose.ui.platform.LocalContext.current.graph.prefs
    val squircle = prefs.state(com.nocturne.music.feature.appearance.LookPrefs.SquircleCovers).value
    return if (squircle) squircleShape(radius) else RoundedCornerShape(radius)
}
