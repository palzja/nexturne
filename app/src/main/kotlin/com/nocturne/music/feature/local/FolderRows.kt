package com.nocturne.music.feature.local

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nocturne.music.R
import com.nocturne.music.core.feature.SettingsScope
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.settings.ActionRow
import com.nocturne.music.ui.settings.SettingsSection
import com.nocturne.music.ui.settings.SettingsRow
import kotlinx.coroutines.launch
import java.io.File

/**
 * "Folder musik sendiri": the folders the user grants with the system picker, on top of what MediaStore indexes.
 *
 * The grant is persisted (`takePersistableUriPermission`), so the folder survives a restart without the picker being
 * opened again; a folder the user removes only loses its saved index on the next scan, because the scan is what decides
 * a file is gone - removing the row must not delete the library rows behind its back.
 */
@Composable
internal fun LocalFolderSection(s: SettingsScope) {
    val context = LocalContext.current
    val graph = s.screen.graph
    val prefs = graph.prefs
    val work = rememberCoroutineScope()
    var roots by remember { mutableStateOf(SafRoots.roots(prefs)) }

    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            // the grant has to outlive this activity or the folder is unreadable after a restart
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            work.launch {
                SafRoots.add(prefs, uri)
                roots = SafRoots.roots(prefs)
                LocalScanner.scan(context, graph)
            }
        }

    SettingsSection(R.string.settings_sec_local_folders) {
        ActionRow(R.string.local_folder_add, icon = AuIcons.Folder) { picker.launch(null) }
        if (roots.isEmpty()) {
            SettingsRow(stringResource(R.string.local_folder_none), icon = AuIcons.Folder, enabled = false)
        } else {
            roots.forEach { tree ->
                // the id reads "primary:Music/Band": that is what the user recognises, and it is what the provider stores
                val label = runCatching { Uri.decode(DocumentsContract.getTreeDocumentId(Uri.parse(tree))) }.getOrNull() ?: tree
                SettingsRow(
                    label,
                    icon = AuIcons.Folder,
                    value = stringResource(R.string.local_folder_remove),
                    onClick = {
                        work.launch {
                            SafRoots.remove(prefs, tree)
                            roots = SafRoots.roots(prefs)
                            LocalScanner.scan(context, graph)
                        }
                    },
                )
            }
        }
    }
}
