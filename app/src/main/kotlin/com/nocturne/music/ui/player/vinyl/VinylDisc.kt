/*
 * The vinyl disc, ported from ReChord's VinylRecord.kt (GPL-3.0, see licenses/components.json).
 * The vinyl concept is by Mochy Music by @realidkroo (https://github.com/realidkroo/Mochy-Music, GPL-3.0).
 *
 * The wax finishes, the groove stack and the 640 px pre-baked texture are the reference's own code: a fraction changed
 * here no longer matches the disc the tonearm was drawn for.
 */
package com.nocturne.music.ui.player.vinyl

import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.LinkedHashMap
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** How the wax is coloured. [BLACK] is the reference's default; the other two need the appearance editor, not ported. */
internal enum class VinylColorMode { BLACK, ALBUM, CUSTOM }

internal enum class VinylFinish {
    PLAIN, TRANSLUCENT, SMOKED, MARBLED, SWIRL, GALAXY, SPLATTER, SPLIT, COLOR_IN_COLOR,
    SHIMMER, METALLIC, GLITTER, PICTURE_DISC, PINWHEEL, TRI_COLOR, GOLD_RECORD,
}

internal data class VinylAppearance(
    val colorMode: VinylColorMode = VinylColorMode.BLACK,
    val finish: VinylFinish = VinylFinish.PLAIN,
    val customColor: Int = 0xFF275C79.toInt(),
    val secondaryColor: Int? = null,
)

/** Keeps the latest phases so a player that leaves composition for a settings page resumes at the same angle. */
private val lastRecordPhases = object : LinkedHashMap<String, Float>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?): Boolean = size > 8
}

private const val VINYL_SPIN_DEG_PER_SEC = 28f
private const val WAX_BITMAP_SIZE = 640

private data class WaxBitmapKey(
    val finish: VinylFinish,
    val albumKey: String,
    val baseValue: ULong,
    val tintValue: ULong,
    val darkTintValue: ULong,
    val accentValue: ULong,
    val hasArtwork: Boolean,
)

private val waxBitmapCache = object : LinkedHashMap<WaxBitmapKey, ImageBitmap>(10, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WaxBitmapKey, ImageBitmap>?): Boolean = size > 10
}

private fun getCachedWaxBitmap(key: WaxBitmapKey): ImageBitmap? = synchronized(waxBitmapCache) {
    waxBitmapCache[key]
}

private fun bakeVinylWaxBitmap(
    key: WaxBitmapKey,
    base: Color,
    tint: Color,
    darkTint: Color,
    accent: Color,
): ImageBitmap {
    getCachedWaxBitmap(key)?.let { return it }
    val size = WAX_BITMAP_SIZE
    val bitmap = ImageBitmap(size, size)
    val canvas = ComposeCanvas(bitmap)
    val r = size / 2f
    val center = Offset(r, r)
    val cache = buildVinylWaxCache(key.finish, key.albumKey, r, center, base, tint, darkTint, accent)
    val discClip = Path().apply { addOval(Rect(Offset.Zero, Size(size.toFloat(), size.toFloat()))) }
    CanvasDrawScope().draw(
        density = Density(1f),
        layoutDirection = LayoutDirection.Ltr,
        canvas = canvas,
        size = Size(size.toFloat(), size.toFloat()),
    ) {
        clipPath(discClip) {
            drawVinylWax(key.finish, r, center, base, tint, darkTint, accent, key.hasArtwork, cache)
        }
    }
    synchronized(waxBitmapCache) {
        waxBitmapCache[key] = bitmap
    }
    return bitmap
}

private fun VinylFinish.isRadiallySymmetric(): Boolean = when (this) {
    VinylFinish.PLAIN,
    VinylFinish.TRANSLUCENT,
    VinylFinish.COLOR_IN_COLOR,
    VinylFinish.METALLIC,
    VinylFinish.GOLD_RECORD -> true
    else -> false
}

/**
 * The disc: wax, grooves and the artwork in the label, spinning at the reference's 28 deg/s. [wholeDisc] keeps the
 * whole platter in view; otherwise the top edge crops it, which is what the phone skin does on purpose.
 */
