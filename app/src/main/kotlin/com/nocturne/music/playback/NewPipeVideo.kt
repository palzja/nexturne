package com.nocturne.music.playback

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamType
import java.util.concurrent.TimeUnit

/**
 * The second video extractor, NewPipeExtractor (Team NewPipe, GPL-3.0): the same failsafe ReChord runs behind
 * InnerTubeX, and for the same reason. InnerTubeX's catalogue mints an address as one of the clients it knows; when
 * that client's answer is a fragmented MP4 this phone's extractor cannot enter at a seek, or when the catalogue has no
 * picture at all for the video, another client of the same extractor cannot help — a different extractor can. NewPipe
 * works the watch page itself and solves the signature and the `n` throttling from the player JavaScript, which is what
 * makes its answer playable where the minted ones are not.
 */
internal object NewPipeVideo {
    private const val TAG = "NocturneVideo"

    /** The name a refusal benches: no InnerTubeX profile and no engine client shares it. */
    private const val PROFILE = "newpipe"

    /** The `next` endpoint (see [ExtractorDownloader]): the one request an extraction is not allowed to make. */
    private const val NEXT_ENDPOINT = "/youtubei/v1/next"

    /**
     * The well-formed, empty answer handed back for [NEXT_ENDPOINT]: NewPipe rejects any JSON body under fifty
     * characters outright ("JSON response is too short"), so this is padded past that floor and carries the envelope
     * shape a `next` answer has.
     */
    private const val EMPTY_NEXT_RESPONSE =
        """{"responseContext":{},"contents":{},"currentVideoEndpoint":{},"trackingParams":""}"""

    private const val CHROME =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"

    private const val CALL_TIMEOUT_MS = 20_000L
    private const val POOL_CONNECTIONS = 2

    /** One extraction at a time: the page fetch is heavy, and two at once only fight for the same bytes. */
    private val gate = Mutex()

    @Volatile
    private var ready = false

    private fun ensure(http: OkHttpClient) {
        if (ready) return
        synchronized(this) {
            if (ready) return
            NewPipe.init(ExtractorDownloader(http))
            ready = true
        }
    }

