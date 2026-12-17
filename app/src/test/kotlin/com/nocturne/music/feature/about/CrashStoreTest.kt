package com.nocturne.music.feature.about

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Local crash-report retention and housekeeping. */
class CrashStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val day = 24L * 3600 * 1000
    private val now = 1_764_495_234_000L

    private fun write(stamp: Long, text: String = "{\"v\":1}") = CrashStore.writePending(tmp.root, text, stamp)!!

    private fun names(): List<String> =
        (CrashStore.dir(tmp.root).listFiles() ?: emptyArray()).map { it.name }.filter { it.startsWith("pending-") }.sorted()

    @Test
    fun `retention defaults to KEEP and reads legacy settings safely`() {
        assertEquals(CrashRetention.KEEP, CrashRetention.parse(null))
        assertEquals(CrashRetention.KEEP, CrashRetention.parse("garbage"))
        assertEquals(CrashRetention.KEEP, CrashRetention.parse("ALWAYS"))
        assertEquals(CrashRetention.KEEP, CrashRetention.parse("ask"))
        assertEquals(CrashRetention.DISCARD, CrashRetention.parse("never"))
        assertEquals(CrashRetention.DISCARD, CrashRetention.parse("discard"))
        assertEquals(CrashRetention.KEEP, CrashStore.readRetention(tmp.root))
    }

    @Test
    fun `retention choice is stored and replaced`() {
        assertTrue(CrashStore.writeRetention(tmp.root, CrashRetention.DISCARD))
        assertEquals("DISCARD", File(CrashStore.dir(tmp.root), "consent.txt").readText())
        assertEquals(CrashRetention.DISCARD, CrashStore.readRetention(tmp.root))
        assertTrue(CrashStore.writeRetention(tmp.root, CrashRetention.KEEP))
        assertEquals(CrashRetention.KEEP, CrashStore.readRetention(tmp.root))
        assertEquals(listOf("consent.txt"), CrashStore.dir(tmp.root).list()!!.toList())
    }

    @Test
    fun `pending reports are written and collisions get unique names`() {
        val a = write(now, "local")
        val b = write(now)
        assertEquals("local", a.readText())
        assertTrue(a.name != b.name)
        assertEquals(2, names().size)
    }

    @Test
    fun `at most five newest reports younger than seven days are kept`() {
        for (i in 0 until 8) write(now + i)
        assertEquals((3 until 8).map { "pending-${now + it}.json" }, names())

        val dir = CrashStore.dir(tmp.root)
        File(dir, "pending-${now - 8 * day}.json").writeText("old")
        assertTrue(CrashStore.prune(tmp.root, now + 7) > 0)
        assertFalse(File(dir, "pending-${now - 8 * day}.json").exists())
    }

    @Test
    fun `discard removes local reports but leaves preference and unrelated files`() {
        val dir = CrashStore.dir(tmp.root).apply { mkdirs() }
        File(dir, "notes.txt").writeText("keep")
        write(now)
        assertTrue(CrashStore.writeRetention(tmp.root, CrashRetention.DISCARD))
        CrashStore.deleteAll(tmp.root)
        assertEquals(emptyList<String>(), names())
        assertTrue(File(dir, "notes.txt").exists())
        assertEquals(CrashRetention.DISCARD, CrashStore.readRetention(tmp.root))
    }

    @Test
    fun `housekeeping of missing folder is safe`() {
        assertEquals(0, CrashStore.prune(tmp.root, now))
        CrashStore.deleteAll(tmp.root)
    }
}
