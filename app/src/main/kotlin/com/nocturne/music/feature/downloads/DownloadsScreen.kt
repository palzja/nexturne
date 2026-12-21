package com.nocturne.music.feature.downloads

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.db.DownloadEntity
import com.nocturne.music.core.feature.ScreenScope
import com.nocturne.music.ui.components.BarAction
import com.nocturne.music.ui.components.InkTextButton
import com.nocturne.music.ui.components.Ts
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.screens.common.PageTopBar
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import com.nocturne.music.feature.library.Selection
import com.nocturne.music.feature.library.SelectionBar
import com.nocturne.music.feature.menus.MenuRow
import com.nocturne.music.feature.menus.MenuSheet
import com.nocturne.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The Downloads page: every row of the `download` table (newest first), a summary of what is on disk and, per row, the
 * actions the row's state allows. This screen owns no queue: [Downloads] and [DownloadEngine] do the work, the list only
 * reads the rows plus the engine's status and asks for cancel / retry / save / remove.
 *
 * The rows are not tappable on purpose: this page manages files, it never opens the song (so it needs no navigation).
 */
@Composable
internal fun DownloadsScreen(scope: ScreenScope) {
    val graph = scope.graph
    val context = LocalContext.current
    val rows by remember(graph) { graph.db.downloads().all() }.collectAsState(initial = emptyList())
    val doneBytes by remember(graph) { graph.db.downloads().doneBytes() }.collectAsState(initial = 0L)
    // Live transfers. The engine publishes one Active per running download with the bytes written so far, while the
    // database row is only written every ~500 ms and its `state` lags behind the queue: a running download read from
    // the row alone would sit at its last snapshot and a row just cancelled would still say RUNNING. The engine wins
    // whenever it knows the song.
    val status by DownloadEngine.status.collectAsState()
    val live = remember(status) { status.active.associateBy { it.songId } }
    // a download row stores only the song id; the title and the artist come from the song table, read off the main thread
    val meta = rememberSongMeta(graph, rows.map { it.songId })
    // Multi-selection of the rows (long-press starts it): a bulk remove or a bulk cancel of the queue.
    val selection = remember { Selection() }
    var bulkMenu by remember { mutableStateOf(false) }
    val keys = rows.map { it.songId }

    Column(Modifier.fillMaxSize().background(Au.colors.background)) {
        if (selection.active) {
            SelectionBar(
                count = selection.keys.size,
                allSelected = keys.isNotEmpty() && selection.keys.size == keys.size,
                onClose = { selection.clear() },
                onToggleAll = { selection.setAll(keys, selection.keys.size != keys.size) },
                onMenu = { bulkMenu = true },
            )
        } else {
            PageTopBar(stringResource(R.string.downloads_channel), scope.back)
        }
        LazyColumn(
            contentPadding = PaddingValues(bottom = scope.bottomPadding.calculateBottomPadding() + 8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "head") {
                Summary(rows.size, doneBytes, status) { Downloads.cancelAll(context, graph) }
            }
            if (rows.isEmpty()) {
                item(key = "empty") { NoDownloads() }
            }
            items(rows.size, key = { i -> rows[i].songId }) { i ->
                val row = rows[i]
                DownloadRow(
                    row = row,
                    meta = meta[row.songId],
                    active = live[row.songId],
                    selecting = selection.active,
                    selected = row.songId in selection.keys,
                    onClick = { if (selection.active) selection.toggle(row.songId) },
                    onLongClick = { selection.longPress(row.songId, i, keys) },
                    onCancel = { Downloads.cancel(context, graph, listOf(row.songId)) },
                    onRetry = { Downloads.enqueue(context, graph, listOf(row.songId)) },
                    onSave = { Downloads.saveToDevice(context, graph, row.songId) },
                    onRemove = { Downloads.remove(context, graph, listOf(row.songId)) },
                )
            }
        }
    }
    if (bulkMenu) {
        val chosen = rows.filter { it.songId in selection.keys }
        val busy = chosen.any { it.state == Downloads.QUEUED || it.state == Downloads.RUNNING || live.containsKey(it.songId) }
        MenuSheet(onDismiss = { bulkMenu = false }) {
            MenuRow(
                icon = AuIcons.Close,
                title = stringResource(R.string.downloads_list_cancel_all),
                enabled = busy,
                onClick = {
                    Downloads.cancel(context, graph, chosen.map { it.songId })
                    bulkMenu = false
                    selection.clear()
                },
            )
            MenuRow(
                icon = AuIcons.Trash,
                title = stringResource(R.string.menus_remove_download),
                destructive = true,
                onClick = {
                    Downloads.remove(context, graph, chosen.map { it.songId })
                    bulkMenu = false
                    selection.clear()
                },
            )
        }
    }
}

/** "3 · 42 MB": the size the app already shows elsewhere, through the platform's own short file size (StorageSettings). */
private fun sizeText(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

/** "3 Sep 2026" in the phone's language, as the statistics pages write dates. */
private fun doneDate(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()))

/** Title and artist of a song id; empty strings when the song is unknown (the id stands in for the title). */
private class SongMeta(val title: String, val artist: String)

/**
 * Joins the download rows to their songs off the main thread. The map survives recompositions and only the ids it does
 * not know yet are read, so the list costs one database read per new row instead of one per frame.
 */
