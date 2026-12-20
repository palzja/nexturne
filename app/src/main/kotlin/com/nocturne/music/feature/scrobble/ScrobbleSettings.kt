package com.nocturne.music.feature.scrobble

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.feature.SettingsGroup
import com.nocturne.music.core.feature.SettingsPage
import com.nocturne.music.core.feature.SettingsScope
import com.nocturne.music.core.feature.settingsEntries
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.settings.AuAlert
import com.nocturne.music.ui.settings.AuTextField
import com.nocturne.music.ui.settings.DialogAction
import com.nocturne.music.ui.settings.InfoRow
import com.nocturne.music.ui.settings.SettingsRow
import com.nocturne.music.ui.settings.SettingsSection
import com.nocturne.music.ui.settings.SwitchRow
import com.nocturne.music.ui.theme.Au
import kotlinx.coroutines.launch

/*
 * The page's copy, from string resources: every entry resolves in both locales and no text is left inline. Nothing
 * here is user content or built from a token.
 */
private object ScrobbleText {
    val Switch: String @Composable get() = stringResource(R.string.scrobble_switch)
    val TokenRow: String @Composable get() = stringResource(R.string.scrobble_token)
    val NotSet: String @Composable get() = stringResource(R.string.scrobble_token_not_set)
    val Saved: String @Composable get() = stringResource(R.string.scrobble_token_saved)
    val Checking: String @Composable get() = stringResource(R.string.scrobble_token_checking)
    val Refused: String @Composable get() = stringResource(R.string.scrobble_token_refused)
    val Check: String @Composable get() = stringResource(R.string.scrobble_check)
    val Save: String @Composable get() = stringResource(R.string.scrobble_save)
    val Note: String @Composable get() = stringResource(R.string.scrobble_note)
}

/**
 * "Scrobbling" (Settings > Akun): the ListenBrainz switch, the token, and one line saying what leaves the phone.
 *
 * The page is one card and one dialog on purpose. Scrobbling has a single destination, so there is no provider
 * chooser, no per-service section and no "test connection" card: a switch, a credential and a check button are the
 * whole feature, and anything more would be a page about a page.
 */
internal val ScrobbleSettingsPage =
    SettingsPage(
        id = "scrobbling",
        group = SettingsGroup.ACCOUNT,
        title = R.string.scrobble_title,
        icon = AuIcons.Sync,
        order = 70,
        entries =
            settingsEntries {
                // the group title equals the page title, so the search shows "Scrobbling" and not "Scrobbling > Scrobbling"
                group(R.string.scrobble_title) {
                    row(R.string.scrobble_title)
                }
            },
        content = { ScrobbleSettingsContent(it) },
    )

@Composable
private fun ScrobbleSettingsContent(scope: SettingsScope) {
    val graph = scope.screen.graph
    val prefs = graph.prefs
    val token by prefs.state(ListenBrainz.Token)
    var open by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    // The answer of the last "Periksa" lives here rather than in the dialog: the dialog closes on "Simpan", and the
    // answer has to still be readable after that (and a second time, which is why it is a row value and not a toast).
    // The token it was made for travels with the answer, so a result never describes a token that is no longer there.
    var check by remember { mutableStateOf<TokenCheck?>(null) }
    val mine = check?.takeIf { it.token == token.trim() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(scope.screen.bottomPadding)) {
        SettingsSection(null) {
            SwitchRow(prefs, ListenBrainz.Enabled, R.string.scrobble_title, subtitleText = ScrobbleText.Switch, icon = AuIcons.Sync)
            SettingsRow(
                ScrobbleText.TokenRow,
                subtitle = if (token.isBlank()) null else masked(token),
                icon = AuIcons.Key,
                onClick = { open = true },
                value = tokenState(token, checking, mine),
            )
            // a note, not a card of its own: it explains the two rows above it and nothing else
            InfoRow(ScrobbleText.Note, icon = AuIcons.Info)
        }
        Spacer(Modifier.height(16.dp))
    }

    if (open) {
        TokenDialog(
            graph = graph,
            saved = token,
            check = check,
            checking = checking,
            onChecking = { checking = it },
            onChecked = { check = it },
            onSave = { prefs.put(ListenBrainz.Token, it) },
            onDismiss = { open = false },
        )
    }
}

/**
 * The right-hand side of the token row: the state the user can act on, never the token. A check in flight replaces the
 * stored state, because the row is the one place its answer lands.
 */
@Composable
private fun tokenState(token: String, checking: Boolean, check: TokenCheck?): String {
    if (token.isBlank()) return ScrobbleText.NotSet
    if (checking) return ScrobbleText.Checking
    if (check == null) return ScrobbleText.Saved
    val name = check.name
    return if (name.isNullOrBlank()) ScrobbleText.Refused else name
}

/**
 * At most the first four characters of the token: enough to recognise which one is pasted, never the whole value. A
 * token that is not longer than that prefix would be printed whole, so it shows no prefix at all.
 */
private fun masked(token: String): String {
    val t = token.trim()
    return if (t.length <= 4) "…" else t.take(4) + "…"
}

/**
 * The one dialog of the page: the token field, "Periksa" and "Simpan". "Periksa" does not close the dialog
 * ([DialogAction.closes] = false) so its answer can be read while the field is still on screen; the same answer also
 * goes to the row, which keeps it after the dialog is gone. The field masks what is pasted: the page never shows the
 * token in full, and the first four characters on the row are the recognition the user needs.
 */
@Composable
private fun TokenDialog(
    graph: AppGraph,
    saved: String,
    check: TokenCheck?,
    checking: Boolean,
    onChecking: (Boolean) -> Unit,
    onChecked: (TokenCheck) -> Unit,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(saved) }
    val jobs = rememberCoroutineScope()
    val typed = text.trim()
    // only the answer for exactly this text: editing the field drops the old one from the dialog, the row keeps its own
    val answer = check?.takeIf { it.token == typed }
    val name = answer?.name

    AuAlert(
        ScrobbleText.TokenRow,
        null,
        listOf(
            DialogAction(ScrobbleText.Save, main = true, enabled = typed.isNotEmpty()) { onSave(typed) },
            DialogAction(ScrobbleText.Check, enabled = typed.isNotEmpty() && !checking, closes = false) {
                onChecking(true)
                jobs.launch {
                    try {
                        val user = ListenBrainz.whoami(graph, typed)
                        onChecked(TokenCheck(typed, user))
                    } finally {
                        // closing the dialog mid-check cancels this coroutine: the row must not stay on "Memeriksa…"
                        onChecking(false)
                    }
                }
            },
            DialogAction(stringResource(R.string.look_cancel), cancel = true) {},
        ),
        onDismiss,
        AuIcons.Sync,
    ) {
        AuTextField(
            text,
            { text = it },
            hint = ScrobbleText.TokenRow,
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = PasswordVisualTransformation(),
        )
        val line =
            when {
                checking -> ScrobbleText.Checking
                answer == null -> null
                name != null -> stringResource(R.string.account_connected_as, name)
                else -> ScrobbleText.Refused
            }
        if (line != null) {
            Spacer(Modifier.height(8.dp))
            Text(line, style = Au.type.small.copy(fontWeight = FontWeight.Normal), color = Au.colors.muted)
        }
    }
}

/** One answer of "Periksa": [name] is the account the token belongs to, null when the service refused the token. */
private class TokenCheck(val token: String, val name: String?)
