package com.nocturne.music.feature.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source-contract guard for the beta 76 wrong-thread crash; no Android looper is available in JVM tests. */
class PlayerOpsThreadingTest {
    private fun source(): String {
        val relative = "src/main/kotlin/com/nocturne/music/feature/library/PlayerOps.kt"
        return listOf(File(relative), File("app/$relative")).first { it.isFile }.readText()
    }

    @Test
    fun everyControllerOperationLaunchesOnMainEvenWithABackgroundCallerScope() {
        val text = source()
        val launches = Regex("scope\\.launch\\b").findAll(text).count()
        val mainLaunches = Regex("scope\\.launch\\(Dispatchers\\.Main\\.immediate\\)").findAll(text).count()
        assertEquals("play, play next and add to queue must be covered", 3, launches)
        assertEquals("the caller scope must not select the controller thread", launches, mainLaunches)
        assertFalse("an inherited background dispatcher crashes MediaController", Regex("scope\\.launch\\s*\\{").containsMatchIn(text))
    }

    @Test
    fun waitingForTheControllerAlsoSwitchesToMain() {
        val controller = source().substringAfter("suspend fun controller(").substringBefore("/** Plays")
        assertTrue(controller.contains("withContext(Dispatchers.Main.immediate)"))
        assertTrue("waiting remains bounded", controller.contains("withTimeoutOrNull(8_000)"))
        assertTrue("an already connected controller is returned on main too", controller.contains("player.controller ?:"))
    }
}
