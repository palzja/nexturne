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
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The renewable Login5 credential, AES-256-GCM sealed with an Android Keystore key and kept in one private file under
 * `noBackupFilesDir` (never in the app's backup, Android auto-backup or device transfer). It fails closed: a value that
 * cannot be read or decrypted is deleted and the user is signed out, and the credential is never logged.
 */
internal class SpotifySessionVault(context: Context) {
    private val dir = File(context.applicationContext.noBackupFilesDir, "spotify")
    private val file = File(dir, "login5.bin")

    fun load(): StoredCredential? {
        if (!file.exists()) return null
        return runCatching { decode(file.readBytes()) }.getOrElse {
            // Rotated key, corrupted file or a truncated write: signed out.
            drop()
            null
        }
    }

    fun save(credential: StoredCredential) {
        val clear = JSONObject()
            .put("username", credential.username)
            .put("credential", Base64.encodeToString(credential.bytes, Base64.NO_WRAP))
            .toString().encodeToByteArray()
        try {
            val cipher = cipher(Cipher.ENCRYPT_MODE)
            write(cipher.iv + cipher.doFinal(clear))
        } finally {
            clear.fill(0)
        }
    }

    fun clear() {
        drop()
        runCatching { keyStore().deleteEntry(KEY_ALIAS) }
    }

    private fun decode(encrypted: ByteArray): StoredCredential {
        if (encrypted.size <= IV_SIZE) throw IOException("Illegal Spotify session.")
        val clear = cipher(Cipher.DECRYPT_MODE, encrypted.copyOfRange(0, IV_SIZE))
            .doFinal(encrypted, IV_SIZE, encrypted.size - IV_SIZE)
        try {
            val value = JSONObject(clear.decodeToString())
            return StoredCredential(value.getString("username"), Base64.decode(value.getString("credential"), Base64.NO_WRAP))
        } finally {
            clear.fill(0)
        }
    }

    private fun write(bytes: ByteArray) {
        dir.mkdirs()
        val tmp = File(dir, "login5.tmp")
        FileOutputStream(tmp).use {
            it.write(bytes)
            it.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) {
                tmp.delete()
                throw IOException("Could not store the Spotify session.")
            }
        }
    }

    private fun drop() {
        runCatching { file.delete() }
    }

    private fun cipher(mode: Int, iv: ByteArray? = null): Cipher {
        val key = (keyStore().getKey(KEY_ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore",
        ).apply {
            init(KeyGenParameterSpec.Builder(
                KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
        }.generateKey()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            if (mode == Cipher.ENCRYPT_MODE) init(mode, key)
            else init(mode, key, GCMParameterSpec(128, requireNotNull(iv)))
        }
    }

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private companion object {
        const val KEY_ALIAS = "nocturne-spotify-login5"
        const val IV_SIZE = 12
    }
}
