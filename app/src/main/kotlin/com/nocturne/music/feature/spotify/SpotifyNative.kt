/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at https://www.gnu.org/licenses/gpl-3.0.html
 *
 * Ported into Nocturne.
 */
package com.nocturne.music.feature.spotify

import android.util.Log
import com.nocturne.engine.spotify.SpotifyException
import com.nocturne.engine.spotify.SpotifyPlaylistInfo
import com.nocturne.engine.spotify.SpotifyProfile
import com.nocturne.engine.spotify.SpotifyTrack
import com.nocturne.engine.spotify.SpotifyTrackPage
import com.nocturne.music.feature.spotify.auth.Proto
import com.nocturne.music.feature.spotify.auth.SpotifyAuthRequired
import com.nocturne.music.feature.spotify.auth.SpotifyCodeAuth
import com.nocturne.music.feature.spotify.auth.SpotifyFailure
import com.nocturne.music.feature.spotify.auth.proto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.math.BigInteger
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

private const val TAG = "NocturneSpotify"

/** Entries per request of the playlist and collection services. */
private const val PAGE = 300

/** Entries per metadata request; also the size of one emitted page. */
private const val BATCH = 40

/** The library readers stop here, as the reference did (50 pages of 100 songs). */
private const val MAX_ENTRIES = 5_000

private const val DECORATE = "revision,attributes,length,owner,capabilities,status_code"

private const val TRACK_PREFIX = "spotify:track:"
private const val PLAYLIST_PREFIX = "spotify:playlist:"
private const val ALBUM_PREFIX = "spotify:album:"
private const val COLLECTION = "collection"

/** The name the reference gave Liked Songs; the screens show their own localised title anyway. */
private const val LIKED_SONGS_NAME = "Liked Songs"

/** `spotify:image:<40 hex digits>` (the image id of the native services). */
private val SPOTIFY_IMAGE = Regex("spotify:image:[a-fA-F0-9]{40}")

private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

/**
 * The library, the songs and the profile of the signed-in Spotify account, read through Spotify's own services
 * (`spclient.wg.spotify.com`, protobuf) instead of the web player. The endpoints, field numbers and decorations are the
 * ones proven by the previous project's native readers. Failures of the session layer become the engine exceptions the
 * screens already map; nothing here logs tokens, private uris or answer bodies.
 */
internal object SpotifyNative {
    /** The user's playlists, newest first, Liked Songs excluded. */
    suspend fun playlists(): List<SpotifyPlaylistInfo> =
        guarded {
            val user = SpotifyCodeAuth.username()
            val found = LinkedHashMap<String, SpotifyPlaylistInfo>()
            var from = 0
            while (true) {
                val page =
                    Proto(
                        SpotifyCodeAuth.request(
                            "playlist/v2/user/$user/rootlist",
                            query =
                                listOf(
                                    "decorate" to DECORATE,
                                    "from" to from.toString(),
                                    "length" to PAGE.toString(),
                                ),
                        ),
                    )
                val contents = page.message(5) ?: break
                val rows = contents.messages(3)
                // one decoration per row: attributes (2), owner name (5), status code (9, zigzag)
                val decorations = contents.messages(4)
                rows.forEachIndexed { index, row ->
                    val uri = row.text(1) ?: return@forEachIndexed
                    if (!uri.startsWith(PLAYLIST_PREFIX)) return@forEachIndexed
                    val decoration = decorations.getOrNull(index)
                    val status = decoration?.number(9)?.let(::unZigZag) ?: 0
                    if (status in 400..599) return@forEachIndexed
                    val attributes = decoration?.message(2)
                    found.putIfAbsent(
                        uri,
                        SpotifyPlaylistInfo(
                            uri = uri,
                            name = attributes?.text(1)?.takeIf(String::isNotBlank) ?: "Playlist",
                            owner = decoration?.text(5)?.takeIf(String::isNotBlank),
                            coverUrl = imageFromPlaylist(attributes),
                        ),
                    )
                }
                from += rows.size
                val total = page.number(2) ?: from
                if (rows.isEmpty() || from >= total) break
            }
            found.values.toList()
        }

