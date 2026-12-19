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
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.UUID

/** Owns Spotify's code-login session and keeps its renewable credential encrypted on this device. */
internal class SpotifyCodeSession(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("spotify_device", Context.MODE_PRIVATE)
    private val deviceId = prefs.getString("id", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("id", it).apply()
    }
    private val vault = SpotifySessionVault(app)
    private val transport = SpotifyTransport()
    private val login = Login5(transport, SpotifyAndroid.CLIENT_ID, deviceId)
    private val lock = Mutex()
    private var credential: StoredCredential? = null
    private var userGrant: LoginGrant? = null
    private var clientGrant: ClientGrant? = null

    private data class ClientGrant(val token: String, val expiresAt: Long) {
        fun valid() = SystemClock.elapsedRealtime() < expiresAt
    }

    val isConnected: Boolean get() = credential != null || vault.load() != null

    fun savedUsername(): String = credential?.username ?: vault.load()?.username.orEmpty()

    suspend fun username(): String = lock.withLock {
        credential?.username ?: vault.load()?.also { credential = it }?.username
            ?: throw SpotifyAuthRequired("Sign in to Spotify with an email code.")
    }

    suspend fun request(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        body: ByteArray? = null,
        contentType: String = "application/x-protobuf",
    ): ByteArray {
        val url = "https://spclient.wg.spotify.com/".toHttpUrl().newBuilder()
            .addPathSegments(path).apply { query.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
        suspend fun send(): ByteArray {
            val token = bearer()
            val client = clientTokenForApi()
            val request = Request.Builder().url(url)
                .header("Authorization", "Bearer $token")
                .header("client-token", client)
                .header("Accept", contentType)
                .apply { if (body != null) post(body.toRequestBody(contentType.toMediaType())) else header("x-accept-list-items", "audio-track") }
                .build()
            return transport.send(request, "Spotify account request")
        }
        return try { send() } catch (failure: SpotifyFailure) {
            if (failure.status != 401) throw failure
            userGrant = null
            send()
        }
    }

    suspend fun signIn(email: String, requestCode: suspend (Int, String) -> String): String = lock.withLock {
        require(email.contains('@') && email.length <= 254) { "Enter a valid Spotify email address." }
        val client = clientToken()
        val grant = login.email(client, email.trim(), UUID.randomUUID().toString()) { length ->
            requestCode(length, email.trim())
        }
        val saved = grant.credential ?: throw SpotifyFailure("Spotify did not return a renewable session. Try signing in again.")
        credential?.bytes?.fill(0)
        credential = saved
        vault.save(saved)
        userGrant = grant
        saved.username
    }

    suspend fun bearer(): String = lock.withLock {
        val saved = credential ?: vault.load()?.also { credential = it }
            ?: throw SpotifyAuthRequired("Sign in to Spotify with an email code.")
        val current = userGrant?.takeIf(LoginGrant::valid) ?: run {
            val grant = login.restore(clientToken(), saved)
            grant.credential?.let { renewed ->
                credential?.bytes?.fill(0)
                credential = renewed
                vault.save(renewed)
            }
            userGrant = grant
            grant
        }
        current.access
    }

    suspend fun clientTokenForApi(): String = lock.withLock { clientToken() }

    suspend fun signOut() = lock.withLock {
        credential?.bytes?.fill(0)
        credential = null
        userGrant = null
        clientGrant = null
        vault.clear()
    }

    private suspend fun clientToken(): String {
        clientGrant?.takeIf(ClientGrant::valid)?.let { return it.token }
        val userAgent = "Spotify/${SpotifyAndroid.VERSION} Android/${Build.VERSION.SDK_INT} (${Build.MODEL})"
        var request = proto {
            writeEnum(1, 1)
            writeByteArray(2, proto {
                writeString(1, SpotifyAndroid.VERSION)
                writeString(2, SpotifyAndroid.CLIENT_ID)
                writeByteArray(3, proto {
                    writeByteArray(1, proto { writeByteArray(1, deviceData()) })
                    writeString(2, deviceId)
                })
            })
        }
        repeat(3) {
            val response = postClientToken(request, userAgent)
            response.message(2)?.let { grant ->
                val expiry = grant.number(2)?.takeIf { it > 0 } ?: throw SpotifyFailure("Spotify returned an invalid client token lifetime.")
                val token = grant.text(1)?.takeIf(String::isNotBlank) ?: throw SpotifyFailure("Spotify returned an invalid client token.")
                val result = ClientGrant(token, SystemClock.elapsedRealtime() + expiry * 1000L - minOf(30_000L, expiry * 100L))
                clientGrant = result
                return result.token
            }
            val challenges = response.message(3) ?: throw SpotifyFailure("Spotify did not return a client token.")
            val state = challenges.text(1)?.takeIf(String::isNotBlank) ?: throw SpotifyFailure("Spotify returned an invalid client challenge.")
            val answers = challenges.messages(2).map { challenge ->
                val hashcash = challenge.message(4)?.takeIf { challenge.number(1) == 3 }
                    ?: throw SpotifyFailure("Spotify requested an unsupported client challenge.")
                val prefix = hashcash.text(2)?.let(::decodeHex) ?: throw SpotifyFailure("Spotify returned an invalid client challenge.")
                val suffix = solveHashcash(byteArrayOf(), prefix, hashcash.number(1) ?: 0)
                    .joinToString("") { "%02X".format(it) }
                proto { writeEnum(1, 3); writeByteArray(4, proto { writeString(1, suffix) }) }
            }
            request = proto {
                writeEnum(1, 2)
                writeByteArray(3, proto { writeString(1, state); answers.forEach { writeByteArray(2, it) } })
            }
        }
        throw SpotifyFailure("Spotify keeps renewing the client challenge.")
    }

    private suspend fun postClientToken(body: ByteArray, userAgent: String): Proto {
        val request = Request.Builder().url("https://clienttoken.spotify.com/v1/clienttoken")
            .header("Accept", "application/x-protobuf")
            .header("User-Agent", userAgent)
            .post(body.toRequestBody("application/x-protobuf".toMediaType()))
            .build()
        return Proto(transport.send(request, "Spotify client token"))
    }

    private fun deviceData(): ByteArray {
        val display = app.resources.displayMetrics
        val audio = app.getSystemService(AudioManager::class.java)
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= 30) app.packageManager.getInstallSourceInfo(app.packageName).installingPackageName
            else @Suppress("DEPRECATION") app.packageManager.getInstallerPackageName(app.packageName)
        }.getOrNull()
        return proto {
            writeByteArray(1, proto {
                writeInt32(1, display.widthPixels); writeInt32(2, display.heightPixels)
                writeInt32(3, app.resources.configuration.smallestScreenWidthDp)
                writeInt32(4, display.densityDpi); writeInt32(5, DisplayMetrics.DENSITY_DEVICE_STABLE)
            })
            writeString(2, Build.VERSION.RELEASE); writeUInt32(3, Build.VERSION.SDK_INT)
            writeString(4, Build.DEVICE); writeString(5, Build.MODEL); writeString(6, Build.BRAND)
            writeString(7, Build.MANUFACTURER); writeUInt32(8, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
            installer?.let { writeString(10, it) }
        }
    }

    private fun decodeHex(value: String): ByteArray? {
        if (value.length % 2 != 0 || value.any { it.digitToIntOrNull(16) == null }) return null
        return ByteArray(value.length / 2) { i -> (value[i * 2].digitToInt(16) * 16 + value[i * 2 + 1].digitToInt(16)).toByte() }
    }
}
