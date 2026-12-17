package com.nocturne.music.ui.screens.start

import com.nocturne.music.core.SafeIntent
import android.content.Context
import android.content.Intent
import android.nfc.NfcAdapter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.nocturne.music.MainActivity
import com.nocturne.music.R
import com.nocturne.music.core.feature.ScreenScope
import com.nocturne.music.feature.account.AccountPrefs
import com.nocturne.music.feature.account.YtSession
import com.nocturne.music.ui.nav.Route
import com.nocturne.music.ui.screens.common.YtScreens
import com.nocturne.music.ui.screens.common.say
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Intents the activity received (links, shared text, NFC, shortcuts); [StartHost] handles them. */
object IncomingLinks {
    const val ACTION_SEARCH = "com.nocturne.music.action.SEARCH"
    const val ACTION_LIBRARY = "com.nocturne.music.action.LIBRARY"

    val pending = MutableStateFlow<Intent?>(null)

    /** Call from the activity's onCreate (first creation only) and onNewIntent. */
    fun offer(intent: Intent?) {
        if (intent == null) return
        val a = intent.action
        if (a == Intent.ACTION_VIEW || a == Intent.ACTION_SEND || a == NfcAdapter.ACTION_NDEF_DISCOVERED || a == ACTION_SEARCH || a == ACTION_LIBRARY) {
            pending.value = intent
        }
    }
}

/** Process-wide start-up state: the splash plays once per process (not again on rotation). */
private object StartOnce {
    var splashDone = false
    var startedJobs = false
}

/**
 * The start-up layer above every screen (section 2): the brand splash, the welcome screen on first launch ([Welcome]),
 * incoming YouTube links and the launcher shortcuts. AppRoot draws it last, with the current screen's scope.
 */
@Composable
fun StartHost(scope: ScreenScope) {
    val context = scope.graph.app
    LaunchedEffect(Unit) {
        if (!StartOnce.startedJobs) {
            StartOnce.startedJobs = true
            publishShortcuts(context)
            // warm the YouTube engine (visitor id) a little after start
            scope.graph.scope.launch {
                delay(2500)
                runCatching { scope.graph.youtube.innerTube.visitorData() }
            }
        }
    }

    val pending by IncomingLinks.pending.collectAsState()
    // links and the welcome wait until the splash has gone: the page is built under its last hold, unseen
    val shown = com.nocturne.music.ui.components.Splash.gone
    LaunchedEffect(pending, shown) {
        if (!shown) return@LaunchedEffect
        val intent = pending ?: return@LaunchedEffect
        IncomingLinks.pending.value = null
        handle(intent, scope)
    }

    val welcomeDone by scope.graph.prefs.state(AccountPrefs.WelcomeDone)
    val session by YtSession.state.collectAsState()
    var showWelcome by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(welcomeDone, session) {
        // read the stored value, not the first default the state shows; once shown, the welcome stays until it is
        // finished (a restore that brings the setting back must not cut its onboarding off)
        if (session == null && !scope.graph.prefs.now(AccountPrefs.WelcomeDone)) showWelcome = true
    }
    if (showWelcome && shown) Welcome(scope) { scope.graph.prefs.put(AccountPrefs.WelcomeDone, true); showWelcome = false }

    // the brand splash is drawn once by the theme layer (ui/components/Splash.Overlay in AppRoot), so not here too
}

private fun handle(intent: Intent, scope: ScreenScope) {
    when (intent.action) {
        IncomingLinks.ACTION_SEARCH -> scope.open(Route.Search)
        IncomingLinks.ACTION_LIBRARY -> scope.open(if (YtScreens.exists("library")) Route.Feature("library") else Route.Library)
        Intent.ACTION_SEND -> {
            // the shared text of another app: read without ever throwing on a hostile Bundle (SEC-12)
            val text = SafeIntent.text(intent, Intent.EXTRA_TEXT)?.trim().orEmpty()
            if (text.isEmpty()) return
            val link = YtLinks.findIn(text)?.let { YtLinks.parse(it, allowBareId = false) }
            // text without a YouTube link becomes a search for that text
            if (link != null) YtLinks.open(link, scope) else scope.open(YtScreens.search(text.take(200)))
        }
        else -> {
            val uri = intent.dataString ?: return
            val link = YtLinks.parse(uri, allowBareId = false)
            if (link != null) YtLinks.open(link, scope) else scope.graph.app.say(R.string.start_link_unknown)
        }
    }
}

private fun publishShortcuts(context: Context) {
    runCatching {
        fun shortcut(id: String, action: String, label: Int) =
            ShortcutInfoCompat.Builder(context, id)
                .setShortLabel(context.getString(label))
                .setIcon(IconCompat.createWithResource(context, if (id == "search") R.drawable.look_shortcut_search else R.drawable.look_shortcut_library))
                .setIntent(Intent(context, MainActivity::class.java).setAction(action))
                .build()
        ShortcutManagerCompat.setDynamicShortcuts(
            context,
            listOf(
                shortcut("search", IncomingLinks.ACTION_SEARCH, R.string.start_shortcut_search),
                shortcut("library", IncomingLinks.ACTION_LIBRARY, R.string.start_shortcut_library),
            ),
        )
    }
}
