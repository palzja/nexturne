package com.nocturne.music.ui.player

import androidx.media3.common.MediaItem
import com.nocturne.music.AppGraph
import com.nocturne.music.core.db.SongEntity
import com.nocturne.music.feature.library.SongRepo
import com.nocturne.music.feature.library.chunked
import com.nocturne.music.playback.EXTRA_ORIGIN
import com.nocturne.music.playback.QueueController
import com.nocturne.music.playback.isLocal
import com.nocturne.music.playback.toSongEntity
import com.nocturne.music.playback.toTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The queue's own songs, as "save the queue as a playlist" takes them: the rows of the list the queue was started from
 * plus the songs the user added by hand, in the order the queue list shows, each song once.
 *
 * [QueueController] tags every queue row with its origin: [QueueController.ORIGIN_LIST] for the list the queue was
 * started from (`setQueue`, `fillShuffledPlaylist`, the next pages of a playlist), [QueueController.ORIGIN_ADDED] for a
 * song the user put in by hand ("Play next", "Add to queue"), and [QueueController.ORIGIN_AUTO] for a song the app
 * appended on its own (a radio, autoplay, the endless extension). Only [QueueController.ORIGIN_AUTO] rows are left out,
 * so a queue whose radio already started still saves what the user picked, in place and in order - a hand-added song
 * that sits after the autoplay tail is part of the playlist, not part of the tail.
 *
 * A queue restored from an older build has rows with only the two old values, or none: its "added" rows may as well be
 * the old radio tail as a hand-add, so the older rule stands - the save ends at the last row that is not "added" - and
 * such a queue saves exactly what it saved before, never more. A row without any origin counts as the list.
 *
 * [playOrder] is the queue's play order, so the playlist follows the list as the sheet shows it (shuffled when shuffle
 * is on). A song that appears twice keeps its first place.
 */
internal fun queuePlaylistSongs(queue: List<MediaItem>, playOrder: List<Int>): List<MediaItem> {
    if (queue.isEmpty()) return emptyList()
    val keep =
        if (queue.any { originOf(it) == QueueController.ORIGIN_AUTO }) {
            // this queue knows which rows the app appended itself: every other row is the user's, wherever it sits
            queue.indices.filterTo(HashSet<Int>(queue.size)) { originOf(queue[it]) != QueueController.ORIGIN_AUTO }
        } else {
            // an older queue (or one whose tail has not started): the save ends at the last row that is not "added"
            val end = queue.indexOfLast { originOf(it) != QueueController.ORIGIN_ADDED }
            if (end < 0) return emptyList()
            (0..end).toHashSet()
        }
    val order = if (playOrder.size == queue.size && playOrder.toSet().size == queue.size) playOrder else queue.indices.toList()
    return order.filter { it in keep }.map { queue[it] }.distinctBy { it.mediaId }
}

private fun originOf(item: MediaItem): String? = item.mediaMetadata.extras?.getString(EXTRA_ORIGIN)

/**
 * The stored rows of [items] in their order. Playlists are written from stored songs only and their screens read the
 * rows with a join on `song`, so a song that is not stored yet would silently disappear from the new playlist. Online
 * songs are stored from the queue item (an existing row keeps the user's own data); phone songs and downloads keep the
 * row the library already has, and a phone song the library does not know yet is stored with the file of the queue item.
 */
internal suspend fun queuePlaylistRows(graph: AppGraph, items: List<MediaItem>): List<SongEntity> =
    withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext emptyList()
        val known = chunked(items.map { it.mediaId }.distinct()) { graph.db.songs().getMany(it) }.associateBy { it.id }
        val unseen = items.filter { !it.isLocal && it.mediaId !in known }
        val stored = if (unseen.isEmpty()) emptyMap<String, SongEntity>() else SongRepo.store(graph, unseen.map { it.toTrack() }).associateBy { it.id }
        val rows = items.map { item -> known[item.mediaId] ?: stored[item.mediaId] ?: item.toSongEntity() }
        val fresh = rows.filter { it.id !in known && it.id !in stored }
        if (fresh.isNotEmpty()) graph.db.songs().upsertAll(fresh)
        rows
    }
