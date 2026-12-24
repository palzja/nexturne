package com.nocturne.music.playback.jiosaavn

import android.util.Log
import com.nocturne.engine.model.AudioFormat
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.max

/**
 * JioSaavn as a higher-bitrate stream source (ported from ReChord's JioSaavnService/Source): the catalogue states
 * whether a 320 kbps rendition exists, and the CDN URL is rewritten to it only then. Asked only when the streaming
 * quality is High; anything not found falls back to YouTube. No account and no library.
 */
object JioSaavn {
    private const val TAG = "NocturneSaavn"
    private const val BASE_URL = "https://www.jiosaavn.com/api.php"
    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"

    private val json = Json { isLenient = true; ignoreUnknownKeys = true; explicitNulls = false }

    @Volatile private var client: HttpClient? = null

    /** Uses the app's OkHttp client (proxy, timeouts, TLS), like InnerTubeX does. */
    fun init(http: OkHttpClient) {
        if (client != null) return
        client =
            HttpClient(OkHttp) {
                install(ContentNegotiation) { json(json) }
                install(HttpTimeout) {
                    requestTimeoutMillis = 3_500
                    connectTimeoutMillis = 2_500
                    socketTimeoutMillis = 3_500
                }
                defaultRequest {
                    url(BASE_URL)
                    headers.append(HttpHeaders.Accept, "application/json")
                    headers.append(HttpHeaders.UserAgent, BROWSER_UA)
                    headers.append("X-Forwarded-For", "49.36.0.1")
                    headers.append("X-Real-IP", "49.36.0.1")
                    headers.append("Accept-Language", "en-IN,en;q=0.9")
                    headers.append(HttpHeaders.Cookie, "explicit_content=1")
                }
                expectSuccess = false
                engine { preconfigured = http }
            }
    }

    @Serializable
    internal data class RawArtist(val name: String = "")

    @Serializable
    internal data class RawArtistMap(@SerialName("primary_artists") val primaryArtists: List<RawArtist> = emptyList())

    @Serializable
    internal data class RawMoreInfo(
        val album: String = "",
        @SerialName("encrypted_media_url") val encryptedMediaUrl: String = "",
        val duration: String = "",
        @SerialName("320kbps") val has320: String = "",
        val artistMap: RawArtistMap = RawArtistMap(),
    ) {
        val supports320: Boolean get() = has320.equals("true", ignoreCase = true)
    }

    @Serializable
    internal data class RawSong(
        val id: String = "",
        val title: String = "",
        @SerialName("explicit_content") val explicitContent: String = "",
        @SerialName("more_info") val moreInfo: RawMoreInfo = RawMoreInfo(),
    ) {
        val isExplicit: Boolean get() = explicitContent == "1" || explicitContent.equals("true", ignoreCase = true)
        val durationSec: Int? get() = moreInfo.duration.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
        val artists: List<String> get() = moreInfo.artistMap.primaryArtists.map { it.name }.filter { it.isNotBlank() }
    }

    @Serializable
    internal data class RawSearchResponse(val results: List<RawSong> = emptyList())

    /**
     * The best stream this song really has: the URL is rewritten to the 320 kbps file only when the catalogue says
     * that rendition exists; an unrecognised URL keeps its own size and no bitrate claim. Null when blank.
     */
    internal fun selectBestStream(decryptedUrl: String, supports320: Boolean): Pair<String, Int?>? {
        if (decryptedUrl.isBlank()) return null
        val rendition =
            Regex("_(48|96|160|320)\\.(mp4|aac|mp3)(?=[?#]|$)", RegexOption.IGNORE_CASE).find(decryptedUrl)
                ?: return decryptedUrl to null
        val offered = rendition.groupValues[1].toInt()
        if (!supports320) return decryptedUrl to offered
        val ext = rendition.groupValues[2]
        return decryptedUrl.replaceRange(rendition.range, "_320.$ext") to 320
    }

