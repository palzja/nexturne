package com.nocturne.music.playback

import com.nocturne.music.core.db.FormatEntity
import com.nocturne.music.core.settings.Prefs
import com.nocturne.music.feature.playback.PlaybackPrefs
import com.nocturne.music.feature.playback.QualityPick
import com.nocturne.music.feature.playback.StreamQuality
import com.nocturne.music.feature.sound.SoundEngine
import com.nocturne.engine.YouTubeMusic
import com.nocturne.engine.model.AudioFormat
import com.nocturne.engine.model.SearchFilter
import com.nocturne.engine.model.StreamSet
import com.nocturne.engine.model.Track
import com.nocturne.engine.model.Unplayable
import com.nocturne.engine.net.BrowserAgents
import com.nocturne.engine.net.Clients
import com.nocturne.engine.stream.StreamResolver
import com.nocturne.music.playback.jiosaavn.JioSaavn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

/** The player waited 20 s for a stream address (the lookup itself goes on). */
class SlowStreamException(val videoId: String) : IOException("waiting for the stream of $videoId took too long")

/** No client gave playable audio for the song, and no other official upload was found. */
class NoStreamException(val videoId: String, val reason: String, val ageRestricted: Boolean) : IOException("$videoId: $reason")

/**
 * Stream addresses per song (FEATURES 14.15): at most 500, valid until the address expires (5 min when unknown).
 *
 * - The player waits up to 20 s for an address, then reports a slow network; the lookup itself continues up to 90 s
 *   and a retry joins it; a failed lookup is kept 30 s; lookups for songs that are neither current nor next are
 *   cancelled ([retainOnly]).
 * - Clients are asked in the engine's order (limited to 25 s); a client whose address was refused is left out for
 *   5 min. Each new address of a file over about 1.1 MB is first checked by asking for its last byte; a refusal moves
 *   on to the next client before anything plays.
 * - Last resort: another official upload of the same song (strict match); the song keeps its own title and place.
 */
class StreamUrlCache(private val youtube: YouTubeMusic, private val http: OkHttpClient, private val prefs: Prefs, private val db: () -> com.nocturne.music.core.db.NocturneDatabase) {
    class Entry(
        val format: AudioFormat,
        val userAgent: String,
        val expiresAtMs: Long,
        val loudnessDb: Double?,
        val client: String,
        /** Video id of the other official upload that is really played, if any. */
        val alternativeId: String? = null,
    )

    /** What the player knows about a queue item, for the alternative-upload search. */
    class SongMeta(val title: String, val artists: List<String>, val durationSec: Int?)

    private val entries = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > 500
    }
    private class Lookup(val job: Deferred<Entry>, val startedAt: Long) {
        @Volatile var finishedAt = 0L
    }
    private val lookups = ConcurrentHashMap<String, Lookup>()
    private val excluded = ConcurrentHashMap<String, Long>()
    private val meta = ConcurrentHashMap<String, SongMeta>()
    /** Songs JioSaavn did not hold (or failed to answer for), until when. */
    private val saavnMiss = ConcurrentHashMap<String, Long>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val probeClient: OkHttpClient by lazy {
        http.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS).callTimeout(4, TimeUnit.SECONDS).build()
    }

    init {
        JioSaavn.init(http)
    }

    fun describe(videoId: String, title: String, artists: List<String>, durationSec: Int?) {
        if (meta.size > 2000) meta.clear()
        meta[videoId] = SongMeta(title, artists, durationSec)
    }

    /** A still valid address, without asking YouTube. */
    fun peek(videoId: String): Entry? {
        val now = System.currentTimeMillis()
        return synchronized(entries) { entries[videoId] }?.takeIf { it.expiresAtMs - now > 60_000 }
    }

    fun isResolving(videoId: String): Boolean = lookups[videoId]?.let { it.job.isActive } == true

    /** The address of [videoId]; waits at most 20 s (then [SlowStreamException]), the lookup itself up to 90 s. */
    suspend fun get(videoId: String): Entry {
        peek(videoId)?.let { return it }
        val now = System.currentTimeMillis()
        var lookup = lookups[videoId]
        if (lookup != null && !lookup.job.isActive) {
            // a failed lookup is kept 30 s (a retry within that time gets the same answer at once)
            @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
            val failed = !lookup.job.isCancelled && lookup.job.getCompletionExceptionOrNull() != null
            if (!failed || now - lookup.finishedAt > 30_000) {
                lookups.remove(videoId, lookup)
                lookup = null
            }
        }
        if (lookup == null) {
            lateinit var fresh: Lookup
            val job =
                scope.async(start = CoroutineStart.LAZY) {
                    try {
                        withTimeout(90_000) { lookup(videoId) { lookups[videoId] === fresh } }
                    } catch (e: TimeoutCancellationException) {
                        throw NoStreamException(videoId, "the lookup took longer than 90 s", false)
                    }
                }
            fresh = Lookup(job, now)
            job.invokeOnCompletion { fresh.finishedAt = System.currentTimeMillis() }
            lookup = synchronized(lookups) {
                val existing = lookups.putIfAbsent(videoId, fresh)
                if (existing == null) {
                    job.start()
                    fresh
                } else {
                    existing
                }
            }
            if (lookup !== fresh) job.cancel()
        }
        val l = lookup
        val result =
            try {
                withTimeoutOrNull(20_000) { l.job.await() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                if (!currentCoroutineContext().isActive) throw e
                throw IOException("the stream lookup for $videoId was cancelled")
            }
        return result ?: throw SlowStreamException(videoId)
    }

    /** Drops the address and cancels its active lookup, so the next try resolves again; [client] is left out for 5 min. */
    fun forget(videoId: String, excludeClient: Boolean = false) {
        val (e, lookup) = synchronized(lookups) {
            val removedEntry = synchronized(entries) { entries.remove(videoId) }
            removedEntry to lookups.remove(videoId)
        }
        lookup?.job?.cancel()
        if (excludeClient && e != null) {
            excluded[e.client] = System.currentTimeMillis() + 5 * 60_000
        }
    }

    /**
     * Quality or data saver changed: every stored address is for the old choice. [keep] (the song playing) keeps its
     * address, so its next byte ranges stay in the same format; it changes with the next song.
     */
    fun forgetAll(keep: String? = null) {
        val cancelled = synchronized(lookups) {
            synchronized(entries) { entries.keys.removeIf { it != keep } }
            lookups.entries.filter { it.key != keep }.mapNotNull { (id, lookup) ->
                if (lookups.remove(id, lookup)) lookup.job else null
            }
        }
        cancelled.forEach { it.cancel() }
    }

    /** Cancels lookups for songs that are neither current nor next. */
    fun retainOnly(ids: Set<String>) {
        val cancelled = synchronized(lookups) {
            lookups.entries.filter { it.key !in ids && it.value.job.isActive }.mapNotNull { (id, lookup) ->
                if (lookups.remove(id, lookup)) lookup.job else null
            }
        }
        cancelled.forEach { it.cancel() }
    }
    private suspend fun lookup(videoId: String, stillCurrent: () -> Boolean): Entry {
        val all = Clients.PLAYBACK_ORDER
        val tried = HashSet<String>()
        var lastReason = "no client gave audio"
        var ageRestricted = false
        // the 320 kbps catalogue first when asked for: a miss falls through to YouTube, never blocks it
        jiosaavn(videoId, stillCurrent)?.let { return it }
        // the web-client mint next: on the networks that refuse the Apple clients (403) it is the reliable address
        InnerTubeXStreams.resolve(videoId)?.let { set ->
            val format = choose(set, videoId)
            if (format != null && endByteAnswers(format)) return store(videoId, set, format, null, stillCurrent)
            format?.let { InnerTubeXStreams.onRefused(it.url) }
        }
        // first pass: clients not excluded; then everything left
        for (round in 0..1) {
            val now = System.currentTimeMillis()
            val order = all.filter { it.clientName !in tried && (round == 1 || (excluded[it.clientName] ?: 0) < now) }
            if (order.isEmpty()) continue
            val set: StreamSet =
                try {
                    withTimeout(25_000) { StreamResolver(youtube.innerTube, order).resolve(videoId) }
                } catch (e: Unplayable) {
                    lastReason = e.reason
                    if (looksAgeRestricted(e.reason)) ageRestricted = true
                    tried += order.map { it.clientName }
                    continue
                } catch (e: TimeoutCancellationException) {
                    lastReason = "clients did not answer in 25 s"
                    tried += order.map { it.clientName }
                    continue
                }
            val format = choose(set, videoId) ?: run {
                tried += set.clientName
                null
            } ?: continue
            if (!endByteAnswers(format)) {
                excluded[set.clientName] = System.currentTimeMillis() + 5 * 60_000
                tried += set.clientName
                lastReason = "${set.clientName}: last byte refused"
                continue
            }
            return store(videoId, set, format, null, stillCurrent)
        }
        alternative(videoId, stillCurrent)?.let { return it }
        throw NoStreamException(videoId, lastReason, ageRestricted)
    }

    /**
     * JioSaavn's 320 kbps stream when the setting is on and the quality in force is High; null falls through to
     * YouTube. Downloads and other uploads are not substituted (shortcut: downloads stay on YouTube; upgrade if the
     * download quality row should use JioSaavn too).
     */
    private suspend fun jiosaavn(videoId: String, stillCurrent: () -> Boolean): Entry? {
        if (!prefs.now(PlaybackPrefs.HighSource) || effectiveQuality() != StreamQuality.HIGH) return null
        if (videoId in prefs.now(QualityUpgrade.PinnedOriginal)) return null
        if ((saavnMiss[videoId] ?: 0) > System.currentTimeMillis()) return null
        val m = meta[videoId] ?: return null
        val format = JioSaavn.find(m.title, m.artists, m.durationSec)
        if (format == null || format.bitrate <= 0) {
            // remember the miss so the next play of the song does not wait on the lookup again
            saavnMiss[videoId] = System.currentTimeMillis() + 30 * 60_000
            return null
        }
        val set =
            StreamSet(
                videoId = videoId,
                formats = listOf(format),
                expiresAt = System.currentTimeMillis() / 1000 + 30 * 60,
                loudnessDb = null,
                durationSec = m.durationSec,
                title = m.title,
                author = m.artists.firstOrNull(),
                clientName = "jiosaavn",
                userAgent = BrowserAgents.chrome140,
            )
        return store(videoId, set, format, null, stillCurrent)
    }

    private fun store(videoId: String, set: StreamSet, format: AudioFormat, alternativeId: String?, stillCurrent: () -> Boolean): Entry {
        val expires = set.expiresAt?.times(1000) ?: (System.currentTimeMillis() + 5 * 60_000)
        val entry = Entry(format, set.userAgent, expires, set.loudnessDb, set.clientName, alternativeId)
        val best = QualityPick.pick(set.formats, StreamQuality.HIGH)?.itag?.let { it == format.itag }
        synchronized(lookups) {
            if (!stillCurrent()) throw CancellationException("stream lookup for $videoId was invalidated")
            synchronized(entries) { entries[videoId] = entry }
            // Keep metadata atomic with cache insertion, so forget cannot be followed by stale stream details.
            PlaybackHub.streamInfoMap[videoId] =
                StreamInfo(
                    format.itag, format.mimeType, format.bitrate, format.sampleRate, format.contentLength, set.clientName, set.loudnessDb, alternativeId,
                    setting = settingInForce(), best = best,
                )
            PlaybackHub.streamInfoVersion.value++
        }
        SoundEngine.rememberLoudness(videoId, set.loudnessDb)
        // the quality sheet: which setting chose this stream and whether it is the best one the song has here
        scope.launch {
            runCatching {
                db().formats().upsert(
                    FormatEntity(videoId, format.itag, format.mimeType, format.bitrate, format.sampleRate, format.contentLength, set.loudnessDb),
                )
            }
        }
        return entry
    }

    /** The streaming quality in force on the current network (Wi-Fi or mobile data, data saver = Hemat). */
    fun effectiveQuality(): StreamQuality =
        QualityPick.effective(
            prefs.now(PlaybackPrefs.QualityWifi),
            prefs.now(PlaybackPrefs.QualityMobile),
            prefs.now(PlaybackPrefs.DataSaver),
            prefs.now(PlaybackPrefs.DataSaverMobileOnly),
            NetworkWatch.metered,
        )

    /** The streaming setting in force: the network's row ("Kualitas di Wi-Fi" / "di data seluler"), its value, data saver. */
    fun settingInForce(): QualitySetting =
        QualityText.settingInForce(
            prefs.now(PlaybackPrefs.QualityWifi),
            prefs.now(PlaybackPrefs.QualityMobile),
            prefs.now(PlaybackPrefs.DataSaver),
            prefs.now(PlaybackPrefs.DataSaverMobileOnly),
            NetworkWatch.metered,
        )

    /**
     * Picks the format for the quality of the current network: Opus first, then bitrate. A song the
     * listener upgraded ([QualityUpgrade.Upgraded]) always takes the best stream.
     */
    private fun choose(set: StreamSet, videoId: String): AudioFormat? {
        val configured = effectiveQuality()
        val requested = if (videoId in prefs.now(QualityUpgrade.Upgraded) || configured == StreamQuality.HIGH) StreamQuality.HIGH else configured
        return QualityPick.pick(set.formats, requested)
    }

    /** The format a download uses: "Kualitas unduhan" ([PlaybackPrefs.QualityDownload]); data saver never lowers it. */
    fun downloadFormat(set: StreamSet): AudioFormat? = QualityPick.pick(set.formats, prefs.now(PlaybackPrefs.QualityDownload))

    /** Asks for the last byte of a file over about 1.1 MB (3 s connect/read, 4 s total). */
    private suspend fun endByteAnswers(format: AudioFormat): Boolean {
        val len = format.contentLength ?: return true
        if (len < 1_100_000) return true
        return withContext(Dispatchers.IO) {
            // a real browser agent, as the byte fetch also wears (ReChord's download recipe): the Apple clients'
            // agents are refused on some networks while a Chrome agent passes
            val req =
                Request.Builder().url(format.url)
                    .header("User-Agent", BrowserAgents.chrome140)
                    .header("Accept-Encoding", "identity")
                    .apply { format.headers.forEach { (k, v) -> header(k, v) } }
                    .header("Range", "bytes=${len - 1}-${len - 1}").get().build()
            try {
                probeClient.newCall(req).execute().use { it.code == 206 || it.code == 200 }
            } catch (e: IOException) {
                // a timeout or a network hiccup says nothing about the address; only a real refusal counts
                true
            }
        }
    }

    /**
     * Another official upload of the same song: an audio track or the artist's video with a different id whose title
     * contains the song title as whole words, with an artist name in the uploader or title, length within max(3 s, 2 %),
     * and no version words the original does not have. Closest length wins; audio tracks win ties.
     */
    private suspend fun alternative(videoId: String, stillCurrent: () -> Boolean): Entry? {
        // pinned to YouTube's own upload: never substitute another copy
        if (videoId in prefs.now(QualityUpgrade.PinnedOriginal)) return null
        val m = meta[videoId] ?: return null
        val duration = m.durationSec ?: return null
        val title = cleanTitle(m.title)
        if (title.isBlank()) return null
        val query = (m.title + " " + (m.artists.firstOrNull() ?: "")).trim()
        val found = ArrayList<Track>()
        for (filter in listOf(SearchFilter.SONGS, SearchFilter.VIDEOS)) {
            val page = withTimeoutOrNull(8_000) { runCatching { youtube.search(query, filter) }.getOrNull() } ?: continue
            page.shelves.flatMap { it.items }.filterIsInstance<Track>().forEach { found += it }
            page.top?.let { if (it is Track) found += it }
        }
        val originalWords = words(m.title)
        val artistsLower = m.artists.map { it.lowercase() }.filter { it.isNotBlank() }
        val tolerance = max(3.0, duration * 0.02)
        val candidates =
            found.distinctBy { it.videoId }.filter { t ->
                if (t.videoId == videoId) return@filter false
                val d = t.durationSec ?: return@filter false
                if (abs(d - duration) > tolerance) return@filter false
                val tw = words(t.title)
                if (!containsWords(tw, words(title))) return@filter false
                if (BANNED.any { it in tw && it !in originalWords }) return@filter false
                val hay = (t.artistNames + " " + t.title).lowercase()
                artistsLower.any { hay.contains(it) }
            }.sortedWith(compareBy<Track>({ abs((it.durationSec ?: 0) - duration) }, { if (it.isVideo) 1 else 0 }))
        for (c in candidates.take(3)) {
            val set = withTimeoutOrNull(25_000) { bestSet(c.videoId) } ?: continue
            val format = choose(set, videoId) ?: continue
            if (!endByteAnswers(format)) continue
            return store(videoId, set, format, c.videoId, stillCurrent)
        }
        return null
    }

    /** A fresh set for a song: InnerTubeX (web client + PoToken) first, the engine's clients as the fallback. */
    private suspend fun bestSet(videoId: String): StreamSet? {
        InnerTubeXStreams.resolve(videoId)?.let { return it }
        return runCatching { StreamResolver(youtube.innerTube).resolve(videoId) }.getOrNull()
    }

    /** A fresh address for a download ([AudioFormat] picked by the caller): InnerTubeX first, engine clients as fallback. */
    suspend fun resolveForDownload(videoId: String): StreamSet =
        InnerTubeXStreams.resolve(videoId) ?: youtube.stream(videoId)

    private fun looksAgeRestricted(reason: String): Boolean {
        val r = reason.lowercase()
        return "age" in r || "sign in" in r || "login" in r || "umur" in r || "usia" in r
    }

    private companion object {
        val BANNED =
            setOf(
                "live", "remix", "rmx", "cover", "karaoke", "instrumental", "sped", "slowed", "nightcore", "reverb", "acoustic", "mix", "dj",
                "extended", "mashup", "medley", "loop", "hour", "8d", "reaction", "tutorial", "minus",
            )

        /** Title without bracket parts. */
        fun cleanTitle(t: String): String {
            val sb = StringBuilder()
            var depth = 0
            for (ch in t) {
                when (ch) {
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> if (depth > 0) depth--
                    else -> if (depth == 0) sb.append(ch)
                }
            }
            return sb.toString().trim()
        }

        fun words(t: String): List<String> =
            t.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }

        /** [needle] appears in [hay] as consecutive whole words. */
        fun containsWords(hay: List<String>, needle: List<String>): Boolean {
            if (needle.isEmpty()) return false
            for (i in 0..hay.size - needle.size) {
                var ok = true
                for (j in needle.indices) if (hay[i + j] != needle[j]) {
                    ok = false
                    break
                }
                if (ok) return true
            }
            return false
        }

        const val TAG = "NocturneStreams"
    }
}
