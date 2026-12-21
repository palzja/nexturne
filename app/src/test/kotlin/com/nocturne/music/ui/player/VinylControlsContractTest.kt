package com.nocturne.music.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source contracts for the shared staged controls and orientation; final layout and touches still need a device test. */
class VinylControlsContractTest {
    private fun source(name: String): String {
        val relative = "src/main/kotlin/com/nocturne/music/ui/player/$name.kt"
        return listOf(File(relative), File("app/$relative")).first { it.isFile }.readText()
    }

    @Test
    fun stagedControlsReplaceTheDefaultControlsWithoutChangingLyricsOrHiddenThumbnailMode() {
        val controls = source("FullPlayer").substringAfter("private fun ColumnScope.Controls(")
        val staged = controls.substringBefore("\n    TitleBlock(player, graph, item, ink, glass, showLyrics")
        assertTrue(staged.contains("val staged = layout != NowPlayingLayout.DEFAULT"))
        assertTrue(staged.contains("if (staged && !showLyrics && !hideThumbnail)"))
        assertTrue(staged.contains("StagedControls("))
        assertTrue(staged.contains("onToggleOrientation = onToggleOrientation"))
        assertTrue(staged.contains("showActions = false"))
        assertTrue(staged.contains("VinylLyricPreview("))
        assertTrue(staged.contains("VolumeRow("))
        assertTrue(staged.contains("QualityLabel("))
        assertTrue("do not fall through to the old stack", staged.trimEnd().endsWith("return\n    }"))
        assertFalse(staged.contains("PlayerSeekBar("))
        assertFalse(staged.contains("Transport(player"))
    }

    @Test
    fun portraitAndLandscapeRailsContainTheRealActionsInReferenceOrder() {
        val text = source("VinylControls")
        val order = listOf("menuButton()", "likeButton()", "previousButton()", "playButton()", "nextButton()", "orientationButton()")
        val normalRail = text.substringAfter("} else {\n                    Column(horizontalAlignment = Alignment.CenterHorizontally) {")
        var previous = -1
        for (action in order) {
            val at = normalRail.indexOf(action)
            assertTrue("missing or misplaced $action", at > previous)
            previous = at
        }
        assertFalse("no gap between pills in the portrait rail", normalRail.substringBefore("\n                    }\n                }").contains("Arrangement.spacedBy"))
        for (action in listOf("toggleLike(graph", "player.previous()", "player.playPauseOrReplay()", "player.next()", "more")) {
            assertTrue("real action $action is connected", text.contains(action))
        }
        val landscapeRail = text.substringAfter("verticalAlignment = Alignment.CenterVertically,\n            ) {")
        val landscapeOrder = listOf("previousButton()", "playButton()", "nextButton()", "likeButton()", "menuButton()", "orientationButton()")
        previous = -1
        for (action in landscapeOrder) {
            val at = landscapeRail.indexOf(action)
            assertTrue("missing or misplaced landscape $action", at > previous)
            previous = at
        }
        assertTrue("compact portrait uses two shorter columns", text.contains("// Two shorter columns instead of a rail that would not fit beside the credits."))
        assertTrue("landscape rail lays actions in one row", text.contains("if (landscape)"))
        assertTrue("pill is 52 dp wide", text.contains("private val PillWidth = 52.dp"))
        assertTrue("pill height is 92 % clamped to 38..48 dp", text.contains("private fun pillHeight(): Dp = (PillWidth.value * 0.92f).coerceIn(38f, 48f).dp"))
        assertTrue("capsule is 46 x 38.84 dp inside the pill", text.contains(".width(PillWidth - 6.dp)") && text.contains(".height(pillHeight() - 9.dp)"))
        assertTrue("capsule uses 13 % accent", text.contains("ink.button.copy(alpha = 0.13f)"))
        assertTrue("buttons really disable, not just dim", text.contains("enabled = enabled"))
        assertTrue("orientation action reaches the controller", text.contains("onToggleOrientation?.invoke()"))
        assertFalse("controller actions must stay on the UI thread", text.contains("graph.scope"))
    }

    @Test
    fun fullPlayerConnectsTheLandscapeToggleAndSingleLineVinylPreview() {
        val text = source("FullPlayer")
        assertTrue(text.contains("rememberVinylOrientation("))
        assertTrue(text.contains("enabled = stagedSkin && !hideThumb && sheetView?.hidden?.value != true"))
        assertTrue(text.contains("onToggleOrientation = vinylOrientation.toggle"))
        assertTrue(text.contains("VinylLyricPreview(player, toggleLyrics, compact = landscape || config.screenHeightDp < 620, singleLine = true)"))
        assertTrue(text.contains("landscape = true"))
        assertTrue(text.contains("vinylOrientation.cleanup(); onCollapse()"))
        assertTrue("every staged layout is full-bleed", text.contains("val stagedSkin = nowPlayingLayout != NowPlayingLayout.DEFAULT"))
        assertTrue(text.contains("val fullBleed = (if (stagedSkin) true else fullCoverPref && !landscape) && !hideThumb"))
    }
}
