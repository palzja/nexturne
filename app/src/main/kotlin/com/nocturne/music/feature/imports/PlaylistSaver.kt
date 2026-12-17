package com.nocturne.music.feature.imports

import com.nocturne.music.AppGraph
import com.nocturne.music.core.db.SongEntity
import com.nocturne.music.feature.playlists.PlaylistRepo
import com.nocturne.engine.model.Track
import com.nocturne.engine.model.pick
import com.nocturne.engine.model.sized

/** Creates normal local playlists from imported or Spotify songs. */
object PlaylistSaver {
    /**
     * Saves [tracks] (duplicates dropped, order kept) as a new local playlist and returns its id ("local:<uuid>").
     * Songs the app already knows keep their state (likes, plays); [PlaylistRepo.create] puts playlist songs in the
     * library like every other playlist.
     */
    suspend fun save(graph: AppGraph, title: String, coverUrl: String?, tracks: List<Track>, importedFrom: String): String {
        val songs = tracks.distinctBy { it.videoId }.map { it.toSongEntity() }
        // song rows first (existing ones untouched), then the playlist the way the Library makes every playlist
        graph.db.sync().insertSongs(songs)
        return PlaylistRepo.create(graph, title, sync = false, songs = songs, importedFrom = importedFrom, thumbnailUrl = coverUrl).id
    }

    fun Track.toSongEntity(): SongEntity =
        SongEntity(
            id = videoId,
            title = title,
            artistNames = artistNames,
            artistIds = artists.mapNotNull { it.id }.joinToString(","),
            albumId = album?.id,
            albumTitle = album?.title,
            durationSec = durationSec,
            thumbnailUrl = thumbnails.pick(300)?.sized(544),
            explicit = explicit,
            isVideo = isVideo,
        )
}
