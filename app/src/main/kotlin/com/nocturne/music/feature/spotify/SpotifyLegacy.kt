package com.nocturne.music.feature.spotify

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import java.io.File
import java.security.KeyStore

/**
 * What the old browser sign-in leaves behind: the "sp_dc" cookie in the app's shared embedded browser, its web storage,
 * the encrypted session file and its Keystore key. The email-code session does not use any of it, and keeping a live
 * Spotify session cookie on the device after the browser is gone would be a leftover. Only Spotify's origins are
 * touched, because the YouTube sign-in uses the same browser and must survive. Runs once per install.
 */
internal object SpotifyLegacy {
    private const val TAG = "NocturneSpotify"
    private const val ALIAS = "nocturne_spotify_session"
    private val ORIGINS = listOf("https://open.spotify.com", "https://accounts.spotify.com", "https://www.spotify.com", "https://spotify.com")

    /** The old cookie is still in the browser and nobody is signed in through it any more. Main thread. */
    fun wipeOnce(context: Context) {
        val prefs = context.getSharedPreferences("spotify_legacy", Context.MODE_PRIVATE)
        if (prefs.getBoolean("wiped", false)) return
        val hadSession = sessionFiles(context).any { it.exists() } || hasKey()
        if (hadSession) {
            runCatching { sessionFiles(context).forEach { it.delete() } }
            runCatching { deleteKey() }
            runCatching { deleteCookies() }
            runCatching { wipeStorage() }
            Log.i(TAG, "legacy browser sign-in removed")
        }
        prefs.edit().putBoolean("wiped", true).apply()
    }

    /** The stored session file and its temporary copy, wherever an earlier version kept them. */
    fun sessionFiles(context: Context): List<File> {
        val dir = File(context.applicationContext.noBackupFilesDir, "spotify")
        return listOf(File(dir, "session.bin"), File(dir, "session.tmp"))
    }

    /** The Keystore key the cookie was sealed with, if this device still has one. */
    fun hasKey(): Boolean = runCatching { keyStore().containsAlias(ALIAS) }.getOrDefault(false)

    fun deleteKey() {
        runCatching {
            val ks = keyStore()
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
        }
    }

    /** Deletes Spotify's cookies only, by expiring each of them. Main thread. */
    fun deleteCookies() {
        val cm = CookieManager.getInstance()
        for (origin in ORIGINS) {
            val names =
                runCatching { cm.getCookie(origin) }.getOrNull()
                    ?.split(';')?.map { it.substringBefore('=').trim() }?.filter { it.isNotEmpty() }.orEmpty()
            for (n in names) {
                for (domain in listOf(null, ".spotify.com", Uri.parse(origin).host)) {
                    val d = if (domain != null) "; Domain=$domain" else ""
                    runCatching { cm.setCookie(origin, "$n=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/$d") }
                }
            }
        }
        runCatching { cm.flush() }
    }

    /** Wipes Spotify's web storage only (the YouTube sign-in shares the browser). */
    fun wipeStorage() {
        val ws = WebStorage.getInstance()
        for (o in ORIGINS) runCatching { ws.deleteOrigin(o) }
    }

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
}