@Composable
internal fun VinylDisc(
    artwork: String?,
    trackKey: String,
    style: VinylAppearance,
    palette: Color,
    spin: Boolean,
    shown: () -> Float,
    seeking: () -> Boolean,
    modifier: Modifier,
    albumKey: String = trackKey,
    labelPlacement: ((LayoutCoordinates, () -> Float) -> Unit)? = null,
    coastOnPause: Boolean = false,
    coverAlpha: () -> Float = { 1f },
    mountTopInset: Int = 0,
    maxDiscBottom: Float? = null,
    landscape: Boolean = false,
    dropElevation: () -> Float = { 0f },
    wholeDisc: Boolean = false,
    reduced: Boolean = false,
) {
    var rotation by remember(trackKey) { mutableFloatStateOf(lastRecordPhases[trackKey] ?: 0f) }
    val coverAngle: () -> Float = remember(trackKey) { { rotation } }
    val spinRate = remember(trackKey) { Animatable(if (spin) VINYL_SPIN_DEG_PER_SEC else 0f) }
    DisposableEffect(trackKey) {
        onDispose { lastRecordPhases[trackKey] = rotation }
    }
    LaunchedEffect(spin, coastOnPause, trackKey, reduced) {
        when {
            spin && !reduced -> spinRate.animateTo(VINYL_SPIN_DEG_PER_SEC, tween(260, easing = FastOutSlowInEasing))
            spin -> spinRate.snapTo(VINYL_SPIN_DEG_PER_SEC)
            coastOnPause && !reduced -> spinRate.animateTo(0f, tween(230))
            else -> spinRate.snapTo(0f)
        }
    }
    LaunchedEffect(spin, coastOnPause, trackKey, reduced) {
        if (reduced || (!spin && !coastOnPause)) return@LaunchedEffect
        var previousFrame = withInfiniteAnimationFrameNanos { it }
        while (spin || spinRate.value > 0f) {
            val frame = withInfiniteAnimationFrameNanos { it }
            val seconds = ((frame - previousFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
            previousFrame = frame
            rotation = (rotation + spinRate.value * seconds) % 360f
        }
    }
    val picture = style.finish == VinylFinish.PICTURE_DISC
    val staticPlatter = style.finish.isRadiallySymmetric()
    val colors = resolveVinylColors(style, palette)
    val base = colors.base
    val tint = colors.tint
    val darkTint = colors.darkTint
    val accentColor = colors.accent
    val density = LocalDensity.current
    // Lock the pattern seed per track so async metadata backfills never regenerate the wax pattern.
    val stableSeed = remember(trackKey) { albumKey }

    // Flatten textured/patterned wax into a single 640x640 ImageBitmap off the UI thread so
    // rotating a textured vinyl draws 1 single GPU quad (zero vector DisplayList replay!).
    val waxKey = remember(style.finish, stableSeed, base, tint, darkTint, accentColor, picture && artwork != null) {
        if (staticPlatter || (picture && artwork != null)) null else WaxBitmapKey(
            finish = style.finish,
            albumKey = stableSeed,
            baseValue = base.value,
            tintValue = tint.value,
            darkTintValue = darkTint.value,
            accentValue = accentColor.value,
            hasArtwork = picture && artwork != null,
        )
    }
    val cachedNow = waxKey?.let { getCachedWaxBitmap(it) }
    var bakedWax by remember(trackKey) { mutableStateOf(cachedNow) }
    if (cachedNow != null && bakedWax !== cachedNow) {
        bakedWax = cachedNow
    }
    LaunchedEffect(waxKey) {
        val key = waxKey ?: return@LaunchedEffect
        val existing = getCachedWaxBitmap(key)
        if (existing != null) {
            bakedWax = existing
            return@LaunchedEffect
        }
        // baking a 640 px texture is cheap but it must not happen on a frame: it runs off the UI thread
        bakedWax = withContext(Dispatchers.Default) {
            bakeVinylWaxBitmap(key, base, tint, darkTint, accentColor)
        }
    }

    BoxWithConstraints(modifier) {
        val geometry = with(density) {
            RecordGeometry(Size(maxWidth.toPx(), maxHeight.toPx()), mountTopInset, maxDiscBottom, landscape, wholeDisc)
        }
        val radius = with(density) { geometry.radius.toDp() }
        val left = with(density) { (geometry.center.x - geometry.radius).toDp() }
        val top = with(density) { (geometry.center.y - geometry.radius).toDp() }
        val at = Modifier.offset(x = left, y = top)
            .wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(radius * 2)
        val label = radius * 0.516f
        // Soft drop shadow behind the disc: dynamically softens, widens, and offsets while the
        // vinyl is dropping down onto the platter, then tightens right underneath as it lands.
        Box(Modifier.fillMaxSize().drawWithCache {
            val g = RecordGeometry(size, mountTopInset, maxDiscBottom, landscape, wholeDisc)
            val baseShadowAt = g.center + Offset(g.radius * 0.024f, g.radius * 0.057f)
            val baseOuter = (g.radius * 1.16f).coerceAtLeast(1f)
            val restShadow = Brush.radialGradient(
                0.84f to Color.Black.copy(alpha = 0.70f),
                0.93f to Color.Black.copy(alpha = 0.19f), 1f to Color.Transparent,
                center = baseShadowAt, radius = baseOuter,
            )
            onDrawBehind {
                if (g.radius <= 0f) return@onDrawBehind
                val elev = dropElevation().coerceIn(0f, 1f)
                if (elev <= 0.001f) {
                    drawCircle(restShadow, baseOuter, baseShadowAt)
                } else {
                    val shiftX = g.radius * 0.042f * elev
                    val shiftY = g.radius * 0.075f * elev
                    val scaleFactor = 1f + 0.09f * elev
                    val shadowAlpha = (1f - 0.32f * elev).coerceIn(0.45f, 1f)
                    translate(shiftX, shiftY) {
                        scale(scaleFactor, scaleFactor, pivot = baseShadowAt) {
                            drawCircle(restShadow, baseOuter, baseShadowAt, alpha = shadowAlpha)
                        }
                    }
                }
            }
        })
        // Single unbounded disc-sized container (2*radius x 2*radius) holds the drop-in transform
        // directly (always 100% solid alpha so the drop shadow behind it never bleeds through).
        Box(
            at.graphicsLayer {
                val elev = dropElevation().coerceIn(0f, 1f)
                if (elev > 0.0005f) {
                    translationY = -elev * 36.dp.toPx()
                    val s = 1f + elev * 0.05f
                    scaleX = s
                    scaleY = s
                }
            },
        ) {
            val pictureCover = picture && artwork != null
            if (pictureCover) {
                Box(
                    Modifier.fillMaxSize().then(
                        if (labelPlacement == null) Modifier else Modifier.onGloballyPositioned {
                            labelPlacement(it, coverAngle)
                        },
                    ),
                ) {
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        rotationZ = rotation
                        alpha = coverAlpha()
                    }) {
                        ArtworkCircle(artwork, Modifier.fillMaxSize())
                    }
                }
            }
            if (staticPlatter) {
                // Radially symmetric finishes: wax + grooves flattened into ONE static Offscreen layer.
                Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
                    Box(Modifier.fillMaxSize().drawWithCache {
                        val r = size.minDimension / 2f
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val cache = buildVinylWaxCache(style.finish, stableSeed, r, center, base, tint, darkTint, accentColor)
                        val grooveCache = buildGrooveOverlayCache(center, r.coerceAtLeast(1f), 1.2.dp.toPx(), 2.2.dp.toPx())
                        val gapStrokePx = 1.dp.toPx()
                        val sheenStrokePx = 1.3.dp.toPx()
                        val finish = style.finish
                        val hasArt = artwork != null
                        val discClip = Path().apply {
                            if (r > 0f) addOval(Rect(center - Offset(r, r), Size(r * 2f, r * 2f)))
                        }
                        onDrawBehind {
                            if (r <= 0f) return@onDrawBehind
                            clipPath(discClip) {
                                drawVinylWax(finish, r, center, base, tint, darkTint, accentColor, hasArt, cache)
                            }
                            drawGrooveOverlay(center, r, false, grooveCache, gapStrokePx, sheenStrokePx)
                        }
                    })
                }
            } else {
                // Patterned/textured finishes: rotate ONE flat 640x640 ImageBitmap quad!
                if (!pictureCover) {
                    Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = rotation }) {
                        Canvas(Modifier.fillMaxSize()) {
                            val bmp = bakedWax
                            if (bmp != null) {
                                drawImage(
                                    image = bmp,
                                    dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)),
                                )
                            } else {
                                val r = size.minDimension / 2f
                                if (r > 0f) drawCircle(base, r, Offset(size.width / 2f, size.height / 2f))
                            }
                        }
                    }
                }
                // Static grooves in ONE disc-sized Offscreen layer above the rotating flat wax image.
                Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
                    Box(Modifier.fillMaxSize().drawWithCache {
                        val r = size.minDimension / 2f
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val grooveCache = buildGrooveOverlayCache(center, r.coerceAtLeast(1f), 1.2.dp.toPx(), 2.2.dp.toPx())
                        val gapStrokePx = 1.dp.toPx()
                        val sheenStrokePx = 1.3.dp.toPx()
                        val isPicture = pictureCover
                        onDrawBehind {
                            if (r <= 0f) return@onDrawBehind
                            drawGrooveOverlay(center, r, isPicture, grooveCache, gapStrokePx, sheenStrokePx)
                        }
                    })
                }
            }
            if (!pictureCover) {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(label * 2)
                        .then(
                            if (labelPlacement == null) Modifier else Modifier.onGloballyPositioned {
                                labelPlacement(it, coverAngle)
                            },
                        ),
                ) {
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        rotationZ = rotation
                        alpha = coverAlpha()
                    }) {
                        ArtworkCircle(artwork, Modifier.fillMaxSize())
                    }
                    Canvas(Modifier.fillMaxSize()) {
                        val lr = size.minDimension / 2f
                        val lc = Offset(size.width / 2f, size.height / 2f)
                        drawCircle(Color.Black.copy(alpha = 0.28f), lr - 0.8f, lc, style = Stroke(1.6f))
                        drawCircle(Color.White.copy(alpha = 0.14f), lr * 0.94f, lc, style = Stroke(1f))
                    }
                }
            }
        }
        // Lightweight dynamic needle-tip highlight arc (decoupled from the static groove layer so
        // 500ms progress ticks never invalidate or redraw the vinyl grooves).
        Box(Modifier.fillMaxSize().drawWithCache {
            val g = RecordGeometry(size, mountTopInset, maxDiscBottom, landscape, wholeDisc)
            val c = g.center
            val idleLight = Brush.sweepGradient(
                0f to Color.Transparent, 0.034f to Color.White.copy(alpha = 0.16f),
                0.073f to Color.Transparent, 1f to Color.Transparent, center = c,
            )
            val seekingLight = Brush.sweepGradient(
                0f to Color.Transparent, 0.034f to Color.White.copy(alpha = 0.43f),
                0.073f to Color.Transparent, 1f to Color.Transparent, center = c,
            )
            val idleStroke = Stroke(1.dp.toPx())
            val seekingStroke = Stroke(2.dp.toPx())
            onDrawBehind {
                if (g.radius <= 0f) return@onDrawBehind
                if (dropElevation() > 0.05f) return@onDrawBehind
                val p = shown().coerceIn(0f, 1f)
                val tip = g.tip(p)
                val activeRadius = (tip - c).getDistance()
                val tipAngle = degrees(atan2(tip.y - c.y, tip.x - c.x))
                val isSeeking = seeking()
                val light = if (isSeeking) seekingLight else idleLight
                rotate(tipAngle - 12f, c) {
                    drawArc(light, 0f, 26f, false, c - Offset(activeRadius, activeRadius),
                        Size(activeRadius * 2, activeRadius * 2), style = if (isSeeking) seekingStroke else idleStroke)
                }
            }
        })
    }
}