    /** Pages of a playlist, or of Liked Songs for [SpotifyPlaylistInfo.LIKED_SONGS_URI]. */
    fun tracks(uri: String): Flow<SpotifyTrackPage> =
        flow {
            guarded {
                when {
                    uri == SpotifyPlaylistInfo.LIKED_SONGS_URI -> this@flow.likedPages()
                    uri.startsWith(PLAYLIST_PREFIX) -> this@flow.playlistPages(uri.substringAfterLast(':'))
                    else -> throw SpotifyException.Failed("not a playlist")
                }
            }
        }

    /** Name, username and avatar of the signed-in account; null when it cannot be read. */
    suspend fun profile(): SpotifyProfile? =
        guarded {
            val username = SpotifyCodeAuth.username()
            val text =
                SpotifyCodeAuth.request(
                    "user-profile-view/v3/profile/$username",
                    query = listOf("playlist_limit" to "0", "artist_limit" to "0"),
                    contentType = "application/json",
                ).decodeToString()
            val parsed = readProfile(username, text)
            if (parsed == null) Log.w(TAG, "profile answer not recognised")
            parsed
        }

    // ---------------------------------------------------------------- playlists

    private suspend fun FlowCollector<SpotifyTrackPage>.playlistPages(id: String) {
        var from = 0
        var collected = 0
        var first = true
        var name: String? = null
        var cover: String? = null
        var total: Int? = null
        // songs waiting for a full batch; a page of 300 leaves 20 behind
        val pending = ArrayList<String>(BATCH)
        while (collected + pending.size < MAX_ENTRIES) {
            val page =
                Proto(
                    SpotifyCodeAuth.request(
                        "playlist/v2/playlist/$id",
                        query =
                            listOf(
                                "from" to from.toString(),
                                "length" to PAGE.toString(),
                                "decorate" to DECORATE,
                            ),
                    ),
                )
            total = page.number(2) ?: total
            if (first) {
                // the playlist's own attributes (3): name (1), pictures (13) and picture id (3)
                val attributes = page.message(3)
                name = attributes?.text(1)?.takeIf(String::isNotBlank)
                cover = imageFromPlaylist(attributes)
            }
            val rows = page.message(5)?.messages(3).orEmpty()
            if (rows.isEmpty()) {
                // an empty playlist still tells the screen its header and length
                if (first) {
                    emit(SpotifyTrackPage(name = name, coverUrl = cover, total = total, tracks = emptyList(), received = 0))
                }
                break
            }
            first = false
            from += rows.size
            for (row in rows) {
                val uri = row.text(1) ?: continue
                if (!uri.startsWith(TRACK_PREFIX)) continue
                if (collected + pending.size >= MAX_ENTRIES) break
                pending += uri
                if (pending.size < BATCH) continue
                emit(batchPage(pending.toList(), name, cover, total))
                // the header travels with the first page only
                name = null
                cover = null
                collected += pending.size
                pending.clear()
            }
            if (total != null && from >= total) break
        }
        if (pending.isNotEmpty()) emit(batchPage(pending.toList(), name, cover, total))
    }

    // ---------------------------------------------------------------- Liked Songs

    private suspend fun FlowCollector<SpotifyTrackPage>.likedPages() {
        val uris = likedUris()
        if (uris.isEmpty()) {
            emit(
                SpotifyTrackPage(
                    name = LIKED_SONGS_NAME,
                    coverUrl = SpotifyPlaylistInfo.LIKED_SONGS_IMAGE,
                    total = 0,
                    tracks = emptyList(),
                    received = 0,
                ),
            )
            return
        }
        var first = true
        for (chunk in uris.chunked(BATCH)) {
            emit(
                batchPage(
                    chunk,
                    if (first) LIKED_SONGS_NAME else null,
                    if (first) SpotifyPlaylistInfo.LIKED_SONGS_IMAGE else null,
                    uris.size,
                ),
            )
            first = false
        }
    }

