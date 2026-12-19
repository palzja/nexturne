package com.nocturne.engine.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers.Companion.toHeaders
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.time.Duration
import kotlin.coroutines.resumeWithException

/** Timeouts and answer caps of one kind of Spotify traffic. */
data class SpotifyLimits(
    val connect: Duration = Duration.ofSeconds(15),
    val read: Duration = Duration.ofSeconds(30),
    val call: Duration = Duration.ofSeconds(60),
    val maxGetBytes: Long = 16L * 1024 * 1024,
    val maxPostBytes: Long = 8L * 1024 * 1024,
) {
    companion object {
        /** Library screens and sign-in work. */
        val LIBRARY = SpotifyLimits()

        /** Canvas lookups: quick, small answers. */
        val CANVAS = SpotifyLimits(Duration.ofSeconds(4), Duration.ofSeconds(5), Duration.ofSeconds(5), 2L * 1024 * 1024, 2L * 1024 * 1024)
    }
}

/**
 * The few Spotify addresses Nocturne still reads without credentials: Canvas clips on Spotify's own CDN (spotify.com,
 * spotifycdn.com, scdn.co), never redirected away from those hosts, answers capped so a wrong address cannot flood the
 * app. Nothing here logs, and no token, cookie or body is ever passed through this class.
 */
class SpotifyClient(base: OkHttpClient, private val limits: SpotifyLimits = SpotifyLimits.LIBRARY) {
    // credential-free reads may follow redirects, but every hop must stay on Spotify's hosts
    private val open: OkHttpClient =
        base.newBuilder()
            .followRedirects(true)
            .followSslRedirects(false)
            .connectTimeout(limits.connect)
            .readTimeout(limits.read)
            .callTimeout(limits.call)
            .addNetworkInterceptor(Interceptor { chain ->
                if (!isPublicHost(chain.request().url)) throw SpotifyException.Failed("refused address")
                chain.proceed(chain.request())
            })
            .build()

    /** A GET without credentials (pages, script bundles). */
    suspend fun getPublic(url: String, headers: Map<String, String> = emptyMap(), maxBytes: Long = limits.maxGetBytes, timeout: Duration? = null): String {
        val u = url.toHttpUrlOrNull()?.takeIf { isPublicHost(it) } ?: throw SpotifyException.Failed("refused address")
        val client = if (timeout != null) open.newBuilder().callTimeout(timeout).readTimeout(timeout).build() else open
        val req = Request.Builder().url(u).get().headers(headers.toHeaders()).header("User-Agent", headers["User-Agent"] ?: DESKTOP_UA).build()
        return execute(client, req, minOf(maxBytes, limits.maxGetBytes))
    }

    /** Raw bytes of a credential-free download (canvas clips), capped at [maxBytes]. */
    suspend fun download(url: String, maxBytes: Long, sink: java.io.OutputStream, timeout: Duration) {
        val u = url.toHttpUrlOrNull()?.takeIf { isPublicHost(it) } ?: throw SpotifyException.Failed("refused address")
        val client = open.newBuilder().callTimeout(timeout).readTimeout(Duration.ofSeconds(15)).build()
        val req = Request.Builder().url(u).get().header("User-Agent", DESKTOP_UA).build()
        val resp = await(client.newCall(req))
        resp.use { r ->
            if (!r.isSuccessful) throw SpotifyException.Failed("HTTP ${r.code}")
            val body = r.body ?: throw SpotifyException.Failed("empty")
            val len = body.contentLength()
            if (len > maxBytes) throw SpotifyException.Failed("too large")
            withContext(Dispatchers.IO) {
                val src = body.byteStream()
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = src.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw SpotifyException.Failed("too large")
                    sink.write(buf, 0, n)
                }
            }
        }
    }

    // ---------------------------------------------------------------- plumbing

    private suspend fun execute(client: OkHttpClient, req: Request, maxBytes: Long): String {
        val resp = await(client.newCall(req))
        return resp.use { r ->
            when {
                r.code == 401 -> throw SpotifyException.Unauthorized()
                r.code == 429 -> throw SpotifyException.Busy()
                r.isRedirect -> throw SpotifyException.Failed("redirected")
                !r.isSuccessful -> {
                    val peek = runCatching { r.peekBody(4096).string() }.getOrDefault("")
                    if (isRetiredQuery(peek)) throw SpotifyException.Changed("retired query")
                    throw SpotifyException.Failed("HTTP ${r.code}")
                }
            }
            withContext(Dispatchers.IO) { readCapped(r, maxBytes) }
        }
    }

    private fun readCapped(r: Response, maxBytes: Long): String {
        val body = r.body ?: return ""
        if (body.contentLength() > maxBytes) throw SpotifyException.Failed("too large")
        val src = body.source()
        if (!src.request(maxBytes + 1)) {
            return src.buffer.readUtf8()
        }
        throw SpotifyException.Failed("too large")
    }

    private suspend fun await(call: Call): Response =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        val mapped =
                            when (e) {
                                is SpotifyException -> e
                                is UnknownHostException, is ConnectException, is NoRouteToHostException -> SpotifyException.Offline(e)
                                else -> SpotifyException.Failed("network: ${e.javaClass.simpleName}", e)
                            }
                        cont.resumeWithException(mapped)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (cont.isActive) cont.resumeWith(Result.success(response)) else response.close()
                    }
                },
            )
        }

    companion object {

        /** Desktop Chrome on Windows, as the web player expects (the string is sealed in the app, see [com.nocturne.engine.net.BrowserAgents]). */
        val DESKTOP_UA: String get() = com.nocturne.engine.net.BrowserAgents.chrome142

        private fun under(host: String, domain: String) = host == domain || host.endsWith(".$domain")

        fun isPublicHost(url: HttpUrl): Boolean {
            if (!url.isHttps) return false
            val h = url.host.lowercase()
            return under(h, "spotify.com") || under(h, "spotifycdn.com") || under(h, "scdn.co")
        }
    }
}
