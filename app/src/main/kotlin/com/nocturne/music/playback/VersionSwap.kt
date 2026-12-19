package com.nocturne.music.playback

import androidx.media3.common.MediaItem
import com.nocturne.engine.model.Counterpart
import com.nocturne.engine.model.SearchFilter
import com.nocturne.engine.model.TimeSegment
import com.nocturne.engine.model.Track
import com.nocturne.engine.spotify.TextMatch
import com.nocturne.engine.video.VideoMatch
import com.nocturne.music.AppGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/** The timing source used to switch between two cuts. */
enum class VersionSwapMapping { OFFICIAL, MATCHED_IDENTITY }

/** A resolved counterpart. The service should call [mapPosition] with its latest position at swap time. */
class VersionSwapTarget internal constructor(
    val sourceId: String,
    val target: Track,
    val mediaItem: MediaItem,
    val mappingMethod: VersionSwapMapping,
    private val positionMapper: (Long) -> Long,
    internal val reverse: VersionSwapTarget? = null,
) {
    fun mapPosition(currentMs: Long): Long = positionMapper(currentMs).coerceAtLeast(0L)
}

sealed interface VersionSwapLookup {
    data object Idle : VersionSwapLookup
    data object Resolving : VersionSwapLookup
    data class Found(val result: VersionSwapTarget) : VersionSwapLookup
    data object Missing : VersionSwapLookup
}

/** Resolves only the corresponding audio-only/music-video cut of a song. */
object VersionSwap {
    private val lock = Any()
    private val pairs = HashMap<String, VersionSwapTarget>()
    private val inflight = HashMap<String, Deferred<VersionSwapTarget?>>()
    private val lookupState = MutableStateFlow<Map<String, VersionSwapLookup>>(emptyMap())

    /** Observable per-source status for Compose: idle, resolving, found, or missing. */
    val lookups: StateFlow<Map<String, VersionSwapLookup>> = lookupState.asStateFlow()

    fun lookup(videoId: String): VersionSwapLookup = lookupState.value[videoId] ?: VersionSwapLookup.Idle

