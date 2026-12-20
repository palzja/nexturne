package com.nocturne.music.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.music.R
import com.nocturne.music.core.feature.ScreenScope
import com.nocturne.music.core.db.SongEntity
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.screens.common.PageTopBar
import com.nocturne.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Atur urutan": the hand-written order of one song list, moved with two arrows per row instead of a drag.
 *
 * Why arrows and not a drag: this list edits a stored order, and an arrow is exact - a drag on a long list with rows
 * that scroll under the finger is the gesture that goes wrong most often without a device to test on. The stored order
 * is what "Urutan sendiri" shows, so this page is the only place the order changes.
 *
 * The list argument is `liked` or `downloaded`, matching the collection screen that opens it.
 */
@Composable
internal fun OrderScreen(scope: ScreenScope) {
    val graph = scope.graph
    val prefs = graph.prefs
    val list = scope.args["list"] ?: "liked"
    val songs by remember(list) {
        if (list == "downloaded") graph.db.songs().downloaded() else graph.db.songs().liked()
    }.collectAsState(initial = emptyList())
    val work = rememberCoroutineScope()
    // the order on screen: the stored one first, then whatever it does not mention yet (a new song belongs at the end)
    var order by remember(list) { mutableStateOf(ManualOrder.of(prefs, list)) }
    val rows = remember(songs, order) { ManualOrder.apply(order, songs) }

    fun move(id: String, to: Int) {
        val ids = rows.map { it.id }
        work.launch {
            val next = ManualOrder.move(prefs, list, ids, id, to)
            withContext(Dispatchers.Main) { order = next }
        }
    }

    Column(Modifier.fillMaxSize().background(Au.colors.background)) {
        PageTopBar(stringResource(R.string.library_order_title), onBack = scope.back)
        Text(
            stringResource(R.string.library_order_hint),
            style = Au.type.caption,
            color = Au.colors.muted,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = scope.bottomPadding.calculateBottomPadding() + 24.dp)) {
            itemsIndexed(rows, key = { _, s -> s.id }) { index, song ->
                OrderRow(
                    position = index + 1,
                    song = song,
                    first = index == 0,
                    last = index == rows.lastIndex,
                    up = { move(song.id, index - 1) },
                    down = { move(song.id, index + 1) },
                )
            }
        }
    }
}

@Composable
private fun OrderRow(position: Int, song: SongEntity, first: Boolean, last: Boolean, up: () -> Unit, down: () -> Unit) {
    val c = Au.colors
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$position",
            style = Au.type.caption.copy(fontWeight = FontWeight.Normal),
            color = c.faint,
            modifier = Modifier.size(28.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(song.title, style = Au.type.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (song.artistNames.isNotBlank()) {
                Text(
                    song.artistNames,
                    style = Au.type.caption.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal),
                    color = c.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Arrow(AuIcons.ChevronUp, enabled = !first, onClick = up)
            Arrow(AuIcons.ChevronDown, enabled = !last, onClick = down)
        }
    }
}

/** One 40 dp target: dimmed instead of hidden at the ends, so the row keeps its shape while scrolling. */
@Composable
private fun Arrow(icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    val c = Au.colors
    androidx.compose.foundation.layout.Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(20.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(icon, null, tint = if (enabled) c.text else c.faint, modifier = Modifier.size(20.dp))
    }
}
