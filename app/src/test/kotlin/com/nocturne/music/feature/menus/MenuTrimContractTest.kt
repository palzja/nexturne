package com.nocturne.music.feature.menus

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Source contracts for the song menu opened from the player's "more actions" row: it holds only the actions the player
 * menu does not already offer. Compose itself is not run here.
 */
class MenuTrimContractTest {
    private fun source(path: String): String {
        val relative = "src/main/kotlin/com/nocturne/music/$path"
        return listOf(File(relative), File("app/$relative")).first { it.isFile }.readText()
    }

    private val itemMenu: String by lazy { source("feature/menus/ItemMenu.kt") }

    private val songMenu: String by lazy {
        itemMenu.substringAfter("private fun SongMenu(").substringBefore("private fun SaveToDeviceRow(")
    }

    @Test
    fun theFlagIsOffForEveryOtherEntryPoint() {
        assertFalse("a menu opened from a list is not trimmed", MenuContext().fromPlayer)
        assertTrue("the context carries the flag", source("feature/menus/Menus.kt").contains("val fromPlayer: Boolean = false"))
        assertFalse("no caller forces the flag", source("feature/menus/Menus.kt").contains("fromPlayer = true"))
    }

    @Test
    fun thePlayerOpensTheMenuWithItsOwnContext() {
        val player = source("ui/player/PlayerMenu.kt")
        assertTrue("the player menu says where it came from", player.contains("Menus.open(item.toTrack(), MenuContext(fromPlayer = true))"))
        assertFalse("it no longer opens the untrimmed menu", player.contains("ItemMenus.open(item.toTrack())"))
    }

    @Test
    fun theMenuDropsWhatThePlayerMenuAlreadyDoes() {
        // the tiles: only "edit" survives (and only for a stored song); no playlist / share / play next
        assertTrue(songMenu.contains("ctx.fromPlayer -> listOfNotNull(edit.takeIf { isStored })"))
        assertTrue("no empty dock", songMenu.contains("if (tiles.isNotEmpty()) QuickTiles(tiles)"))
        // radio, play next and add to queue are rows of the player menu: their group is skipped
        val guard = songMenu.indexOf("if (!ctx.fromPlayer) {")
        assertTrue("the duplicated transport group is guarded", guard > 0)
        assertTrue("add to queue sits inside the guard", songMenu.indexOf("R.string.menus_add_to_queue") > guard)
        assertTrue("start radio sits inside the guard", songMenu.indexOf("R.string.menus_start_radio") > guard)
        // the download row and the album / artist / details rows are skipped too
        assertTrue(songMenu.contains("// the player menu has the download row: here only the action it lacks"))
        assertTrue(songMenu.contains("// only \"Muat ulang\": album, artist and details are rows of the player menu itself"))
        assertTrue(songMenu.contains("if (!ctx.fromPlayer || !isLocal) {"))
    }

    @Test
    fun theRowsThePlayerMenuLacksStay() {
        for (kept in listOf("menus_pin", "menus_add_library", "menus_refetch", "menus_edit", "menus_save_device")) {
            assertTrue("kept row $kept", itemMenu.contains(kept))
        }
        // the whole menu still exists for every other entry point
        assertTrue(songMenu.contains("else ->"))
        assertTrue(itemMenu.contains("private fun AlbumMenu("))
    }
}
