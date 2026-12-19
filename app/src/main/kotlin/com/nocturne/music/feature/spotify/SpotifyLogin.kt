package com.nocturne.music.feature.spotify

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.engine.spotify.SpotifyException
import com.nocturne.music.R
import com.nocturne.music.core.feature.ScreenScope
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.settings.AuTextField
import com.nocturne.music.ui.theme.Au
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Spotify sign-in (19.3) without a browser: the account's email, then the code Spotify mails to that address. The
 * login is Spotify's own (login5, see [com.nocturne.music.feature.spotify.auth.SpotifyCodeAuth]), so no password is
 * ever typed here and no session cookie exists on the device; the renewable credential is sealed with a Keystore key
 * in the app's no-backup folder.
 */
@Composable
internal fun SpotifyLoginScreen(scope: ScreenScope) {
    val context = LocalContext.current
    val coroutines = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var codeLength by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<CompletableDeferred<String>?>(null) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var codeSent by remember { mutableStateOf(false) }
    val c = Au.colors

    fun signIn() {
        if (working) return
        if (!email.contains('@') || email.length > 254) {
            error = context.getString(R.string.spotify_code_email_invalid)
            return
        }
        working = true
        error = null
        coroutines.launch {
            try {
                SpotifyFeature.api.connect(email.trim()) { length, _ ->
                    val answer = CompletableDeferred<String>()
                    withContext(Dispatchers.Main.immediate) {
                        codeLength = length
                        code = ""
                        codeSent = true
                        pending = answer
                        working = false
                    }
                    try {
                        answer.await()
                    } finally {
                        withContext(Dispatchers.Main.immediate) { pending = null }
                    }
                }
                scope.back()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: SpotifyException) {
                error =
                    when (e) {
                        is SpotifyException.SignInExpired ->
                            context.getString(if (codeSent) R.string.spotify_code_wrong else R.string.spotify_code_email_rejected)
                        is SpotifyException.Busy -> context.getString(R.string.spotify_error_busy)
                        is SpotifyException.Offline -> context.getString(R.string.spotify_error_offline)
                        else -> e.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.spotify_error_failed)
                    }
            } catch (e: Exception) {
                error = e.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.spotify_error_failed)
            } finally {
                working = false
                pending = null
            }
        }
    }

    // back from the code step returns to the email, not out of the screen
    BackHandler(enabled = pending != null) {
        pending?.cancel()
        pending = null
        codeSent = false
        codeLength = 0
        code = ""
        working = false
        error = null
    }

    Box(Modifier.fillMaxSize().background(c.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = scope.back) { Icon(AuIcons.Close, stringResource(R.string.spotify_back), tint = c.text) }
                Icon(ConnectIcons.SpotifyMark, null, tint = Color.Unspecified, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(12.dp))
                Text(
                    stringResource(R.string.spotify_signin_title),
                    style = Au.type.title.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold),
                    color = c.text,
                )
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.Top,
            ) {
                Text(
                    stringResource(R.string.spotify_code_description),
                    style = Au.type.body.copy(fontWeight = FontWeight.Normal),
                    color = c.muted,
                )
                Spacer(Modifier.height(20.dp))
                AuTextField(
                    value = email,
                    onValueChange = {
                        email = it.trim()
                        error = null
                    },
                    label = stringResource(R.string.spotify_code_email),
                    singleLine = true,
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Email),
                    readOnly = working || pending != null,
                    isError = error != null && !codeSent,
                )
                if (codeSent) {
                    Spacer(Modifier.height(12.dp))
                    AuTextField(
                        value = code,
                        onValueChange = { typed -> code = typed.filter(Char::isDigit).take(codeLength) },
                        label = stringResource(R.string.spotify_code_field),
                        singleLine = true,
                        keyboard = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        readOnly = working,
                        isError = error != null,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.spotify_code_sent_to, email),
                        style = Au.type.small,
                        color = c.muted,
                    )
                }
                error?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, style = Au.type.small, color = c.accent)
                }
                Spacer(Modifier.height(20.dp))
                WideButton(
                    text = stringResource(if (codeSent) R.string.spotify_code_verify else R.string.spotify_code_send),
                    enabled = if (codeSent) code.length == codeLength && codeLength > 0 else email.contains('@'),
                    busy = working,
                    container = c.accent,
                    content = c.onAccent,
                    onClick = {
                        val waiting = pending
                        when {
                            waiting == null -> signIn()
                            code.length == codeLength && codeLength > 0 -> {
                                working = true
                                waiting.complete(code)
                            }
                            else -> Unit
                        }
                    },
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Icon(AuIcons.Lock, null, tint = c.muted, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.spotify_privacy),
                        style = Au.type.caption.copy(fontWeight = FontWeight.Normal),
                        color = c.muted,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
