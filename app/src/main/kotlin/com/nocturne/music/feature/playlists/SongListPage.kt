package com.nocturne.music.feature.playlists

import androidx.compose.ui.platform.LocalDensity
import com.nocturne.music.ui.components.DragGrip
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.nocturne.music.R
import com.nocturne.music.core.db.SongEntity
import com.nocturne.music.core.feature.ScreenScope
import com.nocturne.music.feature.library.BarIcon
import com.nocturne.music.feature.library.DlState
import com.nocturne.music.feature.library.DraggableScrollbar
import com.nocturne.music.feature.library.EmptyMessage
import com.nocturne.music.feature.library.LibIcons
import com.nocturne.music.feature.library.LibSearchField
import com.nocturne.music.feature.library.LibTopBar
import com.nocturne.music.feature.library.PlayerOps
import com.nocturne.music.feature.library.Selection
import com.nocturne.music.feature.library.SelectionBar
import com.nocturne.music.feature.library.SongItemRow
import com.nocturne.music.feature.library.SongSort
import com.nocturne.music.feature.library.Text
import com.nocturne.music.feature.library.rememberDebounced
import com.nocturne.music.feature.library.rememberDownloadStates
import com.nocturne.music.feature.library.toTrack
import com.nocturne.music.feature.menus.MenuContext
import com.nocturne.music.feature.menus.Menus
import com.nocturne.music.feature.menus.SelectionKind
import com.nocturne.music.feature.menus.SelectionMenuSheet
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.nav.Route
import com.nocturne.music.ui.theme.Au
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** One row of a song list page. [key] is unique per row (a song can be twice in a playlist). */
class ListRow(val key: String, val song: SongEntity, val position: Int = -1, val rank: Int? = null)

