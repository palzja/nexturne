package com.nocturne.music.feature.seal

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.feature.Feature
import com.nocturne.music.core.seal.Sealed
import com.nocturne.music.core.seal.SealNotice
import com.nocturne.music.ui.settings.AuAlert
import com.nocturne.music.ui.settings.DialogAction
import com.nocturne.music.ui.theme.NocturneTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The notice of a copy of the app that is not recognised (docs/spec/SEAL.md): at the start the vault is opened once, and
 * when it stays closed (the APK was re-signed) one iOS alert says where to get the app. The server features switch
 * themselves off on their own (each one asks the vault); the player, the library, downloads, lyrics and YouTube Music
 * keep working. One zero-size host view per main screen draws the alert, like the updater's.
 */
object SealFeature : Feature {
    override val id = "seal"

    private const val MAIN = "com.nocturne.music.MainActivity"
    private const val HOST_TAG = "nocturne-seal-host"

    override fun onAppStart(context: Context, graph: AppGraph) {
        val app = context.applicationContext as? Application ?: return
        // reading the signature is a package-manager call: not on the main thread
        graph.scope.launch(Dispatchers.IO) { Sealed.available() }
        app.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) {
                    if (activity.javaClass.name == MAIN) attachHost(activity)
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

                override fun onActivityStarted(activity: Activity) {}

                override fun onActivityPaused(activity: Activity) {}

                override fun onActivityStopped(activity: Activity) {}

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

                override fun onActivityDestroyed(activity: Activity) {}
            },
        )
    }

    /** Adds the zero-size host view of the alert to [activity] once; the alert is a window of its own. */
    private fun attachHost(activity: Activity) {
        val decor = activity.window?.decorView ?: return
        if (decor.findViewWithTag<View>(HOST_TAG) != null) return
        runCatching {
            val view = ComposeView(activity)
            view.tag = HOST_TAG
            (activity as? LifecycleOwner)?.let { view.setViewTreeLifecycleOwner(it) }
            (activity as? SavedStateRegistryOwner)?.let { view.setViewTreeSavedStateRegistryOwner(it) }
            view.setContent { NocturneTheme { SealAlert() } }
            activity.addContentView(view, ViewGroup.LayoutParams(0, 0))
        }.onFailure { android.util.Log.w("NocturneSeal", "the notice could not be added", it) }
    }
}

/** The one alert: a title, one line and a single "OK". */
@Composable
internal fun SealAlert() {
    val visible by SealNotice.visible.collectAsState()
    if (!visible) return
    AuAlert(
        stringResource(R.string.seal_title),
        stringResource(R.string.seal_text),
        listOf(DialogAction(stringResource(R.string.look_ok), main = true) {}),
        onDismiss = { SealNotice.answer() },
    )
}
