package com.nocturne.music.feature.webdav

import android.util.Base64
import android.util.Log
import android.util.Xml
import com.nocturne.music.AppGraph
import com.nocturne.music.core.settings.Pref
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * A plain WebDAV folder on the user's own server (Nextcloud, ownCloud, Box, a NAS, anything that speaks DAV): the
 * three settings, a one-level listing, a reachability check, and one PUT.
 *
 * Only PROPFIND and PUT are used, so no DAV library is needed and no extra HTTP client is started: every call goes
 * through the app's own [AppGraph.http] with its own timeouts and proxy settings. The listing is here for the next
 * build (a folder browser and an upload picker); this build only exposes the settings page.
 *
 * Nothing in here throws: a bad address, a refused login, a missing folder or a dead network comes back as
 * `null` / `-1` / `false`, and one line goes to logcat. The password never reaches a log line, and neither does the
 * `Authorization` header.
 */
internal object WebDavClient {
    /** e.g. https://host/remote.php/dav/files/user/Music */
    val Url = Pref.string("webdav_url", "")
    val User = Pref.string("webdav_user", "")

    /** A credential: never shown in full, never logged. */
    val Password = Pref.string("webdav_password", "")

    /** One entry of a PROPFIND listing. */
    class Entry(val name: String, val href: String, val isFolder: Boolean, val bytes: Long, val modified: Long)

    private const val TAG = "NocturneWebDav"

    /** The honest name the app uses for every request it makes (as the lyrics client does). */
    private const val USER_AGENT = "Nocturne (Android)"

    private const val CONNECT_MS = 10_000L

    /** Listing and upload: a large folder and a whole song can take a while. */
    private const val CALL_MS = 20_000L

    /** The "Periksa" tap must answer quickly or the user wonders whether anything happened. */
    private const val TEST_MS = 8_000L

    private const val DEPTH_ONE = "1"
    private const val DEPTH_ZERO = "0"

    /** Only what the listing and the future browser need: no <d:allprop>, which some servers answer very slowly. */
    private const val PROPFIND_BODY =
        "<?xml version=\"1.0\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:displayname/><d:getcontentlength/>" +
            "<d:getlastmodified/><d:resourcetype/></d:prop></d:propfind>"

    private val DAV_XML: MediaType = "application/xml; charset=utf-8".toMediaType()

    /**
     * One derived client per timeout set. [OkHttpClient.newBuilder] shares the connection pool, the dispatcher and the
     * proxy of [AppGraph.http], so this is the app's client with other timeouts, not a second client.
     */
    private val clients = ConcurrentHashMap<Long, OkHttpClient>()

