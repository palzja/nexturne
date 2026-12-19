/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at https://www.gnu.org/licenses/gpl-3.0.html
 *
 * Ported into Nocturne.
 */
package com.nocturne.music.feature.spotify.auth

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide entry point for Spotify's email-code session. */
object SpotifyCodeAuth {
    @Volatile private var session: SpotifyCodeSession? = null
    private val mutableAccountName = MutableStateFlow("")
    val accountName = mutableAccountName.asStateFlow()

    fun init(context: Context) {
        val current = session ?: synchronized(this) {
            session ?: SpotifyCodeSession(context.applicationContext).also { session = it }
        }
        mutableAccountName.value = current.savedUsername()
    }

    suspend fun signIn(email: String, requestCode: suspend (Int, String) -> String) {
        val name = requireNotNull(session) { "Spotify sign-in is not ready." }.signIn(email, requestCode)
        mutableAccountName.value = name
    }

    suspend fun bearer(): String = requireNotNull(session) { "Spotify sign-in is not ready." }.bearer()
    suspend fun clientToken(): String = requireNotNull(session) { "Spotify sign-in is not ready." }.clientTokenForApi()
    suspend fun username(): String = requireNotNull(session) { "Spotify sign-in is not ready." }.username()

    suspend fun request(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        body: ByteArray? = null,
        contentType: String = "application/x-protobuf",
    ): ByteArray = requireNotNull(session) { "Spotify sign-in is not ready." }.request(path, query, body, contentType)

    suspend fun signOut() {
        requireNotNull(session) { "Spotify sign-in is not ready." }.signOut()
        mutableAccountName.value = ""
    }

    fun isConnected(): Boolean = mutableAccountName.value.isNotBlank()
}