    /** The track uris of the collection, newest addition first; removals are honoured as the reference did. */
    private suspend fun likedUris(): List<String> {
        val user = SpotifyCodeAuth.username()
        val found = LinkedHashMap<String, Long>()
        val seen = HashSet<String>()
        var cursor = ""
        while (seen.add(cursor)) {
            val body =
                proto {
                    writeString(1, user)
                    writeString(2, COLLECTION)
                    writeString(3, cursor)
                    writeInt32(4, PAGE)
                }
            val page =
                Proto(
                    SpotifyCodeAuth.request(
                        "collection/v2/paging",
                        body = body,
                        contentType = "application/vnd.collection-v2.spotify.proto",
                    ),
                )
            page.messages(1).forEach rowLoop@{ row ->
                val uri = row.text(1) ?: return@rowLoop
                if (!uri.startsWith(TRACK_PREFIX)) return@rowLoop
                // 2 = added timestamp, 3 = 1 for a removed entry
                if (row.number(3) == 1) {
                    found.remove(uri)
                } else {
                    found[uri] = row.long(2) ?: row.number(2)?.toLong() ?: 0L
                }
            }
            cursor = page.text(2).orEmpty()
            if (cursor.isEmpty() || found.size >= MAX_ENTRIES) break
        }
        return found.entries.sortedByDescending { it.value }.map { it.key }.take(MAX_ENTRIES)
    }

    // ---------------------------------------------------------------- metadata

    /** One page of songs: the decoded ones in request order, the rest counted as skipped. */
    private suspend fun batchPage(uris: List<String>, name: String?, cover: String?, total: Int?): SpotifyTrackPage {
        val byUri = metadata(uris)
        val tracks = uris.mapNotNull(byUri::get)
        return SpotifyTrackPage(
            name = name,
            coverUrl = cover,
            total = total,
            tracks = tracks,
            skipped = uris.size - tracks.size,
            received = uris.size,
        )
    }

    private suspend fun metadata(uris: List<String>): Map<String, SpotifyTrack> {
        if (uris.isEmpty()) return emptyMap()
        val body =
            proto {
                uris.forEach { uri ->
                    writeByteArray(
                        2,
                        proto {
                            writeString(1, uri)
                            // the track extension of the metadata service
                            writeByteArray(2, proto { writeEnum(1, 10) })
                        },
                    )
                }
            }
        val response = Proto(SpotifyCodeAuth.request("extended-metadata/v0/extended-metadata", body = body))
        val byUri = LinkedHashMap<String, SpotifyTrack>()
        response.messages(2).forEach arrayLoop@{ array ->
            val providerStatus = array.message(1)?.number(1) ?: 0
            if (providerStatus != 0 && providerStatus != 200) return@arrayLoop
            array.messages(3).forEach extensionLoop@{ extension ->
                val status = extension.message(1)?.number(1) ?: 0
                if (status != 0 && status != 200) return@extensionLoop
                val uri = extension.text(2) ?: return@extensionLoop
                val raw = extension.message(3)?.bytes(2) ?: return@extensionLoop
                val track = runCatching { Proto(raw) }.getOrNull() ?: return@extensionLoop
                decodeTrack(track, uri)?.let { byUri[uri] = it }
            }
        }
        return byUri
    }

    private fun decodeTrack(track: Proto, uri: String): SpotifyTrack? {
        val title = track.text(2)?.takeIf(String::isNotBlank) ?: return null
        val album = track.message(3)
        return SpotifyTrack(
            title = title,
            artists = track.messages(4).mapNotNull { it.text(2)?.takeIf(String::isNotBlank) },
            album = album?.text(2)?.takeIf(String::isNotBlank),
            // field 7 is a zigzag varint of milliseconds
            durationMs = track.number(7)?.let(::unZigZag)?.let { it.toLong() }?.takeIf { it > 0 },
            uri = uri.takeIf { it.startsWith(TRACK_PREFIX) } ?: gid(track.bytes(1))?.let { TRACK_PREFIX + it },
            albumUri = gid(album?.bytes(1))?.let { ALBUM_PREFIX + it },
            coverUrl = imageFromMetadataAlbum(album),
        )
    }

    // ---------------------------------------------------------------- images and ids

    private fun imageFromPlaylist(attributes: Proto?): String? {
        attributes ?: return null
        attributes.messages(13).firstNotNullOfOrNull { imageUrl(it.text(2)) }?.let { return it }
        val image = attributes.bytes(3) ?: return null
        return if (image.size == 20) "https://i.scdn.co/image/${image.hex()}" else imageUrl(image.decodeToString())
    }

    private fun imageFromMetadataAlbum(album: Proto?): String? {
        album ?: return null
        val images = album.message(17)?.messages(1).orEmpty() + album.messages(9)
        return images
            .sortedByDescending { it.number(3)?.let(::unZigZag) ?: 0 }
            .firstNotNullOfOrNull { image ->
                image.bytes(1)?.takeIf { it.size == 20 }?.let { "https://i.scdn.co/image/${it.hex()}" }
            }
    }