/** The shared song sort (Songs tab, auto playlists, Cached): [addedOf] gives each song's "date added". */
fun sortSongs(list: List<SongEntity>, sort: SongSort, desc: Boolean, byAlbumToo: Boolean = false, addedOf: (SongEntity) -> Long?): List<SongEntity> {
    val cmp: Comparator<SongEntity> =
        when (sort) {
            SongSort.ADDED -> compareBy { addedOf(it) ?: 0L }
            SongSort.NAME -> Comparator { a, b -> Text.byName.compare(a.title, b.title) }
            SongSort.ARTIST ->
                Comparator<SongEntity> { a, b -> Text.byName.compare(a.artistNames, b.artistNames) }
                    .let { c -> if (byAlbumToo) c.then { a, b -> Text.byName.compare(a.albumTitle.orEmpty(), b.albumTitle.orEmpty()) } else c }
                    .then { a, b -> Text.byName.compare(a.title, b.title) }
            SongSort.PLAY_TIME -> compareBy { it.totalPlayMs }
            // the caller already applied the hand-written order; re-sorting it would undo the drags
            SongSort.CUSTOM -> return list
        }
    return list.sortedWith(if (desc) cmp.reversed() else cmp)
}
/**
 * A page that lists songs (spec 8): the hero header and the sort row scroll with the list under the transparent 64 dp
 * bar (its scrim fades in from 180 dp over 110 dp); selection keeps the header and the bar ("N dipilih" / "N lagu",
 * select all, the selection sheet); search turns the bar title into the field and hides the header; drag-to-reorder
 * ([onMove], positions = row index) from the grip, or from a long press anywhere on the row when [rowDrag] is set
 * (the row itself then starts a drag instead of a selection), swipe-to-remove ([onSwipeRemove]), pull-to-refresh
 * ([onRefresh]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongListPage(
    scope: ScreenScope,
    title: String,
    rows: List<ListRow>?,
    queueTitle: String,
    emptyText: String,
    selectionKind: SelectionKind = SelectionKind.STORED,
    playlistId: String? = null,
    menuContext: (ListRow) -> MenuContext = { MenuContext() },
    header: @Composable () -> Unit,
    barActions: (@Composable RowScope.() -> Unit)? = null,
    showRank: Boolean = false,
    isDisabled: (SongEntity) -> Boolean = { false },
    onMove: ((Int, Int) -> Unit)? = null,
    /** When true a long press on a row starts the drag, and the row's long press no longer starts a selection. */
    rowDrag: Boolean = false,
    onSwipeRemove: ((ListRow) -> Unit)? = null,
    onRefresh: (suspend () -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    selection: Selection = remember { Selection() },
    onMoreRow: ((ListRow) -> Unit)? = null,
    selectionMenu: (@Composable (List<ListRow>, () -> Unit, () -> Unit) -> Unit)? = null,
    lyingDots: Boolean = false,
    countAsSongs: Boolean = true,
    showLibrary: Boolean = true,
    emptyAsMark: Boolean = true,
    fab: @Composable BoxScope.(LazyListState) -> Unit = {},
) {
    val context = LocalContext.current
    val ui = rememberCoroutineScope()
    val selectionMenuOverride = selectionMenu
    var selectionMenu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val states by rememberDownloadStates(scope.graph)
    val nowPlaying = scope.player.current?.mediaId
    val playing = scope.player.isPlaying
    val density = LocalDensity.current.density

    val all = rows.orEmpty()
    val shown =
        remember(all, query, searching) {
            if (!searching || query.isBlank()) {
                all
            } else {
                val f = Text.fold(query.trim())
                all.filter { Text.matches(it.song.title, f) || Text.matches(it.song.artistNames, f) }
            }
        }
    // the order while dragging (rows are copied in when no drag runs)
    val order = remember { mutableStateListOf<ListRow>() }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragFrom by remember { mutableStateOf(-1) }
    LaunchedEffect(shown) {
        if (dragKey == null) {
            order.clear()
            order.addAll(shown)
        }
    }
    val reorderable = onMove != null && !searching && !selection.active
    // the grip and a long press on the row drive the same drag
    fun startDrag(key: String) {
        dragKey = key
        dragFrom = order.indexOfFirst { it.key == key }
        dragOffset = 0f
    }
    fun endDrag() {
        val to = order.indexOfFirst { it.key == dragKey }
        val from = dragFrom
        dragKey = null
        dragOffset = 0f
        if (from >= 0 && to >= 0 && from != to) onMove?.invoke(from, to)
    }
    fun cancelDrag() {
        dragKey = null
        dragOffset = 0f
    }
    fun stepDrag(change: PointerInputChange, amount: Offset) {
        change.consume()
        dragOffset += amount.y
        val info = listState.layoutInfo.visibleItemsInfo
        val me = info.firstOrNull { it.key == dragKey } ?: return
        val center = me.offset + dragOffset + me.size / 2f
        val target =
            info.firstOrNull { o -> o.key != dragKey && order.any { it.key == o.key } && center > o.offset && center < o.offset + o.size }
                ?: return
        val a = order.indexOfFirst { it.key == dragKey }
        val b = order.indexOfFirst { it.key == target.key }
        if (a < 0 || b < 0) return
        order.add(b, order.removeAt(a))
        dragOffset -= (target.offset - me.offset)
    }
    val list = if (order.size == shown.size) order else shown
    val tracks = remember(list.toList()) { list.map { it.song.toTrack() } }
    // an empty list shows no header and no sort row, only the empty state under the bar (spec 8.4)
    val empty = rows != null && all.isEmpty() && !searching
    val showHeader = !searching && !empty
    val scrim: () -> Float = { if (searching) 1f else if (!showHeader) 0f else com.nocturne.music.ui.components.heroScrim(listState, density) }

    fun play(i: Int) = PlayerOps.playOrToggle(context, ui, scope.player, tracks, i, queueTitle)

    Box(Modifier.fillMaxSize().background(Au.colors.background)) {
        val content: @Composable () -> Unit = {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(top = if (showHeader) 0.dp else com.nocturne.music.ui.components.topRoom(), bottom = scope.bottomPadding.calculateBottomPadding()),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (showHeader) item(key = "header") { header() }
                if (barActions != null && !empty) {
                    // the sort row under the header (it stays while searching)
                    item(key = "bar") { Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically, content = barActions) }
                }
                if (empty) {
                    item(key = "empty") {
                        if (emptyAsMark) EmptyMessage(emptyText) else androidx.compose.material3.Text(emptyText, style = com.nocturne.music.ui.components.Ts.body, color = Au.colors.text, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp))
                    }
                } else if (searching && list.isEmpty() && query.isNotBlank() && selectionKind == SelectionKind.CACHE) {
                    item(key = "none") { EmptyMessage(stringResource(R.string.library_no_results)) }
                }
                itemsIndexed(list, key = { _, r -> r.key }, contentType = { _, _ -> "row" }) { i, r ->
                    val dragging = dragKey == r.key
                    val rowModifier =
                        (if (dragging) Modifier.zIndex(1f).graphicsLayer { translationY = dragOffset } else Modifier.animateItem())
                            .then(
                                if (rowDrag && reorderable) {
                                    Modifier.pointerInput(r.key) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { startDrag(r.key) },
                                            onDragEnd = { endDrag() },
                                            onDragCancel = { cancelDrag() },
                                            onDrag = { change, amount -> stepDrag(change, amount) },
                                        )
                                    }
                                } else {
                                    Modifier
                                },
                            )
                    val songRow: @Composable (Modifier) -> Unit = { m ->
                        val s = r.song
                        val more = { if (onMoreRow != null) onMoreRow(r) else Menus.openSong(s, menuContext(r)) }
                        SongItemRow(
                            song = s,
                            modifier = m,
                            playing = s.id == nowPlaying,
                            isPlaying = playing,
                            download = states[s.id] ?: DlState.NONE,
                            showLibrary = showLibrary,
                            index = if (showRank) r.rank ?: (i + 1) else null,
                            selecting = selection.active,
                            selected = r.key in selection.keys,
                            enabled = !isDisabled(s),
                            lyingDots = lyingDots,
                            trailing =
                                if (reorderable) {
                                    {
                                        // the 2 x 3 dot grip: dragging it moves the row at once (spec 8.6)
                                        DragGrip(
                                            Modifier.pointerInput(r.key) {
                                                detectDragGestures(
                                                    onDragStart = { startDrag(r.key) },
                                                    onDragEnd = { endDrag() },
                                                    onDragCancel = { cancelDrag() },
                                                    onDrag = { change, amount -> stepDrag(change, amount) },
                                                )
                                            },
                                        )
                                    }
                                } else {
                                    null
                                },
                            onClick = {
                                if (selection.active) selection.toggle(r.key) else play(list.indexOf(r).coerceAtLeast(0))
                            },
                            onLongClick = if (rowDrag && reorderable) null else ({ selection.longPress(r.key, i, list.map { it.key }) }),
                            onMore = more,
                        )
                    }
                    if (onSwipeRemove != null && reorderable) {
                        SwipeToRemove(rowModifier, onRemove = { onSwipeRemove(r) }) { songRow(Modifier) }
                    } else {
                        songRow(rowModifier)
                    }
                }
            }
        }
        if (onRefresh != null) {
            var refreshing by remember { mutableStateOf(false) }
            val pull = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
            val top = com.nocturne.music.ui.components.topRoom()
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    refreshing = true
                    ui.launch {
                        runCatching { onRefresh() }
                        refreshing = false
                    }
                },
                state = pull,
                indicator = { androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator(state = pull, isRefreshing = refreshing, modifier = Modifier.align(Alignment.TopCenter).padding(top = top)) },
                modifier = Modifier.fillMaxSize(),
            ) { content() }
        } else {
            Box(Modifier.fillMaxSize()) { content() }
        }
        DraggableScrollbar(listState, topPadding = com.nocturne.music.ui.components.topRoom(), bottomPadding = scope.bottomPadding.calculateBottomPadding())
        fab(listState)
        when {
            selection.active -> {
                val keys = list.map { it.key }
                androidx.activity.compose.BackHandler { selection.clear() }
                SelectionBar(
                    count = selection.keys.size,
                    allSelected = keys.isNotEmpty() && selection.keys.size == keys.size,
                    onClose = { selection.clear() },
                    onToggleAll = { selection.setAll(keys, selection.keys.size != keys.size) },
                    onMenu = { selectionMenu = true },
                    title = if (countAsSongs) pluralStringResource(R.plurals.library_n_songs, selection.keys.size, selection.keys.size) else null,
                    scrim = scrim,
                )
            }
            searching ->
                com.nocturne.music.ui.screens.pages.ListSearchBar(query, { query = it }, "") {
                    searching = false
                    query = ""
                }
            else ->
                com.nocturne.music.ui.screens.pages.HeroBar(if (empty) "" else title, scrim, scope.back) {
                    com.nocturne.music.ui.components.BarAction(AuIcons.Search, stringResource(R.string.library_search), tint = Au.colors.text) { searching = true }
                }
        }
    }

    if (selectionMenu && selectionMenuOverride != null) {
        selectionMenuOverride(list.filter { it.key in selection.keys }, { selectionMenu = false }, { selection.clear() })
    } else if (selectionMenu) {
        val chosen = list.filter { it.key in selection.keys }
        SelectionMenuSheet(
            scope = scope,
            songs = chosen.map { it.song },
            kind = selectionKind,
            playlistId = playlistId,
            positions = if (playlistId != null) chosen.map { it.position }.filter { it >= 0 } else emptyList(),
            onDismiss = { selectionMenu = false },
            onDone = { selection.clear() },
        )
    }
}