    /**
     * The picture NewPipe can find for [videoId], up to [maxHeight]; null when it has none (a live broadcast, no video
     * stream, a page that would not parse) — a refusal is never thrown, so the caller can ask another extractor.
     *
     * [preferHls] puts the ladder before the progressive file: used once a progressive answer of the same song proved
     * unenterable, where another progressive file would fail the same way.
     */
    suspend fun video(videoId: String, maxHeight: Int, http: OkHttpClient, preferHls: Boolean = false): VideoSource? =
        try {
            ensure(http)
            gate.withLock {
                withContext(Dispatchers.IO) {
                    val started = System.currentTimeMillis()
                    val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$videoId")
                    extractor.fetchPage()
                    val live =
                        extractor.streamType == StreamType.LIVE_STREAM ||
                            extractor.streamType == StreamType.AUDIO_LIVE_STREAM
                    if (live) {
                        Log.w(TAG, "video of $videoId: newpipe skipped a live broadcast")
                        return@withContext null
                    }
                    val videoOnly = candidates(extractor.videoOnlyStreams)
                    val pool = videoOnly.ifEmpty { candidates(extractor.videoStreams) }
                    val picked = choose(pool, maxHeight, preferHls)
                    if (picked == null) {
                        Log.w(TAG, "video of $videoId: newpipe has no usable picture (${pool.size} candidates)")
                        return@withContext null
                    }
                    Log.i(
                        TAG,
                        "video of $videoId: newpipe answered ${picked.width}x${picked.height} ${picked.mime} " +
                            "${if (picked.hls) "hls " else ""}in ${System.currentTimeMillis() - started} ms " +
                            "(heights ${pool.map { it.height }.filter { it > 0 }.distinct().sortedDescending()})",
                    )
                    VideoSource(
                        url = picked.url,
                        mimeType = picked.mime,
                        width = picked.width,
                        height = picked.height,
                        // NewPipe mints from the watch page, not as a client of a player call: its address is not bound
                        // to one identity, so the bytes are asked for as a browser — the same dressing the engine's
                        // addresses already wear in SongSources.
                        headers =
                            mapOf(
                                "User-Agent" to CHROME,
                                "Accept-Encoding" to "identity",
                            ),
                        profileId = PROFILE,
                        hls = picked.hls,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: LinkageError) {
            // the extractor cannot run on this phone at all: the next extractor is asked, the song keeps its sound
            Log.w(TAG, "video of $videoId: newpipe cannot run on this device: $e")
            null
        } catch (e: Exception) {
            Log.w(TAG, "video of $videoId: newpipe failed: ${e.javaClass.simpleName}: ${e.message}")
            null
        }

    private class Candidate(
        val url: String,
        val width: Int,
        val height: Int,
        val mime: String,
        val bitrate: Int,
        val hls: Boolean,
    )

    private fun candidates(list: List<org.schabi.newpipe.extractor.stream.VideoStream>): List<Candidate> =
        list.mapNotNull { s ->
            val url = s.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val hls = s.deliveryMethod == DeliveryMethod.HLS || isHls(url, s.format?.mimeType)
            // a DASH representation is one segment of a manifest, not an address a player can open on its own
            if (s.deliveryMethod != DeliveryMethod.PROGRESSIVE_HTTP && !hls) return@mapNotNull null
            val h = heightOf(s.height, s.resolution)
            Candidate(
                url = url,
                width = if (s.width > 0) s.width else if (h > 0) (h * 16 + 4) / 9 else 0,
                height = h,
                mime = if (hls) "application/x-mpegURL" else s.format?.mimeType.orEmpty().ifBlank { "video/mp4" },
                bitrate = s.bitrate,
                hls = hls,
            )
        }

    /** `VideoStream.getHeight` is 0 on the older answers; the resolution label carries it there. */
    private fun heightOf(declared: Int, resolution: String?): Int {
        if (declared > 0) return declared
        val raw = resolution ?: return 0
        return raw.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
    }

    private fun isHls(url: String, mimeType: String?): Boolean =
        mimeType.equals("application/x-mpegURL", ignoreCase = true) || url.contains(".m3u8", ignoreCase = true)

    /**
     * Picks the picture to play: H.264/MP4 first so a low-end phone stays on hardware decode, the tallest rung up to
     * [maxHeight], and — when [preferHls] — a ladder before any progressive file. With nothing under the cap the
     * smallest rung above it is taken rather than leaving the song with no picture at all.
     */
    private fun choose(candidates: List<Candidate>, maxHeight: Int, preferHls: Boolean): Candidate? {
        val usable = candidates.filter { it.url.isNotBlank() && !isLiveUrl(it.url) }
        if (usable.isEmpty()) return null
        val underCap = usable.filter { it.height in 1..maxHeight }
        val pool =
            when {
                underCap.isEmpty() -> usable
                preferHls && underCap.any { it.hls } -> underCap.filter { it.hls }
                underCap.any { it.mime.startsWith("video/mp4", ignoreCase = true) } ->
                    underCap.filter { it.mime.startsWith("video/mp4", ignoreCase = true) }
                else -> underCap
            }
        return if (underCap.isNotEmpty()) {
            pool.maxWithOrNull(compareBy<Candidate> { it.height }.thenBy { it.bitrate })
        } else {
            pool.minWithOrNull(
                compareBy<Candidate> { if (it.height > 0) it.height else Int.MAX_VALUE }
                    .thenByDescending { it.mime.startsWith("video/mp4", ignoreCase = true) }
                    .thenBy { it.bitrate },
            )
        }
    }

    /** Whether [url] is a window onto a live broadcast, which has no end to seek within. */
    private fun isLiveUrl(url: String): Boolean =
        url.contains("live=1") ||
            url.contains("yt_live_broadcast") ||
            url.contains("/live/1/") ||
            url.endsWith("/live/1")

    /**
     * NewPipe's only door to the network, and where its one damaging request is cut off.
     *
     * `fetchPage()` asks `/youtubei/v1/next` unconditionally — "what plays after this" — and nothing here reads the
     * answer. That is the request that takes seconds or hangs on a shaped connection, and one hung call fails the whole
     * extraction, so an endpoint nothing reads would decide whether the picture plays at all. It is answered with an
     * empty envelope instead: NewPipe finds no related items, which is exactly as many as are wanted.
     *
     * The client is the app's, narrowed: a **call timeout** (the app's client sets none, and a read timeout is per
     * read, so a response trickling a few bytes at a time resets it forever and the call never ends) and its own
     * connection pool, so a watch-page fetch that is abandoned cannot sit in the pool the audio plays from.
     */
    private class ExtractorDownloader(base: OkHttpClient) : Downloader() {
        private val client: OkHttpClient =
            base.newBuilder()
                .callTimeout(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .connectionPool(ConnectionPool(POOL_CONNECTIONS, 5, TimeUnit.MINUTES))
                .build()

        override fun execute(request: Request): Response {
            if (NEXT_ENDPOINT in request.url()) {
                return Response(200, "OK", emptyMap(), EMPTY_NEXT_RESPONSE, request.url())
            }
            val method = request.httpMethod()
            val payload: ByteArray? = request.dataToSend()
            val builder = okhttp3.Request.Builder().method(method, payload?.toRequestBody()).url(request.url())
            var hasAgent = false
            request.headers().forEach { (name, values) ->
                if (name.equals("User-Agent", ignoreCase = true) && values.isNotEmpty()) hasAgent = true
                when {
                    values.size > 1 -> {
                        builder.removeHeader(name)
                        values.forEach { builder.addHeader(name, it) }
                    }
                    values.size == 1 -> builder.header(name, values[0])
                }
            }
            // Chrome, not the extractor's default: the player JavaScript is fetched through here too, and a Firefox
            // agent is what gets the deobfuscation function that will not parse.
            if (!hasAgent) builder.header("User-Agent", CHROME)
            val started = System.currentTimeMillis()
            val response =
                try {
                    client.newCall(builder.build()).execute()
                } catch (e: Exception) {
                    // a request that times out produces no line on the way out: named here, then rethrown unchanged
                    Log.w(TAG, "newpipe fetch failed after ${System.currentTimeMillis() - started} ms $method ${request.url()}: ${e.message}")
                    throw e
                }
            val took = System.currentTimeMillis() - started
            Log.i(TAG, "newpipe fetch ${took} ms $method ${request.url()} -> ${response.code}")
            if (response.code == 429) {
                response.close()
                throw ReCaptchaException("reCaptcha challenge requested", request.url())
            }
            val text = response.use { it.body?.string() }
            return Response(response.code, response.message, response.headers.toMultimap(), text, request.url())
        }
    }
}
