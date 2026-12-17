package com.nocturne.music.feature.performance

import android.content.Context
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.feature.Feature
import com.nocturne.music.core.feature.SettingsGroup
import com.nocturne.music.core.feature.SettingsPage
import com.nocturne.music.ui.icons.AuIcons

/**
 * "Mode performa" (FEATURES 25.8): one central switch for every weak-phone decision (glass, lyric blur, animated
 * covers, motion, refresh rate, pictures, screens built ahead, share video size), with Otomatis, Hemat, Seimbang,
 * Maksimal and Kustom, and Tes HP. Listed first in [com.nocturne.music.core.feature.Features.all], so the level is known
 * before any other feature starts and before the first frame.
 */
object PerfFeature : Feature {
    override val id = "performance"

    override fun onAppStart(context: Context, graph: AppGraph) {
        PerfMode.start(context, graph)
    }

    override fun settingsPages(): List<SettingsPage> =
        listOf(
            SettingsPage(
                id = "performance",
                group = SettingsGroup.LOOK,
                title = R.string.perf_title,
                icon = AuIcons.Speed,
                order = 12,
                entries = PerfPage.entries,
            ) { PerfPage.Content(it) },
        )
}