    /** Resolve the counterpart, retaining YouTube Music's official time map when available. */
    suspend fun resolve(graph: AppGraph, item: MediaItem): VersionSwapTarget? {
        if (item.isLocal || item.isEpisode || item.mediaId.isBlank()) return null
        synchronized(lock) {
            pairs[item.mediaId]?.let { cached ->
                setLookup(item.mediaId, VersionSwapLookup.Found(cached))
                return cached
            }
            setLookup(item.mediaId, VersionSwapLookup.Resolving)
        }

        val job = synchronized(lock) {
            inflight[item.mediaId] ?: graph.scope.async(Dispatchers.IO) {
                try {
                    resolveUncached(graph, item)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }.also { created ->
                inflight[item.mediaId] = created
                created.invokeOnCompletion { cause ->
                    synchronized(lock) {
                        if (inflight[item.mediaId] === created) inflight.remove(item.mediaId)
                        if (cause is CancellationException && lookup(item.mediaId) == VersionSwapLookup.Resolving) {
                            setLookup(item.mediaId, VersionSwapLookup.Idle)
                        }
                    }
                }
            }
        }
        val result = job.await()
        synchronized(lock) {
            if (result == null) setLookup(item.mediaId, VersionSwapLookup.Missing)
            else {
                remember(result)
                setLookup(item.mediaId, VersionSwapLookup.Found(result))
            }
        }
        return result
    }

    /** Compatibility helper for callers that only need the track. */
    suspend fun counterpart(graph: AppGraph, item: MediaItem): Track? = resolve(graph, item)?.target

    private suspend fun resolveUncached(graph: AppGraph, item: MediaItem): VersionSwapTarget? {
        val yt = graph.youtube
        val source = item.asTrack() ?: return null
        if (source.videoId != item.mediaId) return null

        if (yt.signedIn) {
            val official = try {
                withTimeoutOrNull(5_000) { yt.counterpart(item.mediaId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (official != null && isOppositePair(item, official.track)) {
                return officialResult(item, official)
            }
        }

        val query = "${source.title} ${source.artists.firstOrNull()?.name.orEmpty()}".trim()
        val page = try {
            withTimeoutOrNull(8_000) {
                withContext(Dispatchers.IO) {
                    yt.search(query, if (item.isVideoSong) SearchFilter.SONGS else SearchFilter.VIDEOS)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return null

        val candidates = buildList {
            page.shelves.flatMap { it.items }.filterIsInstance<Track>().forEach(::add)
            (page.top as? Track)?.let(::add)
        }
        val target =
            candidates.asSequence()
                .filter { isOppositePair(item, it) }
                .mapNotNull { candidate -> VersionMatch.lengthDiff(source, candidate)?.let { candidate to it } }
                .filter { (candidate, _) -> VersionMatch.sameRecording(source, candidate) }
                .distinctBy { it.first.videoId }
                .minByOrNull { abs(it.second) }
                ?: return null
        val cut = target.first
        val leadMs = VersionMatch.leadMs(target.second)
        // a music video that carries an intro: the song starts that much later in it, and swapping back skips it
        val forward: (Long) -> Long = if (leadMs == 0L) ({ ms -> ms }) else ({ ms -> ms + leadMs })
        val backward: (Long) -> Long = if (leadMs == 0L) ({ ms -> ms }) else ({ ms -> ms - leadMs })
        val targetItem = cut.toMediaItem()
        return VersionSwapTarget(item.mediaId, cut, targetItem, VersionSwapMapping.MATCHED_IDENTITY, forward,
            VersionSwapTarget(cut.videoId, source, item, VersionSwapMapping.MATCHED_IDENTITY, backward))
    }

    private fun isOppositePair(source: MediaItem, target: Track): Boolean =
        target.videoId.isNotBlank() && target.videoId != source.mediaId && target.isVideo != source.isVideoSong && !target.isEpisode

    private fun officialResult(source: MediaItem, pair: Counterpart): VersionSwapTarget {
        val original = pair.segments
        val reverseSegments = original.map { TimeSegment(it.counterpartStartMs, it.primaryStartMs, it.durationMs) }
            .sortedBy { it.primaryStartMs }
        val reverseMap: (Long) -> Long = { ms -> mapSegments(reverseSegments, ms) }
        val result = VersionSwapTarget(source.mediaId, pair.track, pair.track.toMediaItem(), VersionSwapMapping.OFFICIAL, pair::counterpartTimeMs)
        val reverse = VersionSwapTarget(pair.track.videoId, source.asTrack()!!, source, VersionSwapMapping.OFFICIAL, reverseMap)
        return VersionSwapTarget(result.sourceId, result.target, result.mediaItem, result.mappingMethod, result::mapPosition, reverse)
    }

    private fun mapSegments(segments: List<TimeSegment>, positionMs: Long): Long {
        if (segments.isEmpty()) return positionMs.coerceAtLeast(0L)
        val segment = segments.firstOrNull { positionMs >= it.primaryStartMs && positionMs < it.primaryStartMs + it.durationMs }
            ?: if (positionMs < segments.first().primaryStartMs) segments.first() else segments.last()
        return (segment.counterpartStartMs + (positionMs - segment.primaryStartMs)).coerceAtLeast(0L)
    }

    private fun remember(result: VersionSwapTarget) {
        pairs[result.sourceId] = result
        result.reverse?.let { pairs[it.sourceId] = it }
    }

    private fun setLookup(id: String, state: VersionSwapLookup) {
        lookupState.value = lookupState.value + (id to state)
    }
}

/**
 * Matching one cut of a song to the other (its music video, or the audio of a music video). YouTube Music's own pairing
 * is only sent to signed-in accounts, so this is the path every signed-out user gets: the two cuts may differ in
 * length, which the old rule capped at four seconds (music videos almost never are), and the song then sits a few
 * seconds into the longer cut.
 */
internal object VersionMatch {
    /** From this difference on, the extra length of the longer cut is taken for an intro (as [VideoMatch] does). */
    private const val LEAD_FROM_S = 16

    /** Candidate minus source, in seconds, when the two cuts may be each other's counterpart; null when they may not. */
    fun lengthDiff(source: Track, candidate: Track): Int? {
        val a = source.durationSec?.takeIf { it > 0 } ?: return null
        val b = candidate.durationSec?.takeIf { it > 0 } ?: return null
        val diff = b - a
        // the music video of an audio track may carry an intro and a longer outro; the audio of a video is the reverse
        val longerBy = if (source.isVideo) VideoMatch.MAX_VIDEO_SHORTER else VideoMatch.MAX_VIDEO_LONGER
        val shorterBy = if (source.isVideo) VideoMatch.MAX_VIDEO_LONGER else VideoMatch.MAX_VIDEO_SHORTER
        if (diff > longerBy || diff < -shorterBy) return null
        return diff
    }

    /** Where the song starts in the longer cut: [diff] seconds in when that cut carries an intro, else at the same time. */
    fun leadMs(diff: Int): Long = if (abs(diff) >= LEAD_FROM_S) diff * 1000L else 0L

    /** The same recording: the same cleaned title and version words, by the same artist. */
    fun sameRecording(source: Track, candidate: Track): Boolean {
        if (source.artists.isEmpty() || candidate.artists.isEmpty()) return false
        val sourceArtists = source.artists.map { it.name.removeSuffix(" - Topic") }
        val candidateArtists = candidate.artists.map { it.name.removeSuffix(" - Topic") }
        val sourceParts = TextMatch.parts(source.title, sourceArtists)
        val candidateParts = TextMatch.parts(candidate.title, sourceArtists + candidateArtists)
        if (sourceParts.core.isEmpty() || sourceParts.core != candidateParts.core) return false
        if (VideoMatch.versionWords(source.title, sourceArtists) != VideoMatch.versionWords(candidate.title, sourceArtists + candidateArtists)) return false
        val ids = source.artists.mapNotNull { it.id }.toSet()
        val sharedArtistId = candidate.artists.any { it.id != null && it.id in ids }
        return sharedArtistId || TextMatch.sameArtist(sourceArtists, candidateArtists)
    }
}
