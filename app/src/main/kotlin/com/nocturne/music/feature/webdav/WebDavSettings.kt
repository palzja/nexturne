package com.nocturne.music.feature.webdav

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nocturne.music.R
import com.nocturne.music.core.feature.SettingsEntry
import com.nocturne.music.core.feature.SettingsGroup
import com.nocturne.music.core.feature.SettingsPage
import com.nocturne.music.core.feature.SettingsScope
import com.nocturne.music.graph
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.settings.AuAlert
import com.nocturne.music.ui.settings.AuTextField
import com.nocturne.music.ui.settings.DialogAction
import com.nocturne.music.ui.settings.InfoRow
import com.nocturne.music.ui.settings.SettingsRow
import com.nocturne.music.ui.settings.SettingsSection
import com.nocturne.music.ui.settings.TextInputDialog
import com.nocturne.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * "WebDAV" (a page of the settings hub's Data part): the folder address, the login, and a "Periksa" tap that asks the
 * server whether the folder can be read with those credentials. The answer stays on the page as a line under the
 * action, so it is still there when the user looks back at it.
 *
 * A folder browser is not part of this build: [WebDavClient.list] is there for the next one.
 */
internal val WebDavSettingsPage: SettingsPage =
    SettingsPage(
        id = "webdav",
        group = SettingsGroup.DATA,
        // TODO(main): R.string.webdav_title ("WebDAV"). The strings files may not be touched from this file, so the
        // title and the search entry borrow the Data part's string until webdav_title exists; both are resource ids
        // and cannot come from WebDavText.
        title = R.string.webdav_title,
        icon = AuIcons.Storage,
        order = 30,
        entries = listOf(SettingsEntry(R.string.webdav_title)),
        content = { scope -> WebDavContent(scope) },
    )

/**
 * Every word of this page in one place. Each literal is a TODO for the main agent, whose job the strings files are:
 * nothing here may be moved into R.string from this file. The suggested key sits at the end of every line.
 */
private object WebDavText {
    // TODO(main): move to R.string
    const val AboutSection = "Folder WebDAV" // webdav_group_folder
    const val AccountSection = "Alamat dan akses" // webdav_group_account
    const val CheckSection = "Koneksi" // webdav_group_check
    const val Purpose = "Folder ini dipakai untuk menyimpan cadangan dan mengunggah musik ke server WebDAV kamu." // webdav_purpose
    const val Address = "Alamat folder" // webdav_address
    const val AddressHint = "https://server/remote.php/dav/files/nama/Musik" // webdav_address_hint
    const val AddressNote = "Alamat lengkap folder di server, termasuk nama foldernya." // webdav_address_note
    const val User = "Nama pengguna" // webdav_user
    const val UserHint = "nama atau email" // webdav_user_hint
    const val Password = "Kata sandi" // webdav_password
    const val PasswordHint = "kata sandi akun" // webdav_password_hint
    const val PasswordNote = "Kata sandi hanya disimpan di perangkat ini dan tidak pernah ditampilkan penuh." // webdav_password_note
    const val NotSet = "Belum diatur" // webdav_not_set
    const val Check = "Periksa" // webdav_check
    const val CheckSubtitle = "Uji alamat, pengguna, dan kata sandi" // webdav_check_subtitle
    const val Checking = "Memeriksa…" // webdav_checking
    const val CheckOk = "Terhubung" // webdav_check_ok
    const val CheckNoAnswer = "Tidak bisa dihubungi" // webdav_check_network
    const val CheckFailed = "Ditolak: HTTP %1\$d" // webdav_check_failed
}

/** The answer of the last "Periksa" tap, kept on the page instead of in a toast. */
private sealed interface CheckState {
    data object Running : CheckState

    /** 0 = reachable and authenticated; otherwise the HTTP status that failed, or -1 for a network/timeout failure. */
    data class Done(val code: Int) : CheckState
}

@Composable
private fun WebDavContent(scope: SettingsScope) {
    val graph = LocalContext.current.graph
    val prefs = graph.prefs
    val address by prefs.state(WebDavClient.Url)
    val user by prefs.state(WebDavClient.User)
    val password by prefs.state(WebDavClient.Password)
    var dialog by remember { mutableStateOf<String?>(null) }
    var check by remember { mutableStateOf<CheckState?>(null) }
    val ui = rememberCoroutineScope()
    // a stored password is never shown in full, and never past four dots: its length stays private as well
    val mask = if (password.isEmpty()) WebDavText.NotSet else "\u2022".repeat(password.length.coerceAtMost(4))

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(scope.screen.bottomPadding)) {
        // what the folder is for, before the fields that describe it
        SettingsSection(WebDavText.AboutSection) {
            InfoRow(WebDavText.Purpose, icon = AuIcons.Storage)
        }
        SettingsSection(WebDavText.AccountSection) {
            SettingsRow(WebDavText.Address, address.ifBlank { WebDavText.NotSet }, AuIcons.Link, onClick = { dialog = "address" })
            SettingsRow(WebDavText.User, user.ifBlank { WebDavText.NotSet }, AuIcons.User, onClick = { dialog = "user" })
            SettingsRow(WebDavText.Password, mask, AuIcons.Lock, onClick = { dialog = "password" })
        }
        SettingsSection(WebDavText.CheckSection) {
            SettingsRow(
                WebDavText.Check,
                WebDavText.CheckSubtitle,
                AuIcons.CloudCheck,
                enabled = check != CheckState.Running,
                onClick = {
                    check = CheckState.Running
                    // the answer is asynchronous, but reading the stored settings can wait on the store: the whole
                    // check runs off the main thread
                    ui.launch {
                        val code = withContext(Dispatchers.IO) { WebDavClient.test(graph) }
                        check = CheckState.Done(code)
                    }
                },
            )
            // the answer stays here as a line: a toast would be gone before the user has read it
            check?.let { InfoRow(resultOf(it), icon = resultIcon(it)) }
        }
        Spacer(Modifier.height(16.dp))
    }

    val close = { dialog = null }
    when (dialog) {
        "address" ->
            TextInputDialog(
                WebDavText.Address,
                address,
                { prefs.put(WebDavClient.Url, it.trim()) },
                close,
                icon = AuIcons.Link,
                hint = WebDavText.AddressHint,
                note = WebDavText.AddressNote,
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
        "user" ->
            TextInputDialog(
                WebDavText.User,
                user,
                { prefs.put(WebDavClient.User, it.trim()) },
                close,
                icon = AuIcons.User,
                hint = WebDavText.UserHint,
            )
        "password" ->
            PasswordDialog(
                initial = password,
                // a password is never trimmed: a space may be part of it
                onSave = { prefs.put(WebDavClient.Password, it) },
                onDismiss = close,
            )
    }
}

/**
 * The password field on its own: [TextInputDialog] draws a plain field, and a credential must never be readable over
 * a shoulder while it is being typed.
 */
@Composable
private fun PasswordDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AuAlert(
        WebDavText.Password,
        null,
        listOf(
            DialogAction(stringResource(R.string.look_cancel), cancel = true) {},
            DialogAction(stringResource(R.string.look_ok), main = true) { onSave(text) },
        ),
        onDismiss,
        icon = AuIcons.Lock,
    ) {
        Text(WebDavText.PasswordNote, style = Au.type.small.copy(fontWeight = FontWeight.Normal), color = Au.colors.muted)
        Spacer(Modifier.height(8.dp))
        AuTextField(
            text,
            { text = it },
            hint = WebDavText.PasswordHint,
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = PasswordVisualTransformation(),
        )
    }
}

/** The line under "Periksa": what the server did with the stored address and login. */
private fun resultOf(state: CheckState): String =
    when (state) {
        CheckState.Running -> WebDavText.Checking
        is CheckState.Done ->
            when {
                state.code == 0 -> WebDavText.CheckOk
                state.code < 0 -> WebDavText.CheckNoAnswer
                // the status is the answer: 401 wrong login, 404 wrong folder, 403 no write access
                else -> String.format(Locale.US, WebDavText.CheckFailed, state.code)
            }
    }

private fun resultIcon(state: CheckState): ImageVector =
    when {
        state == CheckState.Running -> AuIcons.Sync
        state is CheckState.Done && state.code == 0 -> AuIcons.Check
        else -> AuIcons.Warning
    }
