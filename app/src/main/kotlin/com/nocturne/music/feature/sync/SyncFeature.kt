package com.nocturne.music.feature.sync

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.nocturne.music.R
import com.nocturne.music.core.feature.Feature
import com.nocturne.music.core.feature.FeatureScreen
import com.nocturne.music.core.feature.SettingsGroup
import com.nocturne.music.core.feature.SettingsPage

/**
 * Sync with the Windows app (Nocturne PC, still named Auralys) by QR code (FEATURES.md section 28): a settings page under Library, the full screen
 * `Route.Feature("pc_sync")`, [SyncEntryRow] for the Backup and restore page, and nocturne://sync links (or the earlier zaneva://sync and auralys://sync)
 * ([SyncLinkActivity]).
 */
object SyncFeature : Feature {
    override val id: String = "sync"

    /** Screen id of the full sync screen. */
    const val SCREEN = "pc_sync"

    override fun onAppStart(context: android.content.Context, graph: com.nocturne.music.AppGraph) {
        // the safety backup before a merge is the same ZIP as Settings > Backup
        if (SyncHooks.writeBackup == null) {
            val app = context.applicationContext
            SyncHooks.writeBackup = { file -> com.nocturne.music.feature.backup.BackupWriter.write(app, graph, android.net.Uri.fromFile(file)) }
        }
    }

    override fun settingsPages(): List<SettingsPage> =
        listOf(
            SettingsPage(
                id = "pc_sync",
                group = SettingsGroup.ACCOUNT,
                title = R.string.sync_title,
                icon = SyncIcons.PhonePc,
                order = 60,
                rows = listOf(R.string.sync_scan, R.string.sync_paste),
            ) { s ->
                SyncFlow(graph = s.screen.graph, modifier = Modifier.fillMaxSize(), contentPadding = s.screen.bottomPadding)
            },
        )

    override fun screens(): Map<String, FeatureScreen> = mapOf(SCREEN to FeatureScreen { scope -> SyncFeatureScreen(scope) })
}
