/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at https://www.gnu.org/licenses/gpl-3.0.html
 *
 * Ported into Nocturne.
 */
package com.nocturne.music.feature.spotify.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

internal open class SpotifyFailure(message: String, val status: Int? = null) : IOException(message)
internal class SpotifyAuthRequired(message: String) : SpotifyFailure(message, 401)

internal class SpotifyTransport {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun send(request: Request, operation: String): ByteArray = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.bytes() ?: ByteArray(0)
                if (!response.isSuccessful) {
                    throw SpotifyFailure("$operation failed (HTTP ${response.code}).", response.code)
                }
                body
            }
        } catch (failure: SpotifyFailure) {
            throw failure
        } catch (failure: IOException) {
            throw SpotifyFailure("$operation: connection unavailable.")
        }
    }
}
