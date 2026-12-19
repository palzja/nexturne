package com.nocturne.music.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source contracts for Vinyl controls and orientation; final layout and touches still need a device test. */
class VinylControlsContractTest {
    private fun source(name: String): String {
        val relative = "src/main/kotlin/com/nocturne/music/ui/player/$name.kt"
        return listOf(File(relative), File("app/$relative")).first { it.isFile }.readText()
    }

    @Test
    fun vinylReplacesTheDefaultControlsWithoutChangingLyricsOrHiddenThumbnailMode() {
        val controls = source("FullPlayer").substringAfter("private fun ColumnScope.Controls(")
        val vinyl = controls.substringBefore("\n    TitleBlock(player, graph, item, ink, glass, showLyrics")
        assertTrue(vinyl.contains("layout == NowPlayingLayout.VINYL && !showLyrics && !hideThumbnail"))
        assertTrue(vinyl.contains("VinylControls("))
        assertTrue(vinyl.contains("showActions = false"))
        assertTrue(vinyl.contains("VinylLyricPreview("))
        assertTrue(vinyl.contains("VolumeRow("))
        assertTrue(vinyl.contains("QualityLabel("))
        assertTrue("do not fall through to the old stack", vinyl.trimEnd().endsWith("return\n    }"))
        assertFalse(vinyl.contains("PlayerSeekBar("))
        assertFalse(vinyl.contains("Transport(player"))
    }

    @Test
    fun portraitAndLandscapeRailsContainTheRealActionsInReferenceOrder() {
        val text = source("VinylControls")
        val order = listOf("orientationButton()", "menuButton()", "likeButton()", "previousButton()", "playButton()", "nextButton()")
        val normalRail = text.substringAfter("} else {\n                    Column(verticalArrangement")
        var previous = -1
        for (action in order) {
            val at = normalRail.indexOf(action)
            assertTrue("missing or misplaced $action", at > previous)
            previous = at
        }
        for (action in listOf("toggleLike(graph", "player.previous()", "player.playPauseOrReplay()", "player.next()", "onMore(anchor)")) {
            assertTrue("real action $action is connected", text.contains(action))
        }
        val landscapeRail = text.substringAfter("// Six 48 dp targets and five 4 dp gaps occupy 308 dp")
        val landscapeOrder = listOf("previousButton()", "playButton()", "nextButton()", "likeButton()", "menuButton()", "orientationButton()")
        previous = -1
        for (action in landscapeOrder) {
            val at = landscapeRail.indexOf(action)
            assertTrue("missing or misplaced landscape $action", at > previous)
            previous = at
        }
        assertTrue("portrait rail has six touch targets", text.contains("if (compact) 156.dp else 298.dp"))
        assertTrue("landscape rail lays actions in one row", text.contains("if (landscape)"))
        assertTrue("buttons really disable, not just dim", text.contains("enabled = enabled"))
        assertTrue("orientation action reaches the controller", text.contains("onToggleOrientation?.invoke()"))
        assertFalse("controller actions must stay on the UI thread", text.contains("graph.scope"))
    }

    @Test
    fun fullPlayerConnectsTheLandscapeToggleAndMultiLineVinylPreview() {
        val text = source("FullPlayer")
        assertTrue(text.contains("rememberVinylOrientation("))
        assertTrue(text.contains("onToggleOrientation = vinylOrientation.toggle"))
        assertTrue(text.contains("VinylLyricPreview(player, toggleLyrics"))
        assertTrue(text.contains("landscape = true"))
        assertTrue(text.contains("vinylOrientation.cleanup(); onCollapse()"))
    }
}
