package com.nocturne.music.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/** The mark drawn in code and the generated drawables share one geometry; the tile's squircle is one closed outline. */
class NocturneMarkTest {
    private val m = NocturneMark

    private fun at(deg: Float, r: Float = m.RADIUS) =
        (m.CX + r * cos(Math.toRadians(deg.toDouble())).toFloat()) to (m.CY + r * sin(Math.toRadians(deg.toDouble())).toFloat())

    @Test
    fun boxHoldsTheRingAndTheTick() {
        // the outermost circle defines the box on both axes
        assertEquals(m.TOP, m.CY - m.OUTER, 0.01f)
        assertEquals(m.BOTTOM, m.CY + m.OUTER, 0.01f)
        assertEquals(m.LEFT, m.CX - m.OUTER, 0.01f)
        assertEquals(m.RIGHT, m.CX + m.OUTER, 0.01f)
        // a square box: the aperture has no vertical overhang
        assertEquals(m.BOX_W, m.BOX_H, 0.01f)
        // the three circles nest, outermost first, and the band is the gap between the first two
        assertTrue(m.OUTER > m.MID)
        assertTrue(m.MID > m.INNER)
        // the tick starts inside the band and runs out past its outer edge on the right
        assertTrue(m.TICK_LEFT > m.CX)
        assertTrue(m.TICK_LEFT < m.CX + m.OUTER)
        assertEquals(m.RIGHT, m.TICK_RIGHT, 0.01f)
        // and it is centred on the aperture's waist
        assertEquals(m.CY, (m.TICK_TOP + m.TICK_BOTTOM) / 2f, 0.01f)
    }

    @Test
    fun drawablesUseTheSameGeometry() {
        // One even-odd path, exactly as the launcher drawables carry it: the three circles and the tick that is
        // subtracted from the band to make the notch.
        val d = "M54,26C69.464,26 82,38.536 82,54C82,69.464 69.464,82 54,82C38.536,82 26,69.464 26,54" +
            "C26,38.536 38.536,26 54,26ZM54,36.769C44.483,36.769 36.769,44.483 36.769,54" +
            "C36.769,63.517 44.483,71.231 54,71.231C63.517,71.231 71.231,63.517 71.231,54" +
            "C71.231,44.483 63.517,36.769 54,36.769ZM54,44.308C59.353,44.308 63.692,48.647 63.692,54" +
            "C63.692,59.353 59.353,63.692 54,63.692C48.647,63.692 44.308,59.353 44.308,54" +
            "C44.308,48.647 48.647,44.308 54,44.308ZM68,51.846L82,51.846L82,56.154L68,56.154Z"
        for (name in listOf("ic_notification", "ic_launcher_monochrome", "ic_launcher_foreground")) {
            val xml = File("src/main/res/drawable/$name.xml").readText()
            assertTrue("$name holds the mark's path", xml.contains("android:pathData=\"$d\""))
            assertTrue("$name fills it even-odd", xml.contains("android:fillType=\"evenOdd\""))
            // the tick must not be a second shape laid over the band
            assertTrue("$name has one shape", Regex("android:pathData=\"").findAll(xml).count() == 1)
        }
    }

    @Test
    fun squircleIsOneClosedOutline() {
        val side = 1024f
        val steps = m.squircleSteps(side)
        assertEquals(16, steps.size)
        var x = steps[0].second[0]
        var y = steps[0].second[1]
        val startX = x
        val startY = y
        for ((kind, v) in steps.drop(1)) {
            when (kind) {
                0 -> {
                    x = v[0]
                    y = v[1]
                }
                1 -> {
                    x = v[4]
                    y = v[5]
                }
                else -> {
                    // the arc starts where the path is and ends on the same circle
                    val cx = (v[0] + v[2]) / 2f
                    val cy = (v[1] + v[3]) / 2f
                    val r = (v[2] - v[0]) / 2f
                    val a0 = Math.toRadians(v[4].toDouble())
                    assertEquals(x, cx + r * cos(a0).toFloat(), 0.05f)
                    assertEquals(y, cy + r * sin(a0).toFloat(), 0.05f)
                    val a1 = Math.toRadians((v[4] + v[5]).toDouble())
                    x = cx + r * cos(a1).toFloat()
                    y = cy + r * sin(a1).toFloat()
                }
            }
            assertTrue(x in -0.01f..side + 0.01f && y in -0.01f..side + 0.01f)
        }
        // the last corner ends on the top edge, mirrored from the start: the close is a straight edge
        assertEquals(side - startX, x, 0.05f)
        assertEquals(startY, y, 0.05f)
    }

    @Test
    fun loaderLevelsStayInRange() {
        val out = FloatArray(3)
        for (k in 0..100) {
            m.levels(k / 100f, 0.55f, out)
            for (v in out) assertTrue(v in 0.55f..1f)
        }
        // the tick is at its shortest at phase 0 and its full length half a period in
        m.levels(0f, 0.55f, out)
        assertEquals(0.55f, out[0], 1e-4f)
        m.levels(0.5f, 0.55f, out)
        assertEquals(1f, out[0], 1e-4f)
    }
}