    private fun imageUrl(value: String?): String? =
        when {
            value == null -> null
            value.matches(SPOTIFY_IMAGE) -> "https://i.scdn.co/image/${value.substringAfterLast(':')}"
            value.startsWith("https://i.scdn.co/image/") || value.startsWith("https://mosaic.scdn.co/") -> value
            else -> null
        }

    /** The 22 character base62 track id of a 16 byte gid. */
    private fun gid(bytes: ByteArray?): String? {
        val raw = bytes?.takeIf { it.size == 16 } ?: return null
        var value = BigInteger(1, raw)
        val base = BigInteger.valueOf(62)
        val encoded = StringBuilder()
        while (value.signum() != 0) {
            val pair = value.divideAndRemainder(base)
            encoded.append(BASE62[pair[1].toInt()])
            value = pair[0]
        }
        return encoded.reverse().toString().padStart(22, '0')
    }

    private fun unZigZag(value: Int) = (value ushr 1) xor -(value and 1)

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }

    // ---------------------------------------------------------------- profile

    private fun readProfile(username: String, text: String): SpotifyProfile? {
        val root = runCatching { JSON.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val node = root.objectAt("profile") ?: root
        val name =
            listOf("display_name", "displayName", "name")
                .firstNotNullOfOrNull { key -> node.stringAt(key)?.trim()?.takeIf(String::isNotBlank) }
        val avatar =
            listOf("image_url", "imageUrl", "avatar_url", "picture")
                .firstNotNullOfOrNull { key -> profileImage(node[key]) }
                ?: (node["images"] as? JsonArray)?.firstNotNullOfOrNull(::profileImage)
        if (name == null && avatar == null) return null
        return SpotifyProfile(name = name, username = username, avatarUrl = avatar)
    }

    private fun JsonObject.objectAt(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.stringAt(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun profileImage(element: JsonElement?): String? =
        when (element) {
            is JsonPrimitive -> element.takeIf { it.isString }?.content?.let(::profileImageUrl)
            is JsonObject ->
                listOf("url", "uri", "image_url").firstNotNullOfOrNull { key ->
                    (element[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(::profileImageUrl)
                }
            else -> null
        }

    private fun profileImageUrl(value: String): String? {
        val url = if (value.matches(SPOTIFY_IMAGE)) "https://i.scdn.co/image/${value.substringAfterLast(':')}" else value
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() ?: return null
        return url.takeIf { it.startsWith("https://") && (host == "scdn.co" || host.endsWith(".scdn.co")) }
    }

    // ---------------------------------------------------------------- failures

    /**
     * Runs [block] and turns the session layer's own failures into the engine's, so every screen keeps one vocabulary.
     * Cancellation is never swallowed.
     */
    private suspend fun <T> guarded(block: suspend () -> T): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpotifyException) {
            throw e
        } catch (e: SpotifyAuthRequired) {
            throw SpotifyException.SignInExpired()
        } catch (e: SpotifyFailure) {
            throw spotifyFailure(e)
        } catch (e: IOException) {
            throw networkFailure(e)
        } catch (e: Exception) {
            throw SpotifyException.Failed(e.message ?: e.javaClass.simpleName, e)
        }

    private fun spotifyFailure(e: SpotifyFailure): SpotifyException =
        when {
            e.status == 401 -> SpotifyException.SignInExpired()
            e.status == 429 -> SpotifyException.Busy()
            e.status == null && offline(e) -> SpotifyException.Offline(e)
            else -> SpotifyException.Failed(e.message ?: "Spotify request failed", e)
        }

    private fun networkFailure(e: IOException): SpotifyException =
        if (offline(e)) SpotifyException.Offline(e) else SpotifyException.Failed(e.message ?: "network", e)

    /** Connection trouble of the transport, which reports it without a status. */
    private fun offline(e: Throwable): Boolean {
        var current: Throwable? = e
        var depth = 0
        while (current != null && depth < 4) {
            when (current) {
                is UnknownHostException, is ConnectException, is NoRouteToHostException, is SocketTimeoutException -> return true
                is SpotifyFailure -> if (current.status == null && current.message?.contains("connection unavailable") == true) return true
            }
            current = current.cause
            depth++
        }
        return e.message?.contains("connection unavailable") == true
    }

    private const val BASE62 = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
}
