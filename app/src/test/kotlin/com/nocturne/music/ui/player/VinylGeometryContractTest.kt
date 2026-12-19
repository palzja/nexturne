package com.nocturne.music.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geometry contract for [VinylStage]'s enlarged portrait close-up and whole-disc landscape pane.
 *
 * The unit-test JVM has no Compose runtime, so this mirrors the pure `RecordGeometry` math with constants read from
 * the production source. Visual placement, actual touch handling and rendering still need a device check.
 */
class VinylGeometryContractTest {
    private fun source(): String {
        val relative = "src/main/kotlin/com/nocturne/music/ui/player/VinylStage.kt"
        return listOf(File(relative), File("app/$relative")).first { it.isFile }.readText()
    }

    private fun floatConstant(name: String): Float {
        val match = Regex("""const val $name = ([0-9.]+)f""").find(source())
            ?: error("missing $name in VinylStage.kt")
        return match.groupValues[1].toFloat()
    }

    private data class Geometry(
        val width: Float,
        val height: Float,
        val landscape: Boolean,
        val radius: Float,
        val unit: Float,
        val reach: Float,
        val outer: Float,
        val inner: Float,
        val centerX: Float,
        val centerY: Float,
        val pivotX: Float,
        val pivotY: Float,
    ) {
        private val distance = hypot(centerX - pivotX, centerY - pivotY)
        private val towardCenter = atan2(centerY - pivotY, centerX - pivotX)

        fun angle(progress: Float): Float {
            val groove = outer + (inner - outer) * progress.coerceIn(-0.10f, 1f)
            val cosine = (reach * reach + distance * distance - groove * groove) /
                max(2f * reach * distance, 1f)
            return towardCenter - acos(cosine.coerceIn(-1f, 1f))
        }

        fun tip(progress: Float): Pair<Float, Float> {
            val a = angle(progress)
            return pivotX + cos(a) * reach to pivotY + sin(a) * reach
        }

        fun fraction(angle: Float): Float {
            val a = angle.coerceIn(angle(0f), angle(1f))
            val x = pivotX + cos(a) * reach
            val y = pivotY + sin(a) * reach
            return ((outer - hypot(x - centerX, y - centerY)) / max(outer - inner, 1f)).coerceIn(0f, 1f)
        }

        fun containsVisibleRecord(x: Float, y: Float): Boolean =
            radius > 1f && x in 0f..width && y in 0f..height &&
                hypot(x - centerX, y - centerY) <= radius

        fun grooveDistance(progress: Float): Float = outer + (inner - outer) * progress
    }

    private fun geometry(width: Float, height: Float, landscape: Boolean = false): Geometry {
        val portraitWidth = floatConstant("RECORD_WIDTH_FRACTION")
        val portraitHeight = floatConstant("RECORD_HEIGHT_FRACTION")
        val armUnit = floatConstant("RECORD_ARM_UNIT_FRACTION")
        val landscapeWidth = floatConstant("LANDSCAPE_RECORD_WIDTH_FRACTION")
        val landscapeHeight = floatConstant("LANDSCAPE_RECORD_HEIGHT_FRACTION")
        val radius = if (landscape) {
            min(width * landscapeWidth, height * landscapeHeight)
        } else {
            min(width * portraitWidth, height * portraitHeight)
        }
        val unit = radius / armUnit
        val reach = max(radius * if (landscape) 1.24f else 1.39f, 1f)
        val outer = radius * 0.952f
        val inner = radius * 0.565f
        val centerX: Float
        val centerY: Float
        val pivotX: Float
        val pivotY: Float
        if (landscape) {
            centerX = width * 0.46f
            centerY = height * 0.50f
            pivotX = min(centerX + radius * 1.11f, width - unit * 0.09f)
            pivotY = max(centerY - radius * 0.62f, unit * 0.13f)
        } else {
            pivotX = width * 0.895f
            pivotY = min(max(width * 0.125f, unit * 0.088f), radius * 1.6f)
            val vertical = radius - pivotY
            val maxDistance = max(reach + inner - radius * 0.02f, 0f)
            val maxHorizontal = sqrt(max(maxDistance * maxDistance - vertical * vertical, 0f))
            centerX = max(width * 0.163f, pivotX - maxHorizontal)
            centerY = radius
        }
        return Geometry(width, height, landscape, radius, unit, reach, outer, inner, centerX, centerY, pivotX, pivotY)
    }

    @Test
    fun portraitDiscIsEnlargedWithItsLeftSideClippedLikeTheReference() {
        // 360x400 was previously capped by height: min(253.1, 178.4) = 178.4. The new floor is min(280.8, 196).
        val short = geometry(360f, 400f)
        assertEquals(196f, short.radius, 0.01f)
        assertTrue("left side stays oversized and clipped", short.centerX - short.radius < -100f)
        assertTrue("disc nearly fills the stage height", short.centerY + short.radius >= 392f)
        assertTrue("disc is physically larger than before", short.radius > 178.4f)

        // 360x480: old radius was 214.08 (height-limited); new radius is 235.2 (height-limited at 0.49).
        val medium = geometry(360f, 480f)
        assertEquals(235.2f, medium.radius, 0.01f)
        assertTrue(medium.centerX - medium.radius < -150f)
        assertEquals(medium.height * 0.49f, medium.radius, 0.01f)

        // 360x550: old radius was 253.08 (width-limited); new radius is 269.5 (height-limited at 0.49).
        val tall = geometry(360f, 550f)
        assertEquals(269.5f, tall.radius, 0.01f)
        assertTrue(tall.radius > min(360f * 0.703f, 550f * 0.446f))
        assertEquals(tall.height * 0.49f, tall.radius, 0.01f)

        // 360x800: old radius was 253.08; new radius reaches the 0.78 width ceiling.
        val full = geometry(360f, 800f)
        assertEquals(280.8f, full.radius, 0.01f)
        assertTrue(full.centerX - full.radius < -200f)
    }

