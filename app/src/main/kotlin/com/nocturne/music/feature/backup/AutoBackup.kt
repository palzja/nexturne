package com.nocturne.music.feature.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.nocturne.music.core.feature.SettingsScope
import com.nocturne.music.core.settings.Pref
import com.nocturne.music.feature.library.Msg
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.settings.ActionRow
import com.nocturne.music.ui.settings.InfoRow
import com.nocturne.music.ui.settings.SwitchRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Settings of the daily backup. [Tree] is a SAF tree Uri the user granted, kept as its string; empty = no folder chosen,
 * which is also why an enabled switch alone backs up nothing.
 */
internal object AutoBackupPrefs {
    val Enabled = Pref.bool("backup_auto_enabled", false)
    val Tree = Pref.string("backup_auto_tree", "")
    val LastAt = Pref.long("backup_auto_last_at", 0L)
}

/**
 * One backup a day into the folder the user picked, checked when the app starts.
 *
 * Not WorkManager: this project has no androidx.work dependency, and a phone app that is opened every day only needs the
 * check at start, which costs nothing when a backup already ran.
 */
internal object AutoBackup {
    private const val TAG = "NocturneBackup"
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    /** One writer at a time: two copies of the database taken at once are not what either caller expects. */
    private val running = AtomicBoolean(false)

    /** Called once from Application.onCreate: returns at once, the check runs on IO. Never throws into the caller. */
    fun start(context: Context, graph: AppGraph) {
        val app = context.applicationContext
        graph.scope.launch(Dispatchers.IO) {
            try {
                val prefs = graph.prefs
                if (!prefs.now(AutoBackupPrefs.Enabled)) return@launch
                val tree = prefs.now(AutoBackupPrefs.Tree)
                if (tree.isEmpty()) return@launch
                val last = prefs.now(AutoBackupPrefs.LastAt)
                // a negative elapsed means the clock moved backwards: skip rather than hide the real time of the last backup
                if (last > 0L && System.currentTimeMillis() - last < DAY_MS) return@launch
                // a manual backup or a restore is running: its VACUUM INTO and its database swap must not overlap
                if (BackupRun.work != BackupRun.Work.NONE) return@launch
                run(app, graph, tree, quiet = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "automatic backup skipped", e)
            }
        }
    }

    /** The "Cadangkan sekarang" row: the same backup, without waiting for the day. */
    fun runNow(context: Context, graph: AppGraph) {
        val app = context.applicationContext
        graph.scope.launch(Dispatchers.IO) {
            try {
                val tree = graph.prefs.now(AutoBackupPrefs.Tree)
                if (tree.isEmpty()) return@launch
                run(app, graph, tree, quiet = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "backup now failed", e)
            }
        }
    }

    private suspend fun run(context: Context, graph: AppGraph, tree: String, quiet: Boolean) {
        if (!running.compareAndSet(false, true)) return
        try {
            write(context, graph, tree)
            graph.prefs.set(AutoBackupPrefs.LastAt, System.currentTimeMillis())
            if (!quiet) Msg.show(context, R.string.backup_done)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "automatic backup failed", e)
            if (!quiet) Msg.show(context, R.string.backup_failed)
        } finally {
            running.set(false)
        }
    }

    /**
     * Writes one backup into the granted tree. createDocument is called on the tree's own document Uri: a tree grant
     * allows creating a child there, so no listChildren round trip is needed.
     */
    private suspend fun write(context: Context, graph: AppGraph, tree: String) {
        val treeUri = Uri.parse(tree)
        val dir = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        val name = "Nocturne_auto_" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".backup"
        // octet-stream, like the manual backup, so the ".backup" name stays as it is
        val doc = DocumentsContract.createDocument(context.contentResolver, dir, "application/octet-stream", name)
            ?: throw IOException("cannot create $name")
        try {
            BackupWriter.write(context, graph, doc)
        } catch (e: Exception) {
            // a half-written ZIP would only fill the folder and confuse the restore picker
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, doc) }
                .onFailure { Log.w(TAG, "half-written backup not deleted", it) }
            throw e
        }
    }

    /**
     * The rows of the backup group: the switch, the folder, and the last run. Drawn in the existing section, so the page
     * keeps its group title and card.
     */
    @Composable
    internal fun AutoBackupRows(scope: SettingsScope) {
        val context = LocalContext.current
        val graph = scope.screen.graph
        val prefs = graph.prefs
        val tree by prefs.state(AutoBackupPrefs.Tree)
        val last by prefs.state(AutoBackupPrefs.LastAt)
        var folder by remember { mutableStateOf<String?>(null) }

        // the provider is queried off the main thread: a name lookup may hit the disk
        LaunchedEffect(tree) { folder = withContext(Dispatchers.IO) { folderName(context, tree) } }

        val picker =
            rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                if (uri == null) return@rememberLauncherForActivityResult
                // without the persisted grant the folder is unreadable after a restart, and the backup would fail silently
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }.onFailure { Log.w(TAG, "backup folder grant not kept", it) }
                prefs.put(AutoBackupPrefs.Tree, uri.toString())
            }

        SwitchRow(
            prefs = prefs,
            pref = AutoBackupPrefs.Enabled,
            title = R.string.autob_title,
            subtitle = R.string.autob_on,
            icon = AuIcons.EventRepeat,
            // an enabled switch without a folder has nowhere to write: the hint explains why it is grey
            enabled = tree.isNotEmpty(),
            subtitleText = if (tree.isEmpty()) stringResource(R.string.autob_needs_folder) else null,
        )
        if (tree.isEmpty()) {
            ActionRow(R.string.autob_folder, subtitle = stringResource(R.string.autob_folder_none), icon = AuIcons.Drive) { picker.launch(null) }
        } else {
            ActionRow(R.string.autob_folder_change, icon = AuIcons.Drive, value = folder) { picker.launch(null) }
            ActionRow(R.string.autob_now, icon = AuIcons.CloudUpload) { AutoBackup.runNow(context, graph) }
        }
        InfoRow(stringResource(R.string.autob_last), value = if (last > 0L) lastText(last) else stringResource(R.string.autob_never))
    }

    /** The folder's own display name, as the user sees it in the picker; the tree id is the fallback. */
    private fun folderName(context: Context, tree: String): String? {
        if (tree.isEmpty()) return null
        val treeUri = Uri.parse(tree)
        val id = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        val doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
        val name =
            runCatching {
                context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
        return name?.takeIf { it.isNotBlank() } ?: id.substringAfterLast('/').substringAfterLast(':')
    }

    private fun lastText(at: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(at))
}
