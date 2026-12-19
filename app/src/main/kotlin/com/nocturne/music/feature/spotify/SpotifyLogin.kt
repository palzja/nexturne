package com.nocturne.music.feature.spotify

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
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
import com.nocturne.music.ui.components.BrandLoader
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.settings.AuTextField
import com.nocturne.music.ui.theme.Au
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The near-black Spotify prints its wordmark in: the text of the brand green call to action. */
private val SpotifyInk = Color(0xFF0B0C0F)

/**
 * Spotify sign-in (19.3) without a browser: the account's email, then the code Spotify mails to that address. The
 * login is Spotify's own (login5, see [com.nocturne.music.feature.spotify.auth.SpotifyCodeAuth]), so no password is
 * ever typed here and no session cookie exists on the device; the renewable credential is sealed with a Keystore key
 * in the app's no-backup folder.
 *
 * Two steps on one page, not one page that grows: the email step keeps the description, the address and "Kirim kode";
 * the code step trades them for the address that was used, a quiet "Ganti email", the code itself and "Masuk". The
 * call to action is Spotify's green in both steps, so it never fades into a cover seeded or custom page.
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

    // the code entered: hand it to the waiting connect call (the button is only live when it is complete)
    fun sendCode() {
        val waiting = pending ?: return
        if (code.length == codeLength && codeLength > 0) {
            working = true
            waiting.complete(code)
        }
    }

    // back to the first step: the pending request is dropped, nothing of the code survives
    fun backToEmail() {
        pending?.cancel()
        pending = null
        codeSent = false
        codeLength = 0
        code = ""
        working = false
        error = null
    }

    // back from the code step returns to the email, not out of the screen
    BackHandler(enabled = pending != null) { backToEmail() }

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
                if (!codeSent) {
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
                        isError = error != null,
                    )
                    error?.let { FieldError(it) }
                    Spacer(Modifier.height(20.dp))
                    SpotifyCta(
                        text = stringResource(R.string.spotify_code_send),
                        enabled = email.contains('@'),
                        busy = working,
                        onClick = { signIn() },
                    )
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.spotify_code_sent_to, email),
                            style = Au.type.small,
                            color = c.muted,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !working) { backToEmail() }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                        ) {
                            Text(
                                stringResource(R.string.spotify_code_change_email),
                                style = Au.type.small.copy(fontWeight = FontWeight.SemiBold),
                                color = c.accent,
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    CodeField(
                        value = code,
                        onValueChange = { typed ->
                            code = typed.filter(Char::isDigit).take(codeLength)
                            error = null
                        },
                        readOnly = working,
                        isError = error != null,
                    )
                    error?.let { FieldError(it) }
                    Spacer(Modifier.height(20.dp))
                    SpotifyCta(
                        text = stringResource(R.string.spotify_code_verify),
                        enabled = codeLength > 0 && code.length == codeLength,
                        busy = working,
                        onClick = { sendCode() },
                    )
                }
                Spacer(Modifier.height(24.dp))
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

/** The line under the field it belongs to: the message of a refused address or a refused code (Au.colors.error). */
@Composable
private fun FieldError(text: String) {
    Spacer(Modifier.height(8.dp))
    Text(text, style = Au.type.small, color = Au.colors.error)
}

/**
 * The call to action of both steps: 52 dp tall, 12 dp corners, full width, Spotify's brand green under its near-black
 * text — the same pill as the connect page, never the accent pair, which the cover seeded and custom themes can wash
 * into the page. 45 % alpha while it cannot be pressed, the brand loader in place of the label while it works.
 */
@Composable
private fun SpotifyCta(text: String, enabled: Boolean, busy: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(SpotifyGreen)
            .alpha(if (enabled || busy) 1f else 0.45f)
            .clickable(enabled = enabled && !busy, onClick = onClick)
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) {
            BrandLoader(size = 18.dp, accent = SpotifyInk)
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = Au.type.button, color = SpotifyInk, textAlign = TextAlign.Center)
    }
}

/**
 * The code field of the second step: the colours and shape of [AuTextField] (S2 field, no outline), but with the digits
 * spaced out in the title size and centred, so a code reads as one group instead of a sentence (AuTextField fixes its
 * own body style, so this one draws the same field with its own text style).
 */
@Composable
private fun CodeField(value: String, onValueChange: (String) -> Unit, readOnly: Boolean, isError: Boolean) {
    val c = Au.colors
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.spotify_code_field)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        isError = isError,
        readOnly = readOnly,
        shape = RoundedCornerShape(if (Au.look.glass) 10.dp else 12.dp),
        colors =
            TextFieldDefaults.colors(
                focusedContainerColor = c.surfaceHigh,
                unfocusedContainerColor = c.surfaceHigh,
                disabledContainerColor = c.surfaceHigh,
                errorContainerColor = c.surfaceHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                errorIndicatorColor = Color.Transparent,
                cursorColor = c.accent,
                focusedTextColor = c.text,
                unfocusedTextColor = c.text,
                focusedLabelColor = c.muted,
                unfocusedLabelColor = c.muted,
            ),
        textStyle = Au.type.title.copy(letterSpacing = 8.sp, textAlign = TextAlign.Center, fontFeatureSettings = "tnum"),
    )
}
