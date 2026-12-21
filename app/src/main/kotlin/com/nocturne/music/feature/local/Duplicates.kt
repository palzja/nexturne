package com.nocturne.music.feature.local

/*
 * "Duplicates" (Settings > Data): local music files that look like the same recording stored more than once.
 *
 * A duplicate here means: two or more files in the local_file table with the exact same duration in seconds and the
 * exact same size in bytes, both still present and both with a usable duration and size. That is a likely copy of one
 * recording under another name, folder or format container, with no audio decoding involved.
 *
 * It is not: an audio fingerprint match, a fuzzy/partial match, a tag (title/artist) match, or a comparison of files
 * whose metadata differs by even one second or one byte. Two different encodes of the same song will usually not be
 * listed, and a false "duplicate" is only possible if two different recordings happen to have the same duration and
 * byte size.
 */

import android.app.Activity
import android.content.ContentUris
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.format.Formatter
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.db.LocalFileEntity
import com.nocturne.music.core.feature.SettingsGroup
import com.nocturne.music.core.feature.SettingsPage
import com.nocturne.music.core.feature.SettingsScope
import com.nocturne.music.ui.components.InkTextButton
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.settings.ActionRow
import com.nocturne.music.ui.settings.InfoRow
import com.nocturne.music.ui.settings.SettingsRow
import com.nocturne.music.ui.settings.SettingsSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One likely duplicate: [files] all share [key] (duration + size), so the first file's size and length describe them all. */
internal class DupGroup(val key: String, val files: List<LocalFileEntity>) {
    val sizeBytes: Long get() = files.first().sizeBytes

    val durationSec: Int get() = files.first().durationSec
}

internal object Duplicates {
    /** Settings page id; the Data page opens it by this name. */
    const val ID = "duplicates"
    private const val TAG = "NocturneDuplicates"

    /**
     * Reads the local file table off the main thread and returns the duplicate groups, largest wasted space first.
     *
     * Identity is duration (whole seconds) plus byte size: two files of the same recording have the same length and
     * the same payload size even when they sit in different folders or were copied under another name. Rows that are
     * missing on disk, or carry no duration/size, cannot be compared and are dropped.
     */
    suspend fun groups(graph: AppGraph): List<DupGroup> {
        val rows = withContext(Dispatchers.IO) { graph.db.localFiles().all() }
        return buildGroups(rows)
    }

    private fun buildGroups(rows: List<LocalFileEntity>): List<DupGroup> =
        rows
            .filter { it.missingSince == null && it.durationSec > 0 && it.sizeBytes > 0 }
            .groupBy { "${it.durationSec}:${it.sizeBytes}" }
            .filterValues { it.size >= 2 }
            .map { (key, files) -> DupGroup(key, files) }
            .sortedByDescending { (it.files.size - 1) * it.sizeBytes }

    fun page(): SettingsPage =
        SettingsPage(
            id = ID,
            group = SettingsGroup.DATA,
            title = R.string.dup_title,
            icon = AuIcons.Copy,
            order = 40,
            rows = listOf(R.string.dup_title, R.string.dup_rescan),
            content = { DuplicatesContent(it) },
        )

    @Composable
    private fun DuplicatesContent(s: SettingsScope) {
        val context = LocalContext.current
        val graph = s.screen.graph
        val work = rememberCoroutineScope()
        var rows by remember { mutableStateOf<List<LocalFileEntity>?>(null) }
        var pending by remember { mutableStateOf<LocalFileEntity?>(null) }

        LaunchedEffect(graph) {
            rows = runCatching { withContext(Dispatchers.IO) { graph.db.localFiles().all() } }.getOrDefault(emptyList())
        }
        val list = rows
        val groups = remember(list) { list?.let { buildGroups(it) } }

        val deleter =
            rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
                val file = pending
                pending = null
                if (result.resultCode == Activity.RESULT_OK && file != null) {
                    rows = rows?.filterNot { it.songId == file.songId }
                    Toast.makeText(context, R.string.dup_deleted, Toast.LENGTH_SHORT).show()
                    LocalScanner.start(context, graph)
                }
            }

        fun removeFromState(file: LocalFileEntity) {
            rows = rows?.filterNot { it.songId == file.songId }
        }

        fun delete(file: LocalFileEntity) {
            if (file.mediaId > 0) {
                if (Build.VERSION.SDK_INT >= 30) {
                    runCatching {
                        // the row's own uri is the MediaStore item; a delete request takes content uris, not the numeric id
                        val target = Uri.parse(file.uri).takeIf { it.scheme == "content" } ?: ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, file.mediaId)
                        val sender = MediaStore.createDeleteRequest(context.contentResolver, listOf(target))
                        pending = file
                        deleter.launch(IntentSenderRequest.Builder(sender.intentSender).build())
                    }.onFailure {
                        Log.w(TAG, "delete request failed for ${file.songId}", it)
                        pending = null
                        Toast.makeText(context, R.string.dup_delete_failed, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    // shortcut: deleting a MediaStore file below API 30 needs WRITE_EXTERNAL_STORAGE, hide the action until that is worth adding
                    Toast.makeText(context, R.string.dup_needs_android11, Toast.LENGTH_SHORT).show()
                }
                return
            }
            // SAF document: the persisted grant is read-only, so the provider may refuse; report instead of crashing
            work.launch {
                val ok =
                    withContext(Dispatchers.IO) {
                        runCatching {
                            DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(file.uri))
                        }.getOrDefault(false)
                    }
                if (ok) {
                    removeFromState(file)
                    Toast.makeText(context, R.string.dup_deleted, Toast.LENGTH_SHORT).show()
                    LocalScanner.start(context, graph)
                } else {
                    Toast.makeText(context, R.string.dup_delete_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(bottom = s.screen.bottomPadding.calculateBottomPadding() + 16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                SettingsSection(null) {
                    ActionRow(
                        title = R.string.dup_rescan,
                        subtitle = stringResource(R.string.dup_subtitle),
                        icon = AuIcons.Drive,
                        onClick = { LocalScanner.start(context, graph) },
                    )
                }
            }
            if (Build.VERSION.SDK_INT < 30) {
                item {
                    SettingsSection(null) {
                        InfoRow(stringResource(R.string.dup_needs_android11), icon = AuIcons.Info)
                    }
                }
            }
            when {
                groups == null -> Unit
                groups.isEmpty() ->
                    item {
                        SettingsSection(null) {
                            InfoRow(stringResource(R.string.dup_empty), icon = AuIcons.Info)
                        }
                    }
                else ->
                    items(groups, key = { it.key }) { group ->
                        SettingsSection(
                            title = pluralStringResource(R.plurals.dup_group_header, group.files.size, group.files.size, formatSize(context, group.sizeBytes)),
                        ) {
                            for (file in group.files) {
                                val folder = file.folder.trim().trimEnd('/')
                                val subtitle =
                                    if (folder.isEmpty()) formatSize(context, file.sizeBytes)
                                    else "$folder · ${formatSize(context, file.sizeBytes)}"
                                SettingsRow(
                                    title = file.fileName,
                                    subtitle = subtitle,
                                    trailing =
                                        if (Build.VERSION.SDK_INT >= 30) {
                                            { InkTextButton(stringResource(R.string.dup_delete), onClick = { delete(file) }) }
                                        } else {
                                            null
                                        },
                                )
                            }
                        }
                    }
            }
        }
    }

    private fun formatSize(context: android.content.Context, bytes: Long): String =
        Formatter.formatShortFileSize(context, bytes)
}
