package com.nocturne.music.feature.spotify

import android.util.Log
import com.nocturne.engine.spotify.SpotifyException
import com.nocturne.engine.spotify.SpotifyTrack
import com.nocturne.music.feature.spotify.auth.Proto
import com.nocturne.music.feature.spotify.auth.SpotifyAuthRequired
import com.nocturne.music.feature.spotify.auth.SpotifyCodeAuth
import com.nocturne.music.feature.spotify.auth.SpotifyFailure
import com.nocturne.music.feature.spotify.auth.proto
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.util.Locale
import java.util.UUID

/**
 * The Spotify catalogue asks the animated covers need (FEATURES 20): a song search and a Canvas clip lookup, both over
 * the signed-in native session (protobuf on `spclient.wg.spotify.com`). Nothing here plays Spotify audio: the search
 * only has to give `CanvasMatch` enough to accept or reject a candidate, and the clip address is downloaded by the
 * canvas feature.
 */
internal object SpotifyCatalog {
    private const val TAG = "NocturneSpotify"

    /** Spotify accepts at most 40 track URIs in one extended-metadata request. */
    private const val METADATA_CHUNK = 40

    /** Canvas `type` values that are a looping vertical video (the cover-shaped clips). */
    private val videoTypes = setOf(1, 2, 3)

    /** One search result: the search fields first, the extended-metadata fields filled in afterwards. */
    private class Hit(val uri: String, val title: String, val artists: List<String>)

    /** The fields of one track's extended metadata; every part is optional in Spotify's answer. */
    private class Meta(val artists: List<String>, val album: String?, val durationMs: Long?, val coverUrl: String?)

    /**
     * Catalogue search, enriched with album, duration and cover so a song can be matched; empty on any failure.
     *
     * Throws [SpotifyException.SignInExpired] when no account is connected (the caller must be able to tell "signed
     * out" from "this song has no canvas"); that exception is passed through instead of being turned into an empty
     * list.
     */
    suspend fun searchTracks(term: String, limit: Int = 10): List<SpotifyTrack> {
        val wanted = term.trim()
        if (wanted.isEmpty() || limit <= 0) return emptyList()
        if (!SpotifyCodeAuth.isConnected()) throw SpotifyException.SignInExpired()
        val hits =
            try {
                search(wanted, limit)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: SpotifyException) {
                if (failure is SpotifyException.SignInExpired) throw failure
                // a catalogue answer we could not get is "no canvas" for the caller, not an error screen
                Log.w(TAG, "search failed: " + failure.javaClass.simpleName)
                return emptyList()
            }
        if (hits.isEmpty()) return emptyList()
        val uris = hits.map(Hit::uri)
        val metadata =
            try {
                withMetadata(uris)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: SpotifyException) {
                if (failure is SpotifyException.SignInExpired) throw failure
                // album, length and cover only sharpen the match: the search answer is still usable without them
                Log.w(TAG, "album data failed: " + failure.javaClass.simpleName)
                emptyMap<String, Meta>()
            }
        return hits.map { hit -> toTrack(hit, metadata[hit.uri]) }
    }

    /**
     * The looping Canvas clip of a track, or null when the track has none.
     *
     * Only sign-in, rate-limit and network failures are raised; an unusable answer means "no canvas".
     */
    suspend fun canvasUrl(trackUri: String): String? {
        if (!trackUri.startsWith("spotify:track:")) return null
        if (!SpotifyCodeAuth.isConnected()) throw SpotifyException.SignInExpired()
        val request = proto { writeByteArray(1, proto { writeString(1, trackUri) }) }
        val bytes =
            try {
                SpotifyCodeAuth.request("canvaz-cache/v0/canvases", body = request)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: SpotifyFailure) {
                throw mapFailure(failure)
            } catch (failure: IOException) {
                throw SpotifyException.Offline(failure)
            } catch (failure: Exception) {
                throw SpotifyException.Failed(failure.message ?: "Spotify Canvas request failed.", failure)
            }
        return runCatching { firstClip(bytes) }
            .onFailure { Log.w(TAG, "canvas answer could not be read: " + it.javaClass.simpleName) }
            .getOrNull()
    }

    // ---------------------------------------------------------------- search

    /** The track entities of `searchview/v3/search`, distinct by URI, at most [limit]. */
    private suspend fun search(term: String, limit: Int): List<Hit> {
        val query =
            listOf(
                "query" to term,
                "locale" to Locale.getDefault().toLanguageTag(),
                "entity_types" to "track",
                "limit" to limit.toString(),
                "page_token" to "",
                "album_states" to "live,prerelease",
                "request_id" to UUID.randomUUID().toString(),
                "timestamp" to System.currentTimeMillis().toString(),
            )
        val bytes =
            try {
                SpotifyCodeAuth.request("searchview/v3/search", query = query, contentType = "application/protobuf")
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: SpotifyFailure) {
                throw mapFailure(failure)
            } catch (failure: IOException) {
                throw SpotifyException.Offline(failure)
            } catch (failure: Exception) {
                throw SpotifyException.Failed(failure.message ?: "Spotify search failed.", failure)
            }
        val hits =
            runCatching {
                Proto(bytes).messages(1).mapNotNull { entity ->
                    val uri = entity.text(1)?.takeIf { it.startsWith("spotify:track:") } ?: return@mapNotNull null
                    val title = entity.text(2)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                    val track = entity.message(5)
                    // 3..4 are the states Spotify marks a track unusable (no playable metadata)
                    if ((track?.number(14) ?: 0) in 3..4) return@mapNotNull null
                    val artists =
                        track?.messages(4)?.mapNotNull { it.text(2)?.takeIf(String::isNotBlank) }.orEmpty()
                    Hit(uri, title, artists)
                }
            }.getOrElse { failure ->
                Log.w(TAG, "search answer could not be read: " + failure.javaClass.simpleName)
                return emptyList()
            }
        return hits.distinctBy(Hit::uri).take(limit)
    }

