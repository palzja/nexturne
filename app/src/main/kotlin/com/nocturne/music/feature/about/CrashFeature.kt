package com.nocturne.music.feature.about

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.feature.Feature
import com.nocturne.music.core.feature.FeatureScreen
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.settings.SettingsRow
import com.nocturne.music.ui.theme.AuActionSheet
import com.nocturne.music.ui.theme.SheetAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Crash reports are kept only on the phone. The main process prunes old reports about 3 s after it starts, and the
 * privacy row ([CrashConsentRow]) controls whether new reports are retained locally.
 *
 * Nothing is uploaded: reports stay on the device, can be inspected on the crash screen or explicitly shared, and are
 * pruned by age and count.
 */
object CrashFeature : Feature {
    override val id = "crash"

    private const val PRUNE_DELAY_MS = 3_000L

    override fun onAppStart(context: Context, graph: AppGraph) {
        graph.scope.launch(Dispatchers.IO) {
            delay(PRUNE_DELAY_MS)
            prune(context)
        }
    }

    override fun screens(): Map<String, FeatureScreen> = emptyMap()

    /**
     * Applies retention preference and prunes reports that are old or over the count limit. Never throws.
     */
    internal fun prune(context: Context) {
        try {
            val files = context.filesDir
            val now = System.currentTimeMillis()
            if (CrashStore.readRetention(files) == CrashRetention.DISCARD) CrashStore.deleteAll(files)
            else CrashStore.prune(files, now)
        } catch (_: Exception) {
        }
    }
}

/**
 * The privacy row for local crash-report retention. Reports are never uploaded; sharing happens only when the user
 * explicitly chooses "Bagikan laporan" on the crash screen.
 */
@Composable
fun CrashConsentRow(graph: AppGraph) {
    val context = LocalContext.current
    var retention by remember { mutableStateOf<CrashRetention?>(null) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { retention = withContext(Dispatchers.IO) { CrashStore.readRetention(context.filesDir) } }
    val labelOf: @Composable (CrashRetention) -> String = {
        stringResource(
            when (it) {
                CrashRetention.KEEP -> R.string.crash_mode_always
                CrashRetention.DISCARD -> R.string.crash_mode_never
            },
        )
    }
    SettingsRow(
        stringResource(R.string.crash_row_title),
        subtitle = stringResource(R.string.crash_row_summary),
        icon = AuIcons.Bug,
        onClick = { open = true },
        value = retention?.let { labelOf(it) },
    )
    if (open) {
        val actions =
            CrashRetention.entries.map { choice ->
                SheetAction(labelOf(choice), selected = choice == retention) {
                    retention = choice
                    graph.scope.launch(Dispatchers.IO) {
                        val files = context.filesDir
                        CrashStore.writeRetention(files, choice)
                        CrashFeature.prune(context)
                    }
                }
            }
        AuActionSheet(stringResource(R.string.crash_row_title), null, actions, onDismiss = { open = false })
    }
}