    internal fun decrypt(encryptedUrl: String): String {
        if (encryptedUrl.isBlank()) return ""
        return try {
            val key = SecretKeySpec("38346591".toByteArray(Charsets.UTF_8), "DES")
            val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, key)
            val bytes = cipher.doFinal(Base64.getDecoder().decode(encryptedUrl.trim()))
            String(bytes, Charsets.UTF_8).trim()
        } catch (e: Exception) {
            Log.w(TAG, "URL decryption failed: ${e.message}")
            ""
        }
    }

    /**
     * The closest catalogue row to the song: the title as whole words, an artist in common, length within
     * max(3 s, 2 %), no version word the original lacks; uncensored rows first, then closest length.
     */
    internal fun bestMatch(candidates: List<RawSong>, title: String, artists: List<String>, durationSec: Int): RawSong? {
        val wanted = words(cleanTitle(title))
        if (wanted.isEmpty()) return null
        val originalWords = words(title)
        val artistsLower = artists.map { it.lowercase() }.filter { it.isNotBlank() }
        val tolerance = max(3.0, durationSec * 0.02)
        return candidates
            .filter { c ->
                val d = c.durationSec ?: return@filter false
                if (abs(d - durationSec) > tolerance) return@filter false
                val tw = words(c.title)
                if (!containsWords(tw, wanted)) return@filter false
                if (BANNED.any { it in tw && it !in originalWords }) return@filter false
                val hay = c.artists.joinToString(" ").lowercase()
                hay.isNotEmpty() && artistsLower.any { hay.contains(it) || it.contains(hay) }
            }
            .sortedWith(compareByDescending<RawSong> { it.isExplicit }.thenBy { abs((it.durationSec ?: 0) - durationSec) })
            .firstOrNull()
    }

    /** The 320 kbps (or best available) stream of [title], or null when nothing matches or the lookup fails. */
    suspend fun find(title: String, artists: List<String>, durationSec: Int?): AudioFormat? {
        val c = client ?: return null
        if (durationSec == null || durationSec <= 0) return null
        val query = (cleanTitle(title) + " " + (artists.firstOrNull() ?: "")).trim()
        if (query.isBlank()) return null
        try {
            val res =
                c.get("") {
                    parameter("__call", "search.getResults")
                    parameter("_format", "json")
                    parameter("_marker", "0")
                    parameter("api_version", "4")
                    parameter("ctx", "android")
                    parameter("q", query)
                    parameter("p", "1")
                    parameter("n", "10")
                }
            if (res.status != HttpStatusCode.OK) return null
            val found = json.decodeFromString<RawSearchResponse>(res.bodyAsText()).results
            val pick = bestMatch(found, title, artists, durationSec) ?: return null
            val det =
                c.get("") {
                    parameter("__call", "song.getDetails")
                    parameter("_format", "json")
                    parameter("_marker", "0")
                    parameter("api_version", "4")
                    parameter("ctx", "android")
                    parameter("pids", pick.id)
                }
            if (det.status != HttpStatusCode.OK) return null
            val root = json.parseToJsonElement(det.bodyAsText()) as? JsonObject ?: return null
            // song.getDetails answers with a map keyed by the id, or a {"songs":[...]} envelope; read both
            val songElement = (root["songs"] as? JsonArray)?.firstOrNull() ?: root.values.firstOrNull { it is JsonObject } ?: return null
            val raw = json.decodeFromJsonElement(RawSong.serializer(), songElement)
            val (url, kbps) = selectBestStream(decrypt(raw.moreInfo.encryptedMediaUrl), raw.moreInfo.supports320) ?: return null
            val ext = url.substringBefore('?').substringAfterLast('.', "").lowercase()
            val mime = if (ext == "mp3") "audio/mpeg" else "audio/mp4"
            return AudioFormat(
                itag = if (mime == "audio/mpeg") 139 else 140,
                mimeType = mime,
                bitrate = (kbps ?: 0) * 1000,
                url = url,
                contentLength = null,
                sampleRate = null,
                channels = 2,
                quality = null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "lookup failed: ${e.message}")
            return null
        }
    }

    private val BANNED =
        setOf(
            "live", "remix", "rmx", "cover", "karaoke", "instrumental", "sped", "slowed", "nightcore", "reverb", "acoustic", "mix", "dj",
            "extended", "mashup", "medley", "loop", "hour", "8d", "reaction", "tutorial", "minus",
        )

    /** Title without bracket parts. */
    private fun cleanTitle(t: String): String {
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

    private fun words(t: String): List<String> =
        t.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }

    /** [needle] appears in [hay] as consecutive whole words. */
    private fun containsWords(hay: List<String>, needle: List<String>): Boolean {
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
}
