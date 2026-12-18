package com.nocturne.music.playback

import com.nocturne.music.AppGraph
import com.nocturne.music.core.settings.Pref
import com.nocturne.music.feature.downloads.SongCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * The player menu's "Revert to original" and "Upgrade quality" rows.
 *
 * Revert records the playing song in [PinnedOriginal] and asks the player to prepare it again from
 * a fresh address; upgrade drops the record and asks for the best stream the available YouTube
 * clients expose. Neither operation selects a different provider or makes YouTube audio lossless.
 *
 * What is real today:
 * - the pin is stored in the settings store and survives restarts, and [StreamUrlCache] skips the
 *   alternative-upload search for a pinned song;
 * - [Upgraded] songs make [StreamUrlCache] take the best stream whatever the network setting says;
 * - both actions re-resolve the playing stream after invalidating the cached address and in-flight lookup.
 *
 * Ceiling:
 * - the player cache and downloaded-file selection are controlled by the service/data-source path;
 *   callers must bypass them for a forced upgrade. Existing downloaded files are never deleted here.
 */
object QualityUpgrade {

    /**
     * Songs the listener wants kept on YouTube's own upload, stored as a set (key permanent). No
     * cap: one entry per song reverted by hand.
     */
    val PinnedOriginal: Pref<Set<String>> = Pref.stringSet("playback_pinned_original", emptySet())

    /** Songs asked to play at the best available quality, whatever the network setting says (key permanent). */
    val Upgraded: Pref<Set<String>> = Pref.stringSet("playback_upgraded_quality", emptySet())

    /** Whether [videoId] is pinned to YouTube's own upload. */
    fun isPinned(graph: AppGraph, videoId: String?): Boolean = videoId != null && videoId in graph.prefs.now(PinnedOriginal)

    /** Revert is meaningful only after an explicit upgrade or when another official upload is playing. */
    fun canRevert(graph: AppGraph, player: PlayerConnection): Boolean {
        val id = player.current?.mediaId ?: return false
        if (id.startsWith(LOCAL_PREFIX) || isPinned(graph, id)) return false
        return id in graph.prefs.now(Upgraded) || PlaybackHub.streamInfo(id)?.alternativeOf != null
    }

    /** Pins the playing song to YouTube's own upload and re-prepares it. Call on the main thread. */
    suspend fun revertToOriginal(graph: AppGraph, player: PlayerConnection) {
        val id = player.current?.mediaId ?: return
        if (id.startsWith(LOCAL_PREFIX)) return
        pin(graph, id)
        setUpgraded(graph, id, false)
        withContext(Dispatchers.IO) { SongCache.removeSong(graph.app, id) }
        graph.streams.forget(id)
        dropInfo(id)
        player.reload()
    }

    /**
     * Unpins the playing song and asks for its highest-bitrate eligible stream. Returns true when
     * the resolved stream is the best offered by its selected YouTube client, false when lookup
     * failed or the client did not offer that stream. This is not a provider-level upgrade or a
     * lossless stream. Call from a coroutine that may outlive the menu (lookup can take up to 20 s).
     */
    suspend fun upgradeQuality(graph: AppGraph, player: PlayerConnection): Boolean {
        val id = player.current?.mediaId ?: return false
        if (id.startsWith(LOCAL_PREFIX)) return false
        unpin(graph, id)
        setUpgraded(graph, id, true)
        // Drop only the app's resumable stream cache. A finished user download remains intact and is bypassed
        // for playback while this per-song override is active.
        withContext(Dispatchers.IO) { SongCache.removeSong(graph.app, id) }
        // Invalidate immediately so neither the menu coroutine nor reload can reuse an old lookup.
        graph.streams.forget(id)
        dropInfo(id)
        player.reload()
        withContext(Dispatchers.IO) { runCatching { graph.streams.get(id) } }.getOrNull() ?: return false
        return PlaybackHub.streamInfo(id)?.best == true
    }

    private suspend fun pin(graph: AppGraph, id: String) {
        val pins = graph.prefs.now(PinnedOriginal)
        if (id !in pins) graph.prefs.set(PinnedOriginal, pins + id)
        graph.prefs.flow(PinnedOriginal).first { id in it }
    }

    private suspend fun unpin(graph: AppGraph, id: String) {
        val pins = graph.prefs.now(PinnedOriginal)
        if (id in pins) graph.prefs.set(PinnedOriginal, pins - id)
        graph.prefs.flow(PinnedOriginal).first { id !in it }
    }

    private suspend fun setUpgraded(graph: AppGraph, id: String, on: Boolean) {
        val ids = graph.prefs.now(Upgraded)
        if (on && id !in ids) graph.prefs.set(Upgraded, ids + id)
        if (!on && id in ids) graph.prefs.set(Upgraded, ids - id)
        graph.prefs.flow(Upgraded).first { (id in it) == on }
    }

    /** The old stream's description belongs to the address that was just dropped. */
    private fun dropInfo(id: String) {
        if (PlaybackHub.streamInfoMap.remove(id) != null) PlaybackHub.streamInfoVersion.value++
    }
}