    private fun client(base: OkHttpClient, callMs: Long): OkHttpClient =
        clients.getOrPut(callMs) {
            base.newBuilder()
                .callTimeout(callMs, TimeUnit.MILLISECONDS)
                .connectTimeout(CONNECT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(callMs, TimeUnit.MILLISECONDS)
                .writeTimeout(callMs, TimeUnit.MILLISECONDS)
                .build()
        }

    /**
     * Lists one level of the folder; null when the server cannot be read (bad URL, auth, network). [path] is the
     * folder under the address ("", "Cadangan", "Musik/2026").
     */
    suspend fun list(graph: AppGraph, path: String = ""): List<Entry>? =
        guard<List<Entry>?>(null) {
            val url = folderUrl(graph, path) ?: return@guard null
            val request = propfind(url, DEPTH_ONE, graph)
            // a failed call is null (cannot be read), never an empty list (which a folder with nothing in it gives)
            call<List<Entry>?>(client(graph.http, CALL_MS), request, null) { response ->
                val code = response.code
                // 207 Multistatus is the DAV answer; a few simple servers send the XML in a 200
                if (code != 207 && code != 200) {
                    Log.w(TAG, "listing answered HTTP $code")
                    null
                } else {
                    parse(response)
                }
            }
        }

    /** 0 = reachable and authenticated, otherwise the HTTP status that failed; -1 for a network/timeout failure. */
    suspend fun test(graph: AppGraph): Int =
        guard(-1) {
            val url = folderUrl(graph, "") ?: return@guard -1
            // Depth 0 asks only about the folder itself: it still proves the address, the login and the folder
            val request = propfind(url, DEPTH_ZERO, graph)
            call(client(graph.http, TEST_MS), request, -1) { response -> response.code }
        }

    /** PUTs a local file into the folder; the server decides the name if it already exists. */
    suspend fun upload(graph: AppGraph, file: File, name: String, path: String = ""): Boolean =
        guard(false) {
            if (name.isBlank()) {
                Log.w(TAG, "upload skipped: empty name")
                return@guard false
            }
            if (!file.isFile) {
                Log.w(TAG, "upload skipped: local file missing")
                return@guard false
            }
            val folder = folderUrl(graph, path) ?: return@guard false
            val url = folder.newBuilder().addPathSegment(name).build()
            val builder = Request.Builder().url(url).put(file.asRequestBody(mimeOf(name))).header("User-Agent", USER_AGENT)
            basicAuth(graph)?.let { builder.header("Authorization", it) }
            call(client(graph.http, CALL_MS), builder.build(), false) { response ->
                val code = response.code
                val ok = code == 200 || code == 201 || code == 204
                if (!ok) Log.w(TAG, "upload answered HTTP $code")
                ok
            }
        }

    /**
     * The last line of defence behind "nothing here throws": a setting that cannot be read (a broken store, a device
     * with no storage left) and anything else unexpected still comes back as the caller's failure value, never as an
     * exception in a settings page or a sync.
     */
    private suspend fun <T> guard(fallback: T, block: suspend () -> T): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "call failed: " + e.javaClass.simpleName)
            fallback
        }

    // ---- request building -------------------------------------------------------------------------------------

    /** The address plus [path] as a DAV collection, or null when the address is not a usable http(s) URL. */
    private fun folderUrl(graph: AppGraph, path: String): HttpUrl? {
        val base = graph.prefs.now(Url).trim()
        if (base.isEmpty()) {
            Log.w(TAG, "no address set")
            return null
        }
        val root =
            base.toHttpUrlOrNull()
                ?: run {
                    Log.w(TAG, "address is not an http(s) URL")
                    return null
                }
        var url = root
        for (segment in path.split('/')) {
            if (segment.isNotBlank()) url = url.newBuilder().addPathSegment(segment).build()
        }
        // a collection keeps its trailing slash: without it a server answers 301 and OkHttp does not repeat a
        // PROPFIND after a 301
        if (url.encodedPath.endsWith("/")) return url
        return (url.toString() + "/").toHttpUrlOrNull()
    }

    private fun propfind(url: HttpUrl, depth: String, graph: AppGraph): Request {
        val builder =
            Request.Builder()
                .url(url)
                .method("PROPFIND", PROPFIND_BODY.toRequestBody(DAV_XML))
                .header("Depth", depth)
                .header("User-Agent", USER_AGENT)
        basicAuth(graph)?.let { builder.header("Authorization", it) }
        return builder.build()
    }

    /** "Basic base64(user:password)", or null when nobody is configured (an open server on the local network). */
    private fun basicAuth(graph: AppGraph): String? {
        val user = graph.prefs.now(User)
        if (user.isBlank()) return null
        val pair = user + ":" + graph.prefs.now(Password)
        return "Basic " + Base64.encodeToString(pair.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    /** The type the server stores along with the file; a player later needs it to stream the upload back. */
    private fun mimeOf(name: String): MediaType =
        when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
            "flac" -> "audio/flac"
            "mp3" -> "audio/mpeg"
            "m4a", "aac" -> "audio/mp4"
            "opus" -> "audio/opus"
            "ogg" -> "audio/ogg"
            "wav" -> "audio/wav"
            "lrc", "txt" -> "text/plain; charset=utf-8"
            "json" -> "application/json"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            else -> "application/octet-stream"
        }.toMediaType()

    // ---- the call ---------------------------------------------------------------------------------------------

    /**
     * Runs [request] and gives [read] the answer on a worker thread; [fallback] comes back for a network failure, a
     * body that cannot be read, and a request that never left. The call is cancelled with the calling coroutine.
     */
    private suspend fun <T> call(http: OkHttpClient, request: Request, fallback: T, read: (Response) -> T?): T =
        try {
            suspendCancellableCoroutine<T> { cont ->
                val call = http.newCall(request)
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            Log.w(TAG, what(request) + " unreachable: " + e.javaClass.simpleName)
                            if (cont.isActive) cont.resume(fallback)
                        }

                        override fun onResponse(call: Call, response: Response) {
                            val value =
                                try {
                                    response.use { read(it) }
                                } catch (e: Exception) {
                                    Log.w(TAG, what(request) + " unreadable: " + e.javaClass.simpleName)
                                    null
                                }
                            if (cont.isActive) cont.resume(value ?: fallback)
                        }
                    },
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // e.g. a request body that points at a file removed in the meantime
            Log.w(TAG, what(request) + " not sent: " + e.javaClass.simpleName)
            fallback
        }

    /** "PROPFIND host/path" for a log line: never the credentials, which live in a header and in the settings. */
    private fun what(request: Request): String = request.method + " " + request.url.host + request.url.encodedPath

    // ---- reading the multistatus ------------------------------------------------------------------------------

    /**
     * Reads a 207 body. The pull parser walks the document: every <d:response> collects its href, size, date and
     * whether its <d:resourcetype> holds a <d:collection/>; the first response of a Depth 1 answer is the folder
     * itself and is skipped.
     */
    private fun parse(response: Response): List<Entry>? {
        val stream = response.body?.byteStream() ?: return null
        stream.use {
            val parser = Xml.newPullParser()
            // namespaces off: the prefixes are compared by their local name, so "d:href" and "href" both work
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(it, null)
            val out = ArrayList<Entry>()
            var seen = 0
            var href: String? = null
            var bytes = 0L
            var modified = 0L
            var folder = false
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (localName(parser.name)) {
                        "response" -> {
                            href = null
                            bytes = 0L
                            modified = 0L
                            folder = false
                        }
                        "href" -> href = text(parser)
                        "getcontentlength" -> bytes = text(parser).toLongOrNull() ?: 0L
                        "getlastmodified" -> modified = date(text(parser))
                        // also covers <d:collection/>, the short form of <d:collection></d:collection>
                        "collection" -> folder = true
                    }
                } else if (event == XmlPullParser.END_TAG && localName(parser.name) == "response") {
                    seen++
                    val found = href
                    if (seen > 1 && !found.isNullOrBlank()) {
                        val name = displayName(found)
                        // a server without display names still gives a path: an empty one is not an entry
                        if (name.isNotEmpty()) out += Entry(name, found, folder, bytes, modified)
                    }
                }
                event = parser.next()
            }
            return out
        }
    }

    /** "d:href" -> "href" with namespaces off. */
    private fun localName(name: String?): String = name?.substringAfterLast(':').orEmpty()

    /** The text of the element the parser sits on; empty for <d:x/>. */
    private fun text(parser: XmlPullParser): String = parser.nextText()?.trim().orEmpty()

    /**
     * The name shown in a listing: the last segment of the href, percent-decoded (a song title with spaces, "+" or
     * accents comes back readable). The href itself is kept as the server sent it.
     */
    private fun displayName(href: String): String {
        val decoded =
            try {
                URLDecoder.decode(href, "UTF-8")
            } catch (_: IllegalArgumentException) {
                // a stray "%" in a name is not an escape: show the href as it is
                href
            }
        return decoded.trimEnd('/').substringAfterLast('/')
    }

    /** "Mon, 15 Jan 2024 10:00:00 GMT" in epoch millis; 0 when the server sent something else. */
    private fun date(text: String): Long {
        if (text.isEmpty()) return 0L
        return try {
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
            format.timeZone = TimeZone.getTimeZone("GMT")
            format.parse(text)?.time ?: 0L
        } catch (_: Exception) {
            0L
        }
    }
}
