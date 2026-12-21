package com.nocturne.music.feature.library

import android.content.Context
import com.nocturne.music.AppGraph
import com.nocturne.music.core.feature.Feature
import com.nocturne.music.core.feature.FeatureScreen
import com.nocturne.music.core.feature.PlayerPlugin
import com.nocturne.music.core.feature.SettingsPage
import com.nocturne.music.feature.backup.BackupModule
import com.nocturne.music.feature.downloads.DownloadsModule
import com.nocturne.music.feature.local.LocalModule
import com.nocturne.music.feature.menus.Menus
import com.nocturne.music.feature.playlists.PlaylistScreens

/**
 * The Library tab and everything around it: collections, playlists, phone music, item menus, downloads and cache,
 * backup and imports.
 */
object LibraryFeature : Feature {
    override val id = "library"

    override fun onAppStart(context: Context, graph: AppGraph) {
        // first: finishes or undoes a restore that was cut off, before anything opens the database
        runCatching { BackupModule.onAppStart(context, graph) }
        Menus.install()
        runCatching { LocalModule.onAppStart(context, graph) }
        runCatching { DownloadsModule.onAppStart(context, graph) }
        // one backup a day into the folder the user picked, when that switch is on
        runCatching { com.nocturne.music.feature.backup.AutoBackup.start(context, graph) }
    }

    /** "Data": downloads, caches, backup and imports, and the history rows of the You feature. */
    override fun settingsPages(): List<SettingsPage> = listOf(com.nocturne.music.ui.settings.DataPage.page()) + com.nocturne.music.feature.downloads.DownloadsModule.settingsPages() + listOf(com.nocturne.music.feature.local.Duplicates.page())
    private val screenMap: Map<String, FeatureScreen> by lazy {
        mapOf(LibraryScreens.LIBRARY to FeatureScreen { LibraryScreen(it) }) + PlaylistScreens.all() + LocalModule.screens() +
            // the hand-written order of a collection list ("Atur urutan"), opened from that list's menu
            mapOf(ORDER_SONGS to FeatureScreen { OrderScreen(it) })
    }

    override fun screens(): Map<String, FeatureScreen> = screenMap

    override fun playerPlugin(): PlayerPlugin? = DownloadsModule.playerPlugin()

    /** Screen id of "Atur urutan"; the list is passed as the "list" argument ("liked" or "downloaded"). */
    const val ORDER_SONGS = "order_songs"
}

object LibraryScreens {
    /** The Library tab. */
    const val LIBRARY = "library"
}
