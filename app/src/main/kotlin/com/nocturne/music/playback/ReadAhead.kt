package com.nocturne.music.playback

import com.nocturne.music.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Warms the next queue item before it is needed, so the gap between two songs is the decoder's and not the
 * extractor's.
 *
 * It only fills [StreamUrlCache]: no player is touched, no volume is written (the crossfade keeps its claim on
 * `ExoPlayer.volume`), nothing is prepared and the crossfader is not armed. Every failure is swallowed on purpose -
 * if the warm-up fails, the normal load path asks for the same entry again and reports the error the way it always
 * did, with the retry and the "sorry, next" behaviour that already exists.
 */
internal class ReadAhead(private val graph: AppGraph, private val scope: CoroutineScope) {
    private var job: Job? = null

    /** The id the current job was started for, so a repeated call for the same next item does not cancel and redo it. */
    private var armedFor: String? = null

    /**
     * Called on every media item transition with the item now playing and the one after it. Null means the queue has
     * no next item (the end of a list), which also drops the previous warm-up.
     */
    fun onCurrent(currentId: String?, nextId: String?) {
        if (nextId == null || nextId == currentId) {
            stop()
            return
        }
        if (armedFor == nextId) return
        armedFor = nextId
        job?.cancel()
        // an entry that is already resolved (or being resolved) needs no second request; peek is free and
        // isResolving only reads a map
        if (graph.streams.peek(nextId) != null || graph.streams.isResolving(nextId)) return
        job = scope.launch { runCatching { graph.streams.get(nextId) } }
    }

    /** Drops the warm-up: the player is going away or the queue changed under it. */
    fun stop() {
        job?.cancel()
        job = null
        armedFor = null
    }
}