    // ---------------------------------------------------------------- extended metadata

    /** Album, length and cover of the given URIs, 40 per request; missing entries are simply absent from the map. */
    private suspend fun withMetadata(uris: List<String>): Map<String, Meta> {
        val found = HashMap<String, Meta>(uris.size)
        for (chunk in uris.distinct().chunked(METADATA_CHUNK)) {
            val body =
                proto {
                    chunk.forEach { uri ->
                        writeByteArray(
                            2,
                            proto {
                                writeString(1, uri)
                                writeByteArray(2, proto { writeEnum(1, 10) })
                            },
                        )
                    }
                }
            val bytes =
                try {
                    SpotifyCodeAuth.request("extended-metadata/v0/extended-metadata", body = body)
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: SpotifyFailure) {
                    throw mapFailure(failure)
                } catch (failure: IOException) {
                    throw SpotifyException.Offline(failure)
                } catch (failure: Exception) {
                    throw SpotifyException.Failed(failure.message ?: "Spotify metadata request failed.", failure)
                }
            runCatching { readMetadata(bytes) }
                .onFailure { Log.w(TAG, "metadata answer could not be read: " + it.javaClass.simpleName) }
                .getOrNull()
                ?.let(found::putAll)
        }
        if (found.size < uris.distinct().size) {
            Log.d(TAG, "album data for " + found.size + " of " + uris.distinct().size + " songs")
        }
        return found
    }

    private fun readMetadata(bytes: ByteArray): Map<String, Meta> {
        val result = HashMap<String, Meta>()
        Proto(bytes).messages(2).forEach arrayLoop@{ array ->
            // a provider that answered with an error has no usable extensions
            val providerStatus = array.message(1)?.number(1) ?: 0
            if (providerStatus != 0 && providerStatus != 200) return@arrayLoop
            array.messages(3).forEach extensionLoop@{ extension ->
                val status = extension.message(1)?.number(1) ?: 0
                if (status != 0 && status != 200) return@extensionLoop
                val uri = extension.text(2) ?: return@extensionLoop
                if (!uri.startsWith("spotify:track:")) return@extensionLoop
                val rawTrack = extension.message(3)?.bytes(2) ?: return@extensionLoop
                val track = runCatching { Proto(rawTrack) }.getOrNull() ?: return@extensionLoop
                // a record without a name cannot be matched to the playing song
                if (track.text(2)?.isNotBlank() != true) return@extensionLoop
                val album = track.message(3)
                val artists = track.messages(4).mapNotNull { it.text(2)?.takeIf(String::isNotBlank) }
                val durationMs = track.number(7)?.let(::unZigZag)?.toLong()?.takeIf { time -> time > 0 }
                // the album name is what CanvasMatch compares; the album record carries no URI this parser reads
                val albumName = album?.text(2)?.takeIf(String::isNotBlank)
                result[uri] = Meta(artists, albumName, durationMs, coverOf(album))
            }
        }
        return result
    }

    /** The widest 20-byte album image hash as an `i.scdn.co` address. */
    private fun coverOf(album: Proto?): String? {
        album ?: return null
        val images = album.message(17)?.messages(1).orEmpty() + album.messages(9)
        return images
            .sortedByDescending { it.number(3)?.let(::unZigZag) ?: 0 }
            .firstNotNullOfOrNull { image ->
                image.bytes(1)?.takeIf { it.size == 20 }?.let { hash -> "https://i.scdn.co/image/" + hash.hex() }
            }
    }

    /** A search hit plus whatever the metadata added: title and artists stay the ones the search ranked. */
    private fun toTrack(hit: Hit, meta: Meta?): SpotifyTrack =
        SpotifyTrack(
            title = hit.title,
            artists = hit.artists.ifEmpty { meta?.artists.orEmpty() },
            album = meta?.album,
            durationMs = meta?.durationMs,
            uri = hit.uri,
            // the proven metadata parser reads the album name and image only, so no album URI is claimed
            albumUri = null,
            coverUrl = meta?.coverUrl,
        )

    // ---------------------------------------------------------------- canvas

    /** The first clip with an `.mp4` address and a looping-video type. */
    private fun firstClip(bytes: ByteArray): String? =
        Proto(bytes).messages(1).firstNotNullOfOrNull { canvas ->
            val url = canvas.text(2)?.takeIf { it.contains(".mp4") } ?: return@firstNotNullOfOrNull null
            url.takeIf { (canvas.number(4) ?: 0) in videoTypes }
        }

    // ---------------------------------------------------------------- helpers

    /** The auth failures in the terms the animated-cover feature already handles. */
    private fun mapFailure(failure: SpotifyFailure): SpotifyException =
        when {
            failure is SpotifyAuthRequired -> SpotifyException.SignInExpired()
            failure.status == 401 -> SpotifyException.SignInExpired()
            failure.status == 429 -> SpotifyException.Busy()
            // the transport reports a connection problem without a status
            failure.status == null -> SpotifyException.Offline(failure)
            else -> SpotifyException.Failed(failure.message ?: "Spotify request failed.", failure)
        }

    /** Protobuf `sint32` (durations, image widths, playlist entry statuses). */
    private fun unZigZag(value: Int) = (value ushr 1) xor -(value and 1)

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