@Composable
private fun rememberSongMeta(graph: AppGraph, ids: List<String>): Map<String, SongMeta> {
    var known by remember(graph) { mutableStateOf<Map<String, SongMeta>>(emptyMap()) }
    LaunchedEffect(ids) {
        val missing = ids.filter { it !in known }
        if (missing.isEmpty()) return@LaunchedEffect
        val songs = withContext(Dispatchers.IO) { missing.associateWith { id -> runCatching { graph.db.songs().get(id) }.getOrNull() } }
        known = known + songs.mapNotNull { (id, song) -> song?.let { id to SongMeta(it.title, it.artistNames) } }
    }
    return known
}

/**
 * The page header: what is downloaded in total, how many rows the list has, the Wi-Fi gate line and, while the queue
 * works, one way to stop all of it. Nothing else is bulk-actioned here (no "download all").
 */
@Composable
private fun Summary(count: Int, doneBytes: Long, status: DownloadEngine.Status, onCancelAll: () -> Unit) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.downloads_downloaded_songs),
                style = Ts.section,
                color = Au.colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text("$count · ${sizeText(context, doneBytes)}", style = Ts.secondary, color = Au.colors.muted, modifier = Modifier.padding(top = 2.dp))
            // the queue is parked, not failed: the rows stay queued until an unmetered network comes back
            if (status.pausedForWifi) {
                Text(
                    stringResource(R.string.downloads_wifi_only_waiting),
                    style = Ts.secondary,
                    color = Au.colors.muted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (status.busy) {
            InkTextButton(stringResource(R.string.downloads_list_cancel_all), onCancelAll, Modifier.padding(start = 8.dp))
        }
    }
}

/**
 * One download row: the song, its sizes, its state and the actions that state allows. The state is the engine's while a
 * transfer runs (see the comment in [DownloadsScreen]); sizes are the engine's bytes so the progress line moves.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadRow(
    row: DownloadEntity,
    meta: SongMeta?,
    active: DownloadEngine.Active?,
    selecting: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onSave: () -> Unit,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    // the engine is the authority while it knows the song: it tells the title it queued and the bytes written so far
    val state = if (active != null) Downloads.RUNNING else row.state
    val bytes = active?.bytes ?: row.bytes
    // the engine's length once it knows it (0 until the first answer), otherwise the length the row recorded
    val total = active?.total?.takeIf { it > 0 } ?: row.totalBytes
    val title = active?.title?.takeIf { it.isNotBlank() } ?: meta?.title?.takeIf { it.isNotBlank() } ?: row.songId
    val artist = meta?.artist.orEmpty()
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (selected) Modifier.background(Au.colors.surfaceHigh) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Ts.rowTitle, color = Au.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (artist.isNotEmpty()) {
                    Text(artist, style = Ts.secondary, color = Au.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    if (total > 0) "${sizeText(context, bytes)} / ${sizeText(context, total)}" else sizeText(context, bytes),
                    style = Ts.caption,
                    color = Au.colors.faint,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (selecting) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(checkedColor = Au.colors.text, uncheckedColor = Au.colors.muted, checkmarkColor = Au.colors.background),
                )
            } else if (state == Downloads.QUEUED || state == Downloads.RUNNING) {
                // a waiting or running row can only be stopped; the finished and the failed ones carry their actions below
                BarAction(AuIcons.Close, stringResource(R.string.downloads_cancel), onClick = onCancel)
            }
        }
        when (state) {
            Downloads.RUNNING -> {
                Text(stringResource(R.string.menus_downloading), style = Ts.secondary, color = Au.colors.muted, modifier = Modifier.padding(top = 4.dp))
                // determinate as soon as the engine knows the length, spinning while it does not
                if (total > 0) {
                    LinearProgressIndicator(
                        progress = { (bytes.toFloat() / total).coerceIn(0f, 1f) },
                        color = Au.colors.accent,
                        trackColor = Au.colors.surfaceHigh,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(2.dp),
                    )
                } else {
                    LinearProgressIndicator(
                        color = Au.colors.accent,
                        trackColor = Au.colors.surfaceHigh,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(2.dp),
                    )
                }
            }
            Downloads.QUEUED -> {
                Text(stringResource(R.string.downloads_list_queued), style = Ts.secondary, color = Au.colors.muted, modifier = Modifier.padding(top = 4.dp))
            }
            Downloads.DONE -> {
                val whenText = row.doneAt?.let { " · " + doneDate(it) }.orEmpty()
                Text(stringResource(R.string.downloads_list_done) + whenText, style = Ts.secondary, color = Au.colors.muted, modifier = Modifier.padding(top = 4.dp))
                if (!selecting) {
                    Row(Modifier.padding(top = 2.dp)) {
                        InkTextButton(stringResource(R.string.menus_save_device), onSave)
                        InkTextButton(stringResource(R.string.menus_remove_download), onRemove, Modifier.padding(start = 4.dp))
                    }
                }
            }
            // FAILED (and anything a future state ends up as): the row keeps the engine's technical message, the shared
            // mapping turns it into one short Indonesian line instead of showing that message
            else -> {
                Text(
                    stringResource(DownloadFailureReason.of(row.error)),
                    style = Ts.secondary,
                    color = Au.colors.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (!selecting) {
                    InkTextButton(stringResource(R.string.menus_download_retry), onRetry, Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

/** The empty state of the page: one centred line, no illustration. */
@Composable
private fun NoDownloads() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.downloads_list_empty), style = Ts.secondary, color = Au.colors.muted, textAlign = TextAlign.Center)
    }
}