/** Swipe-to-remove (spec 8.6): only a full-width swipe removes the row; nothing is drawn behind it. */
@Composable
private fun SwipeToRemove(modifier: Modifier, onRemove: () -> Unit, content: @Composable () -> Unit) {
    val offset = remember { Animatable(0f) }
    var width by remember { mutableFloatStateOf(1f) }
    val ui = rememberCoroutineScope()
    Box(modifier.fillMaxWidth().onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }) {
        Box(
            Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            ui.launch {
                                if (abs(offset.value) >= width * 0.98f) {
                                    onRemove()
                                    offset.snapTo(0f)
                                } else {
                                    offset.animateTo(0f)
                                }
                            }
                        },
                        onDragCancel = { ui.launch { offset.animateTo(0f) } },
                    ) { change, amount ->
                        change.consume()
                        ui.launch { offset.snapTo((offset.value + amount).coerceIn(-width, width)) }
                    }
                },
        ) { content() }
    }
}

/**
 * The hero header of the playlist pages (spec 8.2): the cover ([cover], e.g. the 2 x 2 mosaic, or [coverUrl]) reaching
 * the top edge and dissolving into the page; the title (Display, two lines) overlapping it by 72 dp; then [author]
 * (6 dp), the meta line [line] (6 dp, Secondary text2), [description] (8 dp, folded to three lines with "Tampilkan lebih
 * banyak"), and the actions 20 dp below: the 48 dp ink pill, [circles] and the glass shuffle / more circles 12 dp apart.
 */
@Composable
fun ListHeaderBlock(
    cover: (@Composable (Modifier) -> Unit)?,
    title: String,
    line: String?,
    playing: Boolean,
    enabled: Boolean,
    onPlay: () -> Unit,
    onShuffle: (() -> Unit)?,
    onMore: (() -> Unit)?,
    coverUrl: String? = null,
    author: (@Composable () -> Unit)? = null,
    description: String? = null,
    coverOverlay: @Composable BoxScope.() -> Unit = {},
    circles: @Composable RowScope.() -> Unit = {},
    @Suppress("UNUSED_PARAMETER") extra: @Composable () -> Unit = {},
) {
    com.nocturne.music.ui.components.SpecHero(
        title = title,
        coverUrl = coverUrl,
        cover = cover?.let { c -> { c(Modifier.matchParentSize()) } },
        coverOverlay = coverOverlay,
    ) {
        author?.invoke()
        com.nocturne.music.ui.components.HeroMeta(line)
        if (!description.isNullOrBlank()) com.nocturne.music.ui.components.ExpandableText(description, Modifier.padding(top = 8.dp))
        Box(Modifier.padding(top = 20.dp, bottom = 12.dp)) {
            com.nocturne.music.feature.library.HeaderButtons(playing, enabled, onPlay, onShuffle, onMore, padded = false, extra = circles)
        }
    }
}

/** The author line of a playlist header (spec 8.2): a 24 dp round avatar, 8 dp, the name in RowTitleSmall ink. */
@Composable
fun AuthorLine(name: String, avatarUrl: String?, onClick: (() -> Unit)?) {
    Row(
        Modifier.padding(top = 6.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (avatarUrl != null) {
            com.nocturne.music.ui.components.SpecCover(avatarUrl, Modifier.size(24.dp), shape = androidx.compose.foundation.shape.CircleShape)
            Spacer(Modifier.width(8.dp))
        }
        androidx.compose.material3.Text(name, style = com.nocturne.music.ui.components.Ts.rowTitleSmall, color = Au.colors.text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** The edit-cover button of an own playlist (spec 8.6): a 40 dp black 42 % circle, top inset + 8 dp, 16 dp from the right. */
@Composable
fun BoxScope.EditCoverButton(onClick: () -> Unit) {
    Box(
        Modifier
            .align(Alignment.TopEnd)
            .statusBarsPadding()
            .padding(top = com.nocturne.music.ui.components.TopBarHeight + 8.dp, end = 16.dp)
            .size(40.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.42f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(LibIcons.Edit, stringResource(R.string.playlists_cover_edit), tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(20.dp)) }
}

/** How far the bar over a cover has filled in: from 180 dp of scroll, over 110 dp (spec 8.2). */
@Composable
internal fun heroFade(list: androidx.compose.foundation.lazy.LazyListState): () -> Float {
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    return remember(list, density) { { com.nocturne.music.ui.components.heroScrim(list, density) } }
}
