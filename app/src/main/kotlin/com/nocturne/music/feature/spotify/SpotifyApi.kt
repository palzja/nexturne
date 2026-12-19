package com.nocturne.music.feature.spotify

import android.content.Context
import android.util.Log
import com.nocturne.engine.spotify.SpotifyClient
import com.nocturne.engine.spotify.SpotifyException
import com.nocturne.engine.spotify.SpotifyLimits
import com.nocturne.engine.spotify.SpotifyPlaylistInfo
import com.nocturne.engine.spotify.SpotifyProfile
import com.nocturne.engine.spotify.SpotifyTrack
import com.nocturne.engine.spotify.SpotifyTrackPage
import com.nocturne.music.AppGraph
import com.nocturne.music.feature.spotify.auth.SpotifyAuthRequired
import com.nocturne.music.feature.spotify.auth.SpotifyCodeAuth
import com.nocturne.music.feature.spotify.auth.SpotifyFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Everything Nocturne reads from Spotify: the signed-in account, the library (playlists and Liked Songs), the profile
 * and the Canvas lookups of the animated covers. The session is Spotify's own email-code login (no browser, no cookie,
 * no password: see [SpotifyCodeAuth]); the library and the catalogue are read over Spotify's native services. One
 * instance per process ([SpotifyFeature.api]).
 */
class SpotifyApi(context: Context, private val graph: AppGraph) {
    private val appContext = context.applicationContext
    val session = SpotifySession(appContext)
    private val scope: CoroutineScope = graph.scope

    /** Canvas clips are credential-free downloads from Spotify's CDN. */
    private val client = SpotifyClient(graph.http, SpotifyLimits.CANVAS)

    // ---------------------------------------------------------------- library

    private class LibraryCache(val account: String, val at: Long, val items: List<SpotifyPlaylistInfo>)

    @Volatile private var libraryCache: LibraryCache? = null

    /**
     * The user's playlists, Liked Songs first, cached 5 minutes. [likedName] is the localised name of Liked Songs.
     */
    suspend fun playlists(likedName: String, force: Boolean = false): List<SpotifyPlaylistInfo> {
        val account = session.accountKey ?: throw SpotifyException.SignInExpired()
        libraryCache?.let { if (!force && it.account == account && System.currentTimeMillis() - it.at < 5 * 60_000L) return it.items }
        val rest = SpotifyNative.playlists()
        val liked = SpotifyPlaylistInfo(SpotifyPlaylistInfo.LIKED_SONGS_URI, likedName, null, SpotifyPlaylistInfo.LIKED_SONGS_IMAGE)
        val items = listOf(liked) + rest.filter { !it.isLikedSongs }
        if (session.accountKey == account) libraryCache = LibraryCache(account, System.currentTimeMillis(), items)
        return items
    }

    /** A playlist's songs page by page ([SpotifyPlaylistInfo.LIKED_SONGS_URI] for Liked Songs). */
    fun tracks(uri: String): Flow<SpotifyTrackPage> = SpotifyNative.tracks(uri)

    // ---------------------------------------------------------------- profile

    private val _profile = MutableStateFlow<SpotifyProfile?>(null)

    /** Name and avatar of the connected account (best effort; null until loaded). */
    val profile: StateFlow<SpotifyProfile?> = _profile.asStateFlow()

    private var profileFor: String? = null
    private var profileFailed: Pair<String, Long>? = null
    private var profileJob: Job? = null

    /** Loads the profile once each time the account becomes connected; a failure waits 10 minutes per account. */
    fun loadProfile() {
        val account = session.accountKey ?: return
        if (profileFor == account && _profile.value != null) return
        profileFailed?.let { (acc, at) -> if (acc == account && System.currentTimeMillis() - at < 10 * 60_000L) return }
        if (profileJob?.isActive == true) return
        profileJob =
            scope.launch {
                val answer = runCatching { SpotifyNative.profile() }
                if (session.accountKey != account) return@launch // answer for another account
                answer
                    .onSuccess {
                        profileFor = account
                        _profile.value = it
                    }.onFailure {
                        if (it is CancellationException) throw it
                        profileFailed = account to System.currentTimeMillis()
                    }
            }
    }

    // ---------------------------------------------------------------- canvas (animated covers)

    /** Spotify said 429 or ran out of budget: canvas lookups pause until this time. */
    @Volatile var canvasPausedUntil = 0L

    suspend fun searchTracksForCanvas(term: String): List<SpotifyTrack> = SpotifyCatalog.searchTracks(term, 10)

    suspend fun canvasUrl(trackUri: String): String? = SpotifyCatalog.canvasUrl(trackUri)

    /** Downloads a canvas clip (credential-free, spotifycdn/scdn only). */
    suspend fun downloadClip(url: String, maxBytes: Long, sink: OutputStream) =
        client.download(url, maxBytes, sink, Duration.ofSeconds(45))

    // ---------------------------------------------------------------- sign-in and sign-out

    private val _changes = MutableStateFlow(0)

    /** Bumps when the account changes (connect, disconnect); screens showing Spotify data reload or close. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /** Hooks other Spotify-aware parts register to drop their data on account changes (match cache, canvas). */
    val onAccountChange = CopyOnWriteArrayList<() -> Unit>()

    /**
     * The email-code sign-in: Spotify mails a code to [email] and [requestCode] is asked for it (its argument is the
     * number of digits). Everything it throws is already in the terms the screens show ([SpotifyException]).
     */
    suspend fun connect(email: String, requestCode: suspend (Int, String) -> String) {
        try {
            SpotifyCodeAuth.signIn(email, requestCode)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpotifyException) {
            throw e
        } catch (e: SpotifyAuthRequired) {
            throw SpotifyException.SignInExpired()
        } catch (e: SpotifyFailure) {
            throw when {
                e.status == 401 -> SpotifyException.SignInExpired()
                e.status == 429 -> SpotifyException.Busy()
                e.status == null -> SpotifyException.Offline(e)
                else -> SpotifyException.Failed(e.message ?: "spotify", e)
            }
        } catch (e: Exception) {
            throw SpotifyException.Failed(e.message ?: "spotify", e)
        }
        dropAccountData()
        loadProfile()
        _changes.value++
    }

    /**
     * Disconnect runs to completion even if the user leaves; every step is attempted even if an earlier one fails.
     */
    fun disconnect() {
        scope.launch { withContext(NonCancellable) { disconnectSteps() } }
    }

    private suspend fun disconnectSteps() {
        run {
            runCatching { session.forget() }
            runCatching { dropAccountData() }
            runCatching {
                withContext(Dispatchers.IO) {
                    SpotifyLegacy.sessionFiles(appContext).forEach { it.delete() }
                    SpotifyLegacy.deleteKey()
                }
            }
            runCatching {
                withContext(Dispatchers.Main) {
                    SpotifyLegacy.deleteCookies()
                    SpotifyLegacy.wipeStorage()
                }
            }
            _changes.value++
            Log.i("NocturneSpotify", "disconnected")
        }
    }

    /** "Try again" buttons forget a remembered failure and let the animated covers ask Spotify again. */
    fun clearFailure() {
        canvasPausedUntil = 0L
        profileFailed = null
    }

    private fun dropAccountData() {
        libraryCache = null
        _profile.value = null
        profileFor = null
        profileFailed = null
        for (h in onAccountChange) runCatching { h() }
    }
}