    @Test
    fun landscapeFitsTheWholeDiscInItsPaneAndKeepsThePivotVisible() {
        for ((width, height) in listOf(800f to 360f, 915f to 411f, 400f to 300f, 360f to 800f)) {
            val g = geometry(width, height, landscape = true)
            val expected = min(width * 0.44f, height * 0.46f)
            assertEquals(expected, g.radius, 0.01f)
            assertTrue("disc left inside pane", g.centerX - g.radius >= -0.01f)
            assertTrue("disc right inside pane", g.centerX + g.radius <= width + 0.01f)
            assertTrue("disc top inside pane", g.centerY - g.radius >= -0.01f)
            assertTrue("disc bottom inside pane", g.centerY + g.radius <= height + 0.01f)
            assertEquals(width * 0.46f, g.centerX, 0.01f)
            assertEquals(height * 0.50f, g.centerY, 0.01f)
            assertTrue("pivot inside pane", g.pivotX in 0f..width && g.pivotY in 0f..height)
            assertTrue("landscape disc stays large relative to height", g.radius >= height * 0.40f || width < height)
        }
    }

    @Test
    fun tonearmTipLandsOnTheGrooveRingAcrossPortraitAndLandscapeSizes() {
        val cases = listOf(
            Triple(360f, 400f, false),
            Triple(360f, 480f, false),
            Triple(360f, 550f, false),
            Triple(360f, 800f, false),
            Triple(400f, 300f, false),
            Triple(800f, 360f, true),
            Triple(915f, 411f, true),
            Triple(400f, 300f, true),
        )
        for ((width, height, landscape) in cases) {
            val g = geometry(width, height, landscape)
            for (p in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
                val (tx, ty) = g.tip(p)
                val dist = hypot(tx - g.centerX, ty - g.centerY)
                assertEquals("tip on groove at $width x $height landscape=$landscape p=$p", g.grooveDistance(p), dist, 0.05f)
                assertEquals("round trip at $width x $height landscape=$landscape p=$p", p, g.fraction(g.angle(p)), 0.002f)
            }
            // Sweeping from outer to inner groove moves the arm, never a stationary fake arc.
            val outerTip = g.tip(0f)
            val innerTip = g.tip(1f)
            assertTrue(abs(outerTip.first - innerTip.first) + abs(outerTip.second - innerTip.second) > g.radius * 0.1f)
        }
    }

    @Test
    fun onlyPointsOnTheVisibleDiscStartAScrub() {
        val portrait = geometry(360f, 400f)
        assertTrue("disc center", portrait.containsVisibleRecord(portrait.centerX, portrait.centerY))
        assertTrue("visible lower-right groove", portrait.containsVisibleRecord(220f, 250f))
        assertFalse("empty lower-right region", portrait.containsVisibleRecord(330f, 370f))
        assertFalse("clipped part left of the stage", portrait.containsVisibleRecord(-20f, 196f))
        assertFalse("right of the disc, under the arm", portrait.containsVisibleRecord(340f, 200f))
        assertFalse("tonearm pivot is not the record", portrait.containsVisibleRecord(portrait.pivotX, portrait.pivotY))

        val landscape = geometry(800f, 360f, landscape = true)
        assertTrue(landscape.containsVisibleRecord(landscape.centerX, landscape.centerY))
        assertFalse("empty pane corner", landscape.containsVisibleRecord(20f, 20f))
        assertFalse("text-side area is not part of the disc", landscape.containsVisibleRecord(700f, 300f))
    }

    @Test
    fun stageWiresOrientationIntoDrawingHittestAndDensityIndependentCache() {
        val text = source()
        assertTrue(text.contains("landscape: Boolean = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE"))
        assertTrue(Regex("""RecordGeometry\([^)]*landscape\)""").findAll(text).count() >= 5)
        assertTrue("shadow cache must follow orientation", text.contains("val g = RecordGeometry(size, landscape)"))
        assertTrue("gesture hit-test must use the visible disc", text.contains("if (!g.containsVisibleRecord(down.position)) return@awaitEachGesture"))
        assertTrue(text.contains(".pointerInput(durationMs, onSeek, landscape)"))
        assertTrue("semantic seek progress stays available", text.contains("progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)"))
        assertTrue(text.contains("setProgress { value ->"))
        assertTrue("wax stays cached as one display list", text.contains("buildGrooveOverlayCache(center, r.coerceAtLeast(1f), 1.2.dp.toPx(), 2.2.dp.toPx())"))
        assertFalse("no per-frame noise loop", text.contains("Random("))
    }
}