/** The artwork inside the label or the picture disc, cropped to the circle. */
@Composable
private fun ArtworkCircle(artwork: String?, modifier: Modifier) {
    AsyncImage(
        model = artwork,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.then(Modifier.clip(CircleShape)),
    )
}

private data class VinylColors(val base: Color, val tint: Color, val darkTint: Color, val accent: Color)

private fun resolveVinylColors(style: VinylAppearance, palette: Color): VinylColors {
    if (style.finish == VinylFinish.GOLD_RECORD) {
        val goldBase = Color(0xFFC8A042)
        val goldTint = Color(0xFFF7E29C)
        val goldDark = Color(0xFF6B4E12)
        val goldAccent = Color(0xFFE6C367)
        return VinylColors(goldBase, goldTint, goldDark, goldAccent)
    }
    val picture = style.finish == VinylFinish.PICTURE_DISC
    val colorMode = if (picture) VinylColorMode.BLACK else style.colorMode
    val raw = when (colorMode) {
        VinylColorMode.BLACK -> Color(0xFF17181A)
        VinylColorMode.ALBUM -> palette
        VinylColorMode.CUSTOM -> Color(style.customColor)
    }
    val neutral = colorMode == VinylColorMode.BLACK || raw == Color.Unspecified || raw == Color.White
    val base = if (neutral) Color(0xFF17181A) else {
        lerp(raw.copy(alpha = 1f), Color(0xFF141416), if (raw.luminance() > 0.55f) 0.34f else 0.16f)
    }
    val customTint = style.secondaryColor.takeIf { colorMode == VinylColorMode.CUSTOM }
    val tint = customTint?.let { Color(it) } ?: lerp(base, Color.White, if (neutral) 0.44f else 0.60f)
    val darkTint = lerp(base, Color.Black, 0.72f)
    val accent = customTint?.let { Color(it) } ?: lerp(tint, Color(0xFFE7D3A3), if (neutral) 0.25f else 0.15f)
    return VinylColors(base, tint, darkTint, accent)
}

