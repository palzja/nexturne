package com.nocturne.music.feature.appearance

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.PI
import kotlin.math.sin

private const val MAX_BLOBS = 5
private const val PERIOD_MS = 32_000
private const val STILL_PHASE = 0.35f

/** Peak alpha of a blob at its centre. A capped value rather than the tint's own alpha: see the blend note below. */
private const val PEAK = 0.45f

/**
 * Sines sampled once into a table. 256 entries over one cycle is 51 samples for the fastest blob here, and the
 * quantisation error stays far below a pixel.
 */
private const val SINE_TABLE = 256
private const val SINE_MASK = SINE_TABLE - 1
private const val QUARTER = SINE_TABLE / 4
private val TWO_PI = (2.0 * PI).toFloat()

/**
 * Four fixed but irregular stations, never on the centre line and never in a grid: a regular placement is what makes a
 * mesh gradient read as a template. The fifth tint (the cap) repeats the first station at the widest radius, so five
 * cover colours need no fifth placement — it lays a wash over the same corner instead of inventing another spot.
 * Radii are fractions of the longer side: large enough to overlap into a mesh, small enough to keep a corner of base.
 */
private val STATION_X = floatArrayOf(0.18f, 0.82f, 0.30f, 0.75f, 0.18f)
private val STATION_Y = floatArrayOf(0.28f, 0.22f, 0.85f, 0.78f, 0.28f)
private val STATION_R = floatArrayOf(0.72f, 0.66f, 0.82f, 0.58f, 0.90f)

/**
 * Drift. Whole cycles per loop, so the wrap from phase 1 back to 0 is seamless; different whole numbers per blob, so
 * they never travel in lockstep and the picture keeps rearranging itself. [SHIFT] is in cycles and spreads the starts
 * over the period, which also stops two blobs sharing a frequency from moving as a pair.
 */
private val FREQ = intArrayOf(2, 3, 4, 5, 3)
private val SHIFT = floatArrayOf(0f, 0.27f, 0.53f, 0.11f, 0.71f)

/** Drift in fractions of the axis (x by width, y by height): a few percent, so the mesh breathes instead of sliding. */
private val AMPLITUDE = floatArrayOf(0.040f, 0.030f, 0.035f, 0.026f, 0.045f)

/**
 * A slow mesh gradient: three or four large radial blobs drifting over [base]. The caller supplies the colours and a
 * modifier; nothing here touches a player or a preference.
 */
@Composable
internal fun MeshBackdrop(
    colors: List<Color>,
    base: Color,
    modifier: Modifier = Modifier,
    animate: Boolean = true,
    alpha: Float = 1f,
) {
    // Nothing to tint: paint the page colour and leave before the transition is even built.
    if (colors.isEmpty()) {
        Box(modifier.background(base)) {}
        return
    }
    // One tint becomes two blobs — the colour again at half alpha on the second station — otherwise a single cover
    // colour reads as a flat wash with soft corners. Past five the eye cannot tell them apart while the GPU still pays
    // for every shader, so the cap is spent on the first five.
    val tints =
        remember(colors) {
            if (colors.size == 1) listOf(colors[0], colors[0].copy(alpha = colors[0].alpha * 0.5f))
            else colors.take(MAX_BLOBS)
        }

    // One phase for every blob, 32 s per loop: slow enough to read as breathing rather than motion, and the set loops
    // exactly because each frequency is a whole number of cycles. The value is read in the draw block and not here, so
    // a drifting phase redraws this node without recomposing the player around it.
    val drift: State<Float>? =
        if (animate) {
            rememberInfiniteTransition(label = "mesh").animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(PERIOD_MS, easing = LinearEasing), RepeatMode.Restart),
                label = "phase",
            )
        } else {
            null
        }

    // The trigonometry is precomputed once: the draw pass reads this table at each blob's own multiple of the phase, so
    // a frame costs a handful of lookups and no allocation at all.
    val wave = remember { FloatArray(SINE_TABLE) { i -> sin(i * TWO_PI / SINE_TABLE) } }

    // The painter is remembered against its real inputs (tints, page colour, animation source): a sheet that fades the
    // backdrop in hands over a new [alpha] on every frame, which recomposes this node and would otherwise give
    // drawWithCache a brand-new lambda — and therefore a shader rebuild per blob per frame. Nothing else is keyed.
    val painter =
        remember(tints, base, drift) {
            Modifier.drawWithCache {
                // One radial Shader per blob is the expensive part. This block re-runs only on a size change or when
                // the remembered painter above is rebuilt, so the draw pass stays arithmetic and allocates nothing.
                val w = size.width
                val h = size.height
                val longer = maxOf(w, h).coerceAtLeast(1f)
                val count = tints.size
                // SrcOver, not Plus and not Multiply: an additive blob blows a white page out to nothing and a
                // multiply crushes a dark one. Plain over at a peak of 45 % leaves [base] in charge, so even a
                // saturated cover tints a light theme instead of staining it — and a gradient that dies at its edge
                // does the softening a blur would.
                // No RenderEffect and no Modifier.blur anywhere here: both need API 31 and an extra render pass,
                // while the radial gradient is already soft and costs one shader.
                val brushes =
                    Array(count) { i ->
                        val tint = tints[i]
                        val inner = tint.copy(alpha = tint.alpha * PEAK)
                        Brush.radialGradient(
                            0f to inner,
                            0.55f to inner.copy(alpha = inner.alpha * 0.42f),
                            1f to Color.Transparent,
                            center = Offset(w * STATION_X[i], h * STATION_Y[i]),
                            radius = longer * STATION_R[i],
                        )
                    }
                // Enough slack past the bounds to cover the largest amplitude (4.5 %), so a shifted blob stays whole.
                val pad = longer * 0.12f
                val wide = Size(w + 2f * pad, h + 2f * pad)
                val corner = Offset(-pad, -pad)
                onDrawBehind {
                    drawRect(base)
                    val phase = drift?.value ?: STILL_PHASE
                    for (i in 0 until count) {
                        val turn = phase * FREQ[i] + SHIFT[i]
                        val idx = (turn * SINE_TABLE).toInt()
                        // Sine on x and cosine on y from the same table: each blob walks a small ellipse, which hides
                        // the single-frequency loop better than a back-and-forth line would.
                        val dx = AMPLITUDE[i] * w * wave[idx and SINE_MASK]
                        val dy = AMPLITUDE[i] * h * wave[(idx + QUARTER) and SINE_MASK]
                        // The shader keeps the centre it was built with; the drift is a canvas translation, so no
                        // brush is rebuilt per frame.
                        translate(dx, dy) {
                            drawRect(brushes[i], topLeft = corner, size = wide)
                        }
                    }
                }
            }
        }

    Box(
        modifier
            .graphicsLayer {
                this.alpha = alpha.coerceIn(0f, 1f)
                // The blobs are painted past the bounds so a drift can never expose a straight cut; trim them here, on
                // the same layer that carries the sheet's fade.
                clip = true
            }
            .then(painter),
    ) {}
}
