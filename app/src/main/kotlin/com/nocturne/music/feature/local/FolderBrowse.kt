package com.nocturne.music.feature.local

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nocturne.music.R
import com.nocturne.music.core.db.LocalFileEntity
import com.nocturne.music.core.feature.ScreenScope
import com.nocturne.music.feature.library.LibIcons
import com.nocturne.music.feature.playlists.ListRow
import com.nocturne.music.feature.playlists.SongListPage
import com.nocturne.music.ui.components.SpecRow
import com.nocturne.music.ui.components.Ts
import com.nocturne.music.ui.nav.Route
import com.nocturne.music.ui.screens.common.PageTopBar
import com.nocturne.music.ui.theme.Au

/**
 * "Folder": the phone music grouped by the folder it sits in, then the songs of the folder that was tapped.
 *
 * Why it exists: tags get edited, mistagged and left empty, but the folder a file sits in is the one thing the user
 * wrote himself. [LocalFileEntity.folder] is the path relative to its volume, so a song in `Music/Band/` shows up under
 * `Music/Band`, and its sub-folders stay separate rows instead of being folded into it.
 */
@Composable
fun FolderBrowseScreen(scope: ScreenScope) {
    val folder = scope.args["folder"]
    val songs by remember { scope.graph.db.songs().onDevice() }.collectAsState(initial = null)
    val files by remember { scope.graph.db.localFiles().present() }.collectAsState(initial = null)
    // the folder lives on local_file, the song row on song: join them by id, and drop anything the index does not know
    val pairs = remember(songs, files) {
        val folderOf = files.orEmpty().associate { it.songId to it.folder.trim().trimEnd('/') }
        songs.orEmpty().mapNotNull { s -> folderOf[s.id]?.let { f -> s to f } }
    }

    if (folder == null) {
        // one row per folder, with the number of songs the phone index has in it
        val groups = remember(pairs) {
            pairs.groupBy { it.second }.mapValues { (_, v) -> v.map { it.first } }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
        }
        Column(Modifier.fillMaxSize()) {
            PageTopBar(stringResource(R.string.library_folders), onBack = scope.back)
            if (groups.isEmpty()) {
                Text(
                    stringResource(R.string.library_folders_empty),
                    style = Ts.secondary,
                    color = Au.colors.muted,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                )
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = scope.bottomPadding.calculateBottomPadding() + 24.dp)) {
                    items(groups.keys.toList(), key = { it }) { path ->
                        FolderRow(
                            path = path,
                            count = groups[path].orEmpty().size,
                            onClick = { scope.open(Route.Feature(LocalScreens.FOLDERS, mapOf("folder" to path))) },
                        )
                    }
                }
            }
        }
    } else {
        val here = remember(pairs, folder) { pairs.filter { it.second == folder }.map { it.first }.sortedBy { it.title.lowercase() } }
        val rows = remember(here) { here.map { ListRow(it.id, it) } }
        val name = folder.substringAfterLast('/').ifEmpty { folder }
        SongListPage(
            scope = scope,
            title = name,
            rows = rows,
            queueTitle = name,
            emptyText = stringResource(R.string.library_folders_empty),
            header = {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
                    Text(name, style = Ts.pageTitle, color = Au.colors.text)
                    Text(
                        pluralStringResource(R.plurals.library_n_songs, here.size, here.size) + "  " + folder,
                        style = Ts.secondary,
                        color = Au.colors.muted,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            },
        )
    }
}

/** One folder: its last segment as the title, the whole relative path under it, and how many songs it holds. */
@Composable
private fun FolderRow(path: String, count: Int, onClick: () -> Unit) {
    val name = path.substringAfterLast('/').ifEmpty { path.ifEmpty { "/" } }
    SpecRow(
        title = name,
        subtitle = pluralStringResource(R.plurals.library_n_songs, count, count) + "  " + path,
        leading = { Icon(LibIcons.Folder, contentDescription = null, tint = Au.colors.muted) },
        onClick = onClick,
    )
}