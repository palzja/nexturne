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
 * The queue's own songs, as "save the queue as a playlist" takes them: the rows of the list the queue was started from,
 * in the order the queue list shows, each song once.
 *
 * The autoplay and radio tail is left out. [QueueController] appends those rows after the list with
 * [QueueController.ORIGIN_ADDED] (QueueController.kt: `startRadioAfterCurrent`, `loadMore`, `appendFiltered`), while the
 * list the user started keeps [QueueController.ORIGIN_LIST] (`setQueue`). The last row that is not "added" is therefore
 * the end of what the user queued; a row without any origin (a queue restored from an older build) counts as the list.
 * A song that appears twice in that part keeps its first place; [playOrder] is the queue's play order, so the playlist
 * follows the list as the sheet shows it (shuffled when shuffle is on).
 */
internal fun queuePlaylistSongs(queue: List<MediaItem>, playOrder: List<Int>): List<MediaItem> {
    if (queue.isEmpty()) return emptyList()
    // the queue holds nothing but rows the player added by itself (an autoplay-only queue): there is nothing to save
    val end = queue.indexOfLast { originOf(it) != QueueController.ORIGIN_ADDED }
    if (end < 0) return emptyList()
    val order = if (playOrder.size == queue.size && playOrder.toSet().size == queue.size) playOrder else queue.indices.toList()
    return order.filter { it in 0..end }.map { queue[it] }.distinctBy { it.mediaId }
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
