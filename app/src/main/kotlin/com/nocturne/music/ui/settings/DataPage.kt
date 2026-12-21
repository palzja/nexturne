package com.nocturne.music.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nocturne.music.R
import com.nocturne.music.core.feature.SettingsGroup
import com.nocturne.music.core.feature.SettingsPage
import com.nocturne.music.core.feature.SettingsScope
import com.nocturne.music.feature.backup.BackupEntries
import com.nocturne.music.feature.backup.BackupSections
import com.nocturne.music.feature.downloads.StorageSettings
import com.nocturne.music.feature.local.Duplicates
import com.nocturne.music.feature.you.PrivacyEntries
import com.nocturne.music.feature.you.PrivacySections
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.nav.Route
import com.nocturne.music.ui.settings.ActionRow
import com.nocturne.music.ui.settings.SettingsSection

/**
 * "Data" (a part of the settings hub): what the app keeps on the phone, in one page. Downloads and the two caches
 * (downloads feature), backup and the playlist imports (backup feature), listening and search history (You feature).
 */
internal object DataPage {
    const val ID = "data"

    fun page(): SettingsPage =
        SettingsPage(
            id = ID,
            group = SettingsGroup.DATA,
            title = R.string.settings_part_data,
            icon = AuIcons.Storage,
            order = 10,
            entries = StorageSettings.entries + BackupEntries + PrivacyEntries,
        ) { Content(it) }

    @Composable
    private fun Content(s: SettingsScope) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = s.screen.bottomPadding.calculateBottomPadding() + 16.dp)) {
            StorageSettings.Sections(s)
            // folders the user picked with the system picker, kept apart from the MediaStore index
            com.nocturne.music.feature.local.LocalFolderSection(s)
            SettingsSection(R.string.dup_title) {
                ActionRow(R.string.dup_title, subtitle = stringResource(R.string.dup_subtitle), icon = AuIcons.Copy) {
                    s.screen.open(Route.Settings(Duplicates.ID))
                }
            }
            BackupSections(s)
            PrivacySections(s)
        }
    }
}