private class VinylWaxCache(
    val swirlPaths: List<Path>,
    val spots: List<Pair<Offset, Float>>,
    val haze: List<Brush>,
)

private fun buildVinylWaxCache(
    finish: VinylFinish,
    seedKey: String,
    r: Float,
    center: Offset,
    base: Color,
    tint: Color,
    darkTint: Color,
    accent: Color,
): VinylWaxCache {
    val random = Random(seedKey.hashCode() xor finish.ordinal * 73)
    val swirlPaths = if (finish == VinylFinish.MARBLED || finish == VinylFinish.SWIRL) {
        List(if (finish == VinylFinish.SWIRL) 14 else 22) { i ->
            val marble = finish == VinylFinish.MARBLED
            val phase = random.nextFloat() * 6.283f
            val offset = (i - 10) * r * (0.082f + random.nextFloat() * 0.036f)
            val amplitude = r * (0.06f + random.nextFloat() * 0.16f)
            val start = phase * 0.36f + offset / r.coerceAtLeast(1f)
            val points = List(65) { step ->
                val t = step / 64f
                if (marble) {
                    val x = (t * 2.55f - 1.275f) * r
                    val y = offset + sin(t * 7.5f + phase) * amplitude +
                        sin(t * 18f + phase * 1.6f) * amplitude * 0.28f
                    val angle = 0.52f + (i % 3) * 0.08f
                    center + Offset(x * cos(angle) - y * sin(angle), x * sin(angle) + y * cos(angle))
                } else {
                    val distance = r * (0.24f + t * 0.90f) +
                        sin(t * 8.5f + phase) * amplitude * 0.24f
                    polar(center, distance, start + t * (3.5f + sin(phase) * 1.0f))
                }
            }
            Path().apply {
                moveTo(points.first().x, points.first().y)
                for (step in 1 until points.lastIndex) {
                    val point = points[step]
                    val middle = (point + points[step + 1]) * 0.5f
                    quadraticTo(point.x, point.y, middle.x, middle.y)
                }
                lineTo(points.last().x, points.last().y)
            }
        }
    } else emptyList()
    val spotCount = when (finish) {
        VinylFinish.GLITTER, VinylFinish.GALAXY -> 150
        VinylFinish.SPLATTER -> 110
        VinylFinish.SHIMMER -> 85
        else -> 0
    }
    val spots = List(spotCount) {
        val radial = r * (0.48f + 0.54f * random.nextFloat())
        polar(center, radial, random.nextFloat() * 6.283f) to (0.14f + random.nextFloat())
    }
    val hazeCount = if (finish == VinylFinish.SMOKED || finish == VinylFinish.GALAXY) 11 else 0
    val haze = List(hazeCount) { i ->
        val pt = polar(center, r * (0.58f + random.nextFloat() * 0.34f), random.nextFloat() * 6.283f)
        val ink = when {
            finish == VinylFinish.SMOKED -> if (i % 3 == 0) lerp(darkTint, Color.Black, 0.35f) else darkTint
            i % 3 == 0 -> tint
            i % 3 == 1 -> lerp(tint, Color(0xFF8D57BD), 0.58f)
            else -> lerp(accent, Color(0xFF4792B8), 0.48f)
        }
        Brush.radialGradient(
            listOf(ink.copy(alpha = if (finish == VinylFinish.SMOKED) 0.72f else 0.78f), ink.copy(alpha = 0f)),
            pt,
            (r * (0.36f + (i % 3) * 0.08f)).coerceAtLeast(1f),
        )
    }
    return VinylWaxCache(swirlPaths, spots, haze)
}

