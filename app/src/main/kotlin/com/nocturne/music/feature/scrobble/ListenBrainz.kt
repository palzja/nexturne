package com.nocturne.music.feature.scrobble

import android.util.Log
import com.nocturne.engine.lyrics.HttpAnswer
import com.nocturne.engine.lyrics.LyricsHttp
import com.nocturne.music.AppGraph
import com.nocturne.music.core.settings.Pref
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Sends the user's listens to ListenBrainz when they turned it on and pasted a token there.
 *
 * The caller decides when a listen is worth reporting: it must check [com.nocturne.music.feature.playback.PlaybackPrefs.PauseListenHistory]
 * before calling [submit], because "pause listen history" means the listen never leaves the phone, scrobbling included.
 *
 * There is no offline queue on purpose. A scrobble that reaches the service hours later is worse than one that never
 * arrives: it rewrites the user's statistics at the wrong moment in the day and makes the listening history of two
 * devices disagree. The app keeps its own history in the database anyway, so a dropped listen is not lost to Nocturne.
 *
 * The token is a plain preference rather than a Keystore secret because it is a public API token that the user can see
 * and revoke on the service's own settings page; there is no password to protect beyond the value itself, and keeping it
 * in the same store as the rest of the settings lets the backup include it when the user asks for that.
 */
internal object ListenBrainz {
    /** The two preferences the settings page shows; the main agent registers these keys for backup. */
    val Enabled = Pref.bool("scrobble_listenbrainz", false)

    /** The user's ListenBrainz API token as pasted, or "" when they never pasted one. */
    val Token = Pref.string("scrobble_listenbrainz_token", "")

    /** True when the user turned it on and pasted a token: the only state in which playback calls [submit]. */
    fun active(graph: AppGraph): Boolean = graph.prefs.now(Enabled) && graph.prefs.now(Token).isNotBlank()

    /**
     * Sends one listen for [songId]: [startedAtMs] is when the song started (wall clock) and [playedMs] how long it really
     * played. Fire and forget from the caller's point of view: a listen that cannot be built or sent is dropped, never
     * queued and never thrown at the caller.
     */
    suspend fun submit(graph: AppGraph, songId: String, startedAtMs: Long, playedMs: Long) {
        val token = graph.prefs.now(Token).trim()
        // the caller checks both, but a switch turned off while a listen was in flight must still stop it
        if (token.isEmpty() || !graph.prefs.now(Enabled)) return
        // a start of zero is a broken caller, not a song played in 1970: the service would file it under the epoch
        if (startedAtMs <= 0) return
        // a listen is only meaningful from 30 s of real playing on, the same rule PlayTracker stores a play with
        if (playedMs < MIN_PLAY_MS) return
        // songs on the phone have their own rows, so local files are submitted like any other; a missing row is the only
        // thing that stops a listen, because then there is no name to send
        val song = runCatching { graph.db.songs().get(songId) }.getOrNull() ?: return
        if (song.title.isBlank() || song.artistNames.isBlank()) return
        // the service calls a listen half heard "incomplete"; the app's own rule is the 30 s above, and this half keeps a
        // skipped-through song from being filed as played to the end
        val durationMs = song.durationSec?.takeIf { it > 0 }?.toLong()?.times(1000)
        if (durationMs != null && playedMs < durationMs / 2) return

        val body =
            buildJsonObject {
                put("listen_type", "single")
                putJsonArray("payload") {
                    addJsonObject {
                        put("listened_at", startedAtMs / 1000)
                        putJsonObject("track_metadata") {
                            put("artist_name", song.artistNames)
                            put("track_name", song.title)
                            song.albumTitle?.takeIf { it.isNotBlank() }?.let { put("release_name", it) }
                            if (durationMs != null) {
                                putJsonObject("additional_info") { put("duration_ms", durationMs) }
                            }
                        }
                    }
                }
            }

        val answer =
            try {
                http(graph).post(
                    SUBMIT_URL,
                    body.toString(),
                    "application/json",
                    mapOf("Authorization" to "Token $token"),
                    callTimeoutMs = CALL_MS,
                    connectTimeoutMs = CONNECT_MS,
                )
            } catch (e: CancellationException) {
                // stopping the coroutine is not a failure, and swallowing it would break structured concurrency
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "listen for $songId dropped: ${e.javaClass.simpleName}")
                return
            }
        // the token itself is never logged: only the song and what the service said about it
        when (answer) {
            is HttpAnswer.Ok -> Unit
            is HttpAnswer.Miss -> Log.w(TAG, "listen for $songId refused: HTTP ${answer.code}")
            is HttpAnswer.Fail -> Log.w(TAG, "listen for $songId not sent: ${answer.reason}")
        }
    }

    /**
     * Checks a token by asking the service who it belongs to; the settings page uses the answer as confirmation. Null
     * covers every way this can fail (bad token, no network, a body that is not the expected JSON), because the page only
     * needs "this token works and belongs to this user" or nothing.
     */
    suspend fun whoami(graph: AppGraph, token: String): String? {
        val value = token.trim()
        if (value.isEmpty()) return null
        val answer =
            try {
                http(graph).get(
                    VALIDATE_URL,
                    mapOf("Authorization" to "Token $value"),
                    callTimeoutMs = CALL_MS,
                    connectTimeoutMs = CONNECT_MS,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "token check dropped: ${e.javaClass.simpleName}")
                return null
            }
        if (answer !is HttpAnswer.Ok) {
            if (answer is HttpAnswer.Fail) Log.w(TAG, "token check not sent: ${answer.reason}")
            return null
        }
        val root = runCatching { json.parseToJsonElement(answer.body) }.getOrNull() as? JsonObject ?: return null
        val valid = (root["valid"] as? JsonPrimitive)?.booleanOrNull == true
        if (!valid) return null
        return (root["user_name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    private val json = Json { isLenient = true }

    /**
     * One [LyricsHttp] for the process: it derives its own short-timeout callers from [AppGraph.http], so building it per
     * call would build a fresh set of OkHttp clients for nothing. A second OkHttpClient is never created here.
     */
    @Volatile private var httpInstance: LyricsHttp? = null

    private fun http(graph: AppGraph): LyricsHttp =
        httpInstance ?: synchronized(this) {
            httpInstance ?: LyricsHttp(graph.http, LyricsHttp.ANDROID_UA).also { httpInstance = it }
        }

    private const val SUBMIT_URL = "https://api.listenbrainz.org/1/submit-listens"
    private const val VALIDATE_URL = "https://api.listenbrainz.org/1/validate-token"
    private const val TAG = "NocturneScrobble"

    /** A listen counts as played from 30 s on, the app's own rule (see PlayTracker). */
    private const val MIN_PLAY_MS = 30_000L

    /** A scrobble is a small POST; the page must not wait on it and a dead service must not hold a thread. */
    private const val CALL_MS = 6_000L
    private const val CONNECT_MS = 3_000L
}
