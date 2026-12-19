package com.nocturne.music.playback

import android.content.Context
import android.util.Log
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.models.YouTubeLocale
import com.nocturne.engine.model.AudioFormat
import com.nocturne.engine.model.StreamSet
import com.nocturne.engine.net.BrowserAgents
import com.nocturne.music.playback.potoken.PoTokenGenerator
import com.nocturne.music.playback.potoken.PoTokenWebView
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/** A picture for video mode: its address, the headers its bytes need, and whether it is an HLS playlist. */
data class VideoSource(
    val url: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val headers: Map<String, String>,
    /** InnerTubeX's catalogue id for the client that minted [url]; what a refusal has to bench. */
    val profileId: String,
    val hls: Boolean,
)

/**
 * Stream resolution through InnerTubeX (Metrolist Group, GPL-3.0): the live-benchmarked client catalogue, its cipher
 * tiers, and BotGuard PoTokens minted in a hidden WebView. This is the address mint the phone can rely on — the one
 * ReChord uses — while the engine's hand-rolled Apple clients (visionOS/iOS) are refused on some networks with 403.
 *
 * The mint produces one best audio [AudioFormat] (like ReChord did). It is asked first, the engine's clients are the
 * fallback. Every byte is later dressed with the same browser agent and identity encoding, plus any headers the mint
 * bound to the address ([AudioFormat.headers]).
 *
 * Video mode asks the same stack for a picture ([resolveVideo]): one video-only address, or an HLS playlist when the
 * progressive answer is a file this phone cannot enter mid-way.
 */
object InnerTubeXStreams {
    private const val TAG = "NocturneITX"
    private const val PLAYER_CONFIG_URL =
        "https://raw.githubusercontent.com/ZemerTeam/zemer-cipher/master/library/src/main/assets/player_configs.json"
    private const val EXCLUDE_MS = 10 * 60 * 1000L
    private const val MAX_REMEMBERED = 64
    private const val WARM_DELAY_MS = 1_000L

    @Volatile private var innerTube: InnerTube? = null
    @Volatile private var extractor: InnerTubeExtractor? = null
    @Volatile private var cipherService: YouTubeCipherService? = null
    @Volatile private var poTokens: PoTokenGenerator? = null
    @Volatile private var source: (() -> com.nocturne.engine.net.InnerTube)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var warmup: Job? = null

    /** The address that refused, enough to bench its client for the track and refresh the cipher. */
    private class Minted(val videoId: String, val profileId: String)
    private val minted = ConcurrentHashMap<String, Minted>()
    /** Clients refused a track, by videoId, until when. */
    private val excluded = ConcurrentHashMap<String, MutableMap<String, Long>>()

    private val SECRET_KEYS = listOf("header", "cookie", "token", "authorization", "sapisid")
    private val logger =
        InnerTubeLogger { event ->
            // Never a credential: whatever the library attaches, header, cookie, token and
            // authorization details stay out of the log.
            val shown = event.details.filterKeys { key -> SECRET_KEYS.none { key.contains(it, ignoreCase = true) } }
            val details =
                if (shown.isEmpty()) "" else shown.entries.joinToString(prefix = " [", postfix = "]") { "${it.key}=${it.value}" }
            val line = "ITX ${event.tag}: ${event.message}$details"
            if (event.level == InnerTubeLogLevel.INFO || event.level == InnerTubeLogLevel.DEBUG) Log.d(TAG, line) else Log.w(TAG, line)
        }

    /**
     * Builds the InnerTubeX stack on the shared OkHttp client ([androidHttp]) and the caller's session
     * ([source], the app's engine `InnerTube`). [source] is read at every resolve so the current cookie, visitor
     * and locale are always used.
     */
    fun init(context: Context, androidHttp: OkHttpClient, source: () -> com.nocturne.engine.net.InnerTube) {
        if (innerTube != null) return
        this.source = source
        val ktorHttp =
            HttpClient(OkHttp) {
                install(ContentNegotiation) {
                    json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true })
                }
                install(HttpTimeout) {
                    requestTimeoutMillis = 30_000
                    connectTimeoutMillis = 15_000
                    socketTimeoutMillis = 20_000
                }
                expectSuccess = false
                // reuse the app's OkHttpClient (proxy, timeouts, TLS) so InnerTubeX behaves like every other caller
                engine { preconfigured = androidHttp }
            }
        // build the stack on the shared OkHttp client
        val prefs = context.getSharedPreferences("innertubex_player_config", Context.MODE_PRIVATE)
        val repository =
            object : PlayerConfigRepository {
                override val enabled: Boolean get() = true
                override val sourceUrl: String = PLAYER_CONFIG_URL
                override val defaultSourceUrl: String = PLAYER_CONFIG_URL
                override var cachedJson: String
                    get() = prefs.getString("json", "").orEmpty()
                    set(value) { prefs.edit().putString("json", value).apply() }
                override var cachedAtMs: Long
                    get() = prefs.getLong("cached_at_ms", 0L)
                    set(value) { prefs.edit().putLong("cached_at_ms", value).apply() }
                override var cachedSourceUrl: String
                    get() = prefs.getString("source_url", "").orEmpty()
                    set(value) { prefs.edit().putString("source_url", value).apply() }
                override var cachedEtag: String
                    get() = prefs.getString("etag", "").orEmpty()
                    set(value) { prefs.edit().putString("etag", value).apply() }
            }
        val itx = InnerTube(ktorHttp, logger = logger)
        val remoteStore = RemotePlayerConfigStore(ktorHttp, repository, logger)
        val cipher = YouTubeCipherService(ktorHttp, remoteStore, logger)
        // Lazy: the page is only created the first time a BotGuard client asks for a PoToken; `available` keeps the
        // clients that need one out of the catalogue when there is no WebView.
        val poTokens =
            PoTokenGenerator(
                createMinter = { PoTokenWebView.getNewPoTokenGenerator(context.applicationContext, androidHttp) },
                available = { runCatching { android.webkit.CookieManager.getInstance() }.isSuccess },
            )
        this.poTokens = poTokens
        this.innerTube = itx
        this.cipherService = cipher
        this.extractor =
            InnerTubeExtractor(
                configParser = YtConfigParserImpl(ktorHttp, itx, remoteStore, logger),
                cipherService = cipher,
                innerTube = itx,
                tokenProvider = poTokens.asTokenProvider(),
                logger = logger,
            )
        warm()
    }

    /** Pays the cold costs (player config, cipher) before a track needs them, off the play path. */
    private fun warm() {
        warmup?.cancel()
        warmup =
            scope.launch {
                delay(WARM_DELAY_MS)
                runCatching { extractor?.prewarm() }
                    .onFailure { if (it is CancellationException) throw it }
                    .onFailure { Log.w(TAG, "InnerTubeX warm-up failed: ${it.message}") }
            }
    }

    /**
     * Mints one best audio address for [videoId] through InnerTubeX, dressed with the current cookie, visitor and
     * locale. Null when InnerTubeX has nothing (no client answered, or it is not initialised) — the caller falls
     * back to the engine's clients. Never throws on a refusal; a refusal is recorded for the caller to bench.
     */
    suspend fun resolve(videoId: String): StreamSet? {
        val itx = innerTube ?: return null
        val ex = extractor ?: return null
        val src = source?.invoke() ?: return null
        return try {
            itx.cookie = src.cookie
            itx.visitorData = src.visitorData()
            itx.locale = YouTubeLocale(gl = src.locale.gl, hl = src.locale.hl)
            val stream =
                ex.extract(
                    videoId = videoId,
                    hints = ContentHints().withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true),
                    excludedClients = excludedFor(videoId),
                    audioQuality = AudioQuality.HIGH,
                    clientPlaybackNonce = generateClientPlaybackNonce(),
                ) ?: return null
            check(stream.sabrBootstrap == null) { "SABR is not supported by this playback engine" }
            val mime = stream.mimeType.orEmpty()
            val headers: Map<String, String> = stream.headers ?: emptyMap()
            val url = stream.audioUrl
            val format =
                AudioFormat(
                    // a stable local id by container: enough to pin the song cache to one format
                    itag = audioItagOf(mime, stream.bitrate),
                    mimeType = if (stream.codecs.isNullOrBlank()) mime else "$mime; codecs=\"${stream.codecs}\"",
                    bitrate = stream.bitrate ?: 0,
                    url = url,
                    contentLength = null, // InnerTubeX does not expose the length; the fetch learns it from Content-Range
                    sampleRate = null,
                    channels = null,
                    quality = null,
                    headers = headers,
                )
            remember(videoId, stream.profileId, url)
            StreamSet(
                videoId = videoId,
                formats = listOf(format),
                expiresAt = url.toHttpUrlOrNull()?.queryParameter("expire")?.toLongOrNull()
                    ?: (System.currentTimeMillis() / 1000 + 300),
                loudnessDb = stream.loudnessDb,
                durationSec = null,
                title = null,
                author = null,
                clientName = stream.clientName ?: stream.profileId,
                userAgent = BrowserAgents.chrome140,
                perceptualLoudnessDb = null,
                videos = emptyList(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "resolve $videoId failed: ${e.message}")
            null
        }
    }

    /**
     * Mints one video-only picture for [videoId], at most [maxHeight] tall, as the web player's videoDeck does.
     *
     * The request is dressed exactly like [resolve] (cookie, visitor, locale), and the answer is the picture's own
     * address, not the audio's: [ContentHints] asked for video is what makes InnerTubeX rank the video-capable clients
     * and hand back `videoUrl`. `AudioQuality.LOW` only sizes the audio resolved alongside, which video mode drops —
     * the main player already has the sound.
     *
     * [allowHls] is the second ask: InnerTubeX then offers a playlist ladder, which is what rescues a video whose
     * progressive answer is one fragmented mp4 this phone's extractor cannot enter at a spot inside the file.
     *
     * [skipClients] are profiles already refused this picture; the caller keeps that set (the bench below is the
     * audio's). Null when nothing was answered — a refusal is never thrown, so the caller can bench that client and
     * ask the next one.
     */
    suspend fun resolveVideo(
        videoId: String,
        maxHeight: Int,
        allowHls: Boolean = false,
        skipClients: Set<String> = emptySet(),
    ): VideoSource? {
        val itx = innerTube ?: return null
        val ex = extractor ?: return null
        val src = source?.invoke() ?: return null
        return try {
            itx.cookie = src.cookie
            itx.visitorData = src.visitorData()
            itx.locale = YouTubeLocale(gl = src.locale.gl, hl = src.locale.hl)
            val stream =
                ex.extract(
                    videoId = videoId,
                    hints =
                        ContentHints(wantVideo = true, maxVideoHeight = maxHeight)
                            .withStreamCapabilities(allowHls = allowHls, allowSabr = false, allowBoundedRange = true),
                    excludedClients = excludedFor(videoId) + skipClients,
                    audioQuality = AudioQuality.LOW,
                    clientPlaybackNonce = generateClientPlaybackNonce(),
                ) ?: return null
            check(stream.sabrBootstrap == null) { "SABR is not supported by this playback engine" }
            val url = stream.videoUrl
            if (url.isNullOrBlank()) {
                Log.d(TAG, "video $videoId: ${stream.profileId} had no picture (allowHls=$allowHls)")
                return null
            }
            // a live broadcast's URL is a window that ends within seconds: no picture beats a frozen one
            if (isLiveWindow(url)) {
                Log.d(TAG, "video $videoId: ${stream.profileId} offered a live window")
                return null
            }
            val mime = stream.videoMimeType
            val hls = isHls(url, mime)
            val width = stream.videoWidth ?: 0
            val height = stream.videoHeight ?: 0
            Log.d(
                TAG,
                "video $videoId: ${width}x$height ${mime.orEmpty()} via ${stream.profileId}" +
                    (if (hls) " (hls)" else ""),
            )
            VideoSource(
                url = url,
                // a playlist is a playlist whatever the client called it: the player picks its source by this
                mimeType = if (hls) "application/x-mpegURL" else mime.orEmpty(),
                width = width,
                height = height,
                headers = stream.headers ?: emptyMap(),
                profileId = stream.profileId,
                hls = hls,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "resolveVideo $videoId failed: ${e.message}")
            null
        }
    }

    /** Whether [url] / [mimeType] points at an HLS playlist (`HlsMediaSource`) rather than one progressive file. */
    private fun isHls(url: String, mimeType: String?): Boolean =
        mimeType.equals("application/x-mpegURL", ignoreCase = true) || url.contains(".m3u8", ignoreCase = true)

    /** A live stream's address is a short window (`live=1`), not a file a player may seek inside. */
    private fun isLiveWindow(url: String): Boolean = url.toHttpUrlOrNull()?.queryParameter("live") == "1"

    /** A stable synthetic itag by container, so cached bytes stay pinned to one format (the real itag is not exposed). */
    private fun audioItagOf(mime: String, bitrate: Int?): Int =
        when {
            mime.contains("opus") -> 251
            mime.contains("mp4") || mime.contains("aac") -> 140
            mime.contains("mp3") -> 139
            else -> (bitrate ?: 0).coerceIn(1, 90_000)
        }

    private fun remember(videoId: String, profileId: String, url: String) {
        if (minted.size >= MAX_REMEMBERED) minted.clear()
        minted[url] = Minted(videoId, profileId)
    }

    /** A googlevideo URL was refused mid-fetch: bench its client for the track and refresh the cipher once. */
    fun onRefused(url: String) {
        val m = minted.remove(url) ?: return
        Log.w(TAG, "InnerTubeX: ${m.profileId} refused ${m.videoId}; skipping it for this track")
        val byVideo = excluded.getOrPut(m.videoId) { ConcurrentHashMap() }
        byVideo[m.profileId] = System.currentTimeMillis() + EXCLUDE_MS
        scope.launch { runCatching { cipherService?.refreshAfterStreamRejection() } }
    }

    private fun excludedFor(videoId: String): Set<String> {
        val entries = excluded[videoId] ?: return emptySet()
        val now = System.currentTimeMillis()
        entries.entries.removeAll { it.value <= now }
        return entries.keys.toSet()
    }

    /** Any refused URL the mint no longer remembers (a re-resolve after an exclusion). */
    fun clearRefusals() {
        minted.clear()
        excluded.clear()
    }
}

