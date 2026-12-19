package com.nocturne.music.feature.spotify

import android.content.Context
import com.nocturne.music.feature.spotify.auth.SpotifyCodeAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.security.MessageDigest

/**
 * The Spotify sign-in as the screens see it. The session itself lives in [SpotifyCodeAuth]: Spotify's own email-code
 * login (login5) whose renewable credential is sealed with an Android Keystore key in the app's no-backup folder, so no
 * cookie, no browser and no password ever touches this device's backups. [accountKey] keeps caches apart between
 * accounts; the account name is never logged.
 */
class SpotifySession(context: Context) {
    init {
        SpotifyCodeAuth.init(context.applicationContext)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** A session is stored (known at start, without a network call). */
    val connected: StateFlow<Boolean> =
        SpotifyCodeAuth.accountName
            .map { it.isNotBlank() }
            .stateIn(scope, SharingStarted.Eagerly, SpotifyCodeAuth.isConnected())

    /** Short id of the signed-in account, so caches and tokens are never mixed between accounts. */
    val accountKey: String? get() = SpotifyCodeAuth.accountName.value.takeIf(String::isNotBlank)?.let(::keyOf)

    /** Signs out: the stored credential, its Keystore key and every cached answer are dropped. */
    suspend fun forget() {
        SpotifyCodeAuth.signOut()
    }

    companion object {
        fun keyOf(username: String): String =
            MessageDigest.getInstance("SHA-256").digest(username.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }
}
