package com.nocturne.music.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source regression for the NON_LOCAL_RETURN marker rejected by R8; a full dex build still belongs to CI. */
class VinylPreviewDexContractTest {
    private fun source(): String {
        val relative = "src/main/kotlin/com/nocturne/music/feature/lyrics/VinylLyricPreview.kt"
        return listOf(File(relative), File("app/$relative")).first { it.isFile }.readText()
    }

    @Test
    fun inlineComposeKeyBlocksDoNotContainEarlyExits() {
        val text = source()
        assertFalse(text.contains("return@key"))
        val songKey = text.substringAfter("key(item.mediaId) {").substringBefore("/** Keep early exits")
        assertTrue(songKey.contains("VinylLyricContent("))
        assertFalse(songKey.contains("return"))
        val timelineKey = text.substringAfter("key(lyrics.timeline, lyrics.offsetMs) {").substringBefore("internal data class")
        assertTrue(timelineKey.contains("rememberLyricsTicker("))
        assertFalse(timelineKey.contains("return"))
    }

    @Test
    fun normalFunctionRetainsTheEmptyLyricsAndLifecycleGuards() {
        val text = source()
        assertTrue(text.contains("private fun VinylLyricContent("))
        assertTrue(text.contains("if (lines.isEmpty()) return"))
        assertTrue(text.contains("if (lyrics.timeline.mainLines.isEmpty()) return"))
        assertTrue(text.contains("if (!enabled || item == null || !visible) return"))
        assertTrue(text.contains("paused = paused"))
        assertTrue(text.contains("lyrics.songId") || text.contains("it.songId == item.mediaId"))
        assertTrue(text.contains("LyricsBridge.covered"))
    }
}
