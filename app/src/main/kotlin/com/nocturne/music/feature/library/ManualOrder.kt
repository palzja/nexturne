package com.nocturne.music.feature.library

import com.nocturne.music.core.db.SongEntity
import com.nocturne.music.core.settings.Pref
import com.nocturne.music.core.settings.Prefs

/**
 * A hand-written order for one song list ("liked", "downloaded"), kept in the settings store instead of a new Room
 * table.
 *
 * Why not a table: `NocturneDatabase` is version 1 with `fallbackToDestructiveMigration(dropAllTables = true)`, so a
 * schema change without a migration that can be verified on a phone would wipe the whole library the first time the
 * app opens after an update. An order is not worth that risk, and the settings store already survives restarts and
 * backups. The price is that ids of deleted songs can linger in the string; they are pruned whenever the order is
 * applied to a real list, so a stale id can never show up on screen.
 *
 * Ids are video ids and `local:<mediaId>`, neither of which contains a comma, so the order is stored as one
 * comma-separated string per list.
 */
internal object ManualOrder {
    /** One key per list; the values are comma-separated song ids, first id = first row. */
    private val Liked = Pref.string("order_liked", "")

    private val Downloaded = Pref.string("order_downloaded", "")

    private fun pref(list: String) = if (list == "downloaded") Downloaded else Liked

    /** The stored order, in the order it was saved; empty when the user never reordered that list. */
    fun of(prefs: Prefs, list: String): List<String> =
        prefs.now(pref(list)).split(',').map { it.trim() }.filter { it.isNotEmpty() }

    suspend fun save(prefs: Prefs, list: String, ids: List<String>) {
        prefs.set(pref(list), ids.joinToString(","))
    }

    /**
     * Moves [id] to position [to] (0-based) and stores the result. [current] is the order on screen right now, which is
     * the starting point when the user reorders for the first time; every song in [current] keeps a place, so a first
     * move never scatters the list.
     */
    suspend fun move(prefs: Prefs, list: String, current: List<String>, id: String, to: Int): List<String> {
        if (id !in current) return current
        val next = current.toMutableList()
        next.remove(id)
        next.add(to.coerceIn(0, next.size), id)
        save(prefs, list, next)
        return next
    }

    /**
     * [songs] in the stored order: songs named in [order] first, in that order, then everything the order does not
     * mention in the order it arrived (a song added after the last drag belongs at the end, not in the middle).
     */
    fun apply(order: List<String>, songs: List<SongEntity>): List<SongEntity> {
        if (order.isEmpty() || songs.isEmpty()) return songs
        val place = HashMap<String, Int>(order.size)
        order.forEachIndexed { i, id -> place[id] = i }
        val known = ArrayList<SongEntity>(songs.size)
        val rest = ArrayList<SongEntity>()
        for (s in songs) if (place.containsKey(s.id)) known.add(s) else rest.add(s)
        known.sortBy { place[it.id] ?: Int.MAX_VALUE }
        return known + rest
    }

    /** Ids of [songs] in the order they are shown, which is what a drag or a "move to" acts on. */
    fun idsOf(songs: List<SongEntity>): List<String> = songs.map { it.id }
}