private fun DrawScope.drawVinylWax(
    finish: VinylFinish,
    r: Float,
    center: Offset,
    base: Color,
    tint: Color,
    darkTint: Color,
    accent: Color,
    hasArtwork: Boolean,
    cache: VinylWaxCache,
) {
    val baseFill = when (finish) {
        VinylFinish.TRANSLUCENT -> base.copy(alpha = 0.42f)
        VinylFinish.SMOKED -> base.copy(alpha = 0.62f)
        VinylFinish.GLITTER -> base.copy(alpha = 0.78f)
        VinylFinish.PICTURE_DISC -> if (hasArtwork) Color.Transparent else base
        else -> base
    }
    drawCircle(baseFill, r, center)
    when (finish) {
        VinylFinish.TRANSLUCENT, VinylFinish.SMOKED -> {
            drawCircle(
                Brush.radialGradient(
                    0.44f to base.copy(alpha = 0.82f),
                    0.56f to tint.copy(alpha = 0.44f),
                    0.82f to Color.Transparent,
                    0.96f to tint.copy(alpha = 0.46f),
                    1f to base.copy(alpha = 0.78f),
                    center = center,
                    radius = r,
                ),
                r,
                center,
            )
            if (finish == VinylFinish.SMOKED) {
                for (cloud in cache.haze) drawRect(cloud)
            }
        }
        VinylFinish.MARBLED, VinylFinish.SWIRL -> {
            for ((i, path) in cache.swirlPaths.withIndex()) {
                val ink = when (i % 3) {
                    0 -> darkTint
                    1 -> tint
                    else -> lerp(tint, accent, 0.5f)
                }
                val width = if (finish == VinylFinish.MARBLED) 0.008f else 0.034f
                val band = r * width * (1 + i % 4)
                drawPath(path, ink.copy(alpha = 0.14f), style = Stroke(band * 2.5f, cap = StrokeCap.Round))
                drawPath(path, ink.copy(alpha = 0.34f + (i % 3) * 0.11f), style = Stroke(band, cap = StrokeCap.Round))
            }
        }
        VinylFinish.GALAXY -> {
            drawCircle(darkTint, r, center)
            for (cloud in cache.haze) drawRect(cloud)
            for ((point, amount) in cache.spots) {
                val starColor = if (amount > 0.85f) lerp(tint, Color.White, 0.75f) else Color.White
                drawCircle(starColor.copy(alpha = (0.58f * amount).coerceAtMost(0.9f)), r * 0.0036f * amount, point)
            }
        }
        VinylFinish.SPLATTER, VinylFinish.GLITTER -> {
            val glitter = finish == VinylFinish.GLITTER
            for ((point, amount) in cache.spots) {
                if (glitter) {
                    val sparkle = lerp(tint, Color.White, 0.72f).copy(alpha = (amount * 0.85f).coerceAtMost(0.95f))
                    val fleck = r * 0.0065f * amount
                    drawCircle(sparkle, fleck, point)
                    if (amount > 0.82f) {
                        drawCircle(Color.White.copy(alpha = 0.75f), fleck * 0.45f, point)
                    }
                } else {
                    val ink = when {
                        amount > 0.75f -> tint
                        amount > 0.45f -> accent
                        else -> darkTint
                    }
                    val angle = atan2(point.y - center.y, point.x - center.x)
                    val end = polar(point, r * 0.105f * amount * amount, angle + (amount - 0.6f) * 0.55f)
                    drawLine(ink.copy(alpha = 0.18f), point, end, r * 0.034f * amount, StrokeCap.Round)
                    drawLine(ink.copy(alpha = 0.82f), point, end, r * 0.014f * amount, StrokeCap.Round)
                    drawCircle(ink.copy(alpha = 0.72f), r * 0.015f * amount, point)
                }
            }
        }
        VinylFinish.SPLIT -> {
            drawArc(lerp(base, tint, 0.90f), 21f, 180f, true, topLeft = center - Offset(r, r), size = Size(r * 2f, r * 2f))
            val seamRad = 21f * (PI / 180f).toFloat()
            val seamA = polar(center, r, seamRad)
            val seamB = polar(center, r, seamRad + PI.toFloat())
            drawLine(lerp(base, tint, 0.5f).copy(alpha = 0.45f), seamA, seamB, r * 0.025f)
        }
        VinylFinish.COLOR_IN_COLOR -> {
            drawCircle(
                Brush.radialGradient(
                    0.56f to tint.copy(alpha = 0.92f),
                    0.67f to tint.copy(alpha = 0.78f),
                    0.74f to lerp(tint, base, 0.5f).copy(alpha = 0.35f),
                    0.80f to Color.Transparent,
                    center = center,
                    radius = r,
                ),
                r,
                center,
            )
        }
        VinylFinish.SHIMMER, VinylFinish.METALLIC -> {
            val strong = finish == VinylFinish.METALLIC
            drawCircle(
                if (strong) Brush.sweepGradient(
                    0f to darkTint, 0.12f to tint, 0.22f to lerp(tint, Color.White, 0.35f), 0.30f to base,
                    0.42f to darkTint, 0.60f to tint, 0.72f to lerp(tint, Color.White, 0.3f), 0.82f to base,
                    1f to darkTint, center = center,
                ) else Brush.linearGradient(
                    listOf(
                        darkTint,
                        tint.copy(alpha = 0.22f),
                        lerp(tint, Color.White, 0.28f).copy(alpha = 0.76f),
                        base.copy(alpha = 0.52f),
                        accent.copy(alpha = 0.46f),
                    ),
                    start = center + Offset(-r, r),
                    end = center + Offset(r, -r),
                ),
                r,
                center,
            )
            if (!strong) for ((point, amount) in cache.spots) {
                drawCircle(Color.White.copy(alpha = 0.24f * amount), r * 0.005f * amount, point)
            }
        }
        VinylFinish.PINWHEEL -> {
            val wedges = 12
            val sweep = 360f / wedges
            val topLeft = center - Offset(r, r)
            val box = Size(r * 2f, r * 2f)
            for (i in 0 until wedges) {
                val wedgeColor = if (i % 2 == 0) base else lerp(base, tint, 0.88f)
                drawArc(wedgeColor, i * sweep, sweep + 0.6f, true, topLeft = topLeft, size = box)
            }
        }
        VinylFinish.TRI_COLOR -> {
            val topLeft = center - Offset(r, r)
            val box = Size(r * 2f, r * 2f)
            val c1 = base
            val c2 = lerp(base, tint, 0.86f)
            val c3 = lerp(darkTint, accent, 0.58f)
            drawArc(c1, -30f, 120.8f, true, topLeft = topLeft, size = box)
            drawArc(c2, 90f, 120.8f, true, topLeft = topLeft, size = box)
            drawArc(c3, 210f, 120.8f, true, topLeft = topLeft, size = box)
        }
        VinylFinish.GOLD_RECORD -> {
            drawCircle(
                Brush.sweepGradient(
                    0.00f to darkTint,
                    0.11f to base,
                    0.22f to tint,
                    0.31f to Color(0xFFFFF4C8),
                    0.41f to base,
                    0.52f to darkTint,
                    0.64f to base,
                    0.75f to tint,
                    0.83f to Color(0xFFFFF0B8),
                    0.92f to base,
                    1.00f to darkTint,
                    center = center,
                ),
                r,
                center,
            )
        }
        VinylFinish.PICTURE_DISC -> {
            drawCircle(Color.White.copy(alpha = 0.12f), r * 0.985f, center, style = Stroke(r * 0.03f))
        }
        VinylFinish.PLAIN -> Unit
    }
}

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
