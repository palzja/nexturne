package com.nocturne.music.ui.player

import android.content.Intent
import android.media.audiofx.AudioEffect
import android.os.SystemClock
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.feature.ActionContext
import com.nocturne.music.core.feature.Features
import com.nocturne.music.core.feature.ItemMenus
import com.nocturne.music.core.feature.PlayerAction
import com.nocturne.music.feature.library.SongRepo
import com.nocturne.music.feature.downloads.Downloads
import com.nocturne.music.feature.library.PlayerOps
import com.nocturne.music.feature.library.toDlState
import com.nocturne.music.feature.library.toEntity
import com.nocturne.music.feature.menus.DetailsDialog
import com.nocturne.music.feature.menus.DownloadMenuRow
import com.nocturne.music.feature.menus.MenuContext
import com.nocturne.music.feature.menus.Menus
import com.nocturne.music.feature.lyrics.LyricsRepository
import com.nocturne.music.feature.lyrics.OffsetDialog
import com.nocturne.music.feature.playback.PlaybackDialogs
import com.nocturne.music.feature.playlists.AddToPlaylistDialog
import com.nocturne.music.feature.sound.SoundPrefs
import com.nocturne.music.feature.sound.eq.EqActive
import com.nocturne.music.feature.sound.eq.EqStore
import com.nocturne.music.playback.PlaybackHub
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.playback.QualityUpgrade
import com.nocturne.music.playback.SleepState
import com.nocturne.music.ui.components.Toasts
import com.nocturne.music.ui.icons.CustomIcons
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.icons.IconFamily
import com.nocturne.music.ui.nav.Route
import com.nocturne.music.ui.theme.Au
import com.nocturne.music.ui.theme.AuActionSheet
import com.nocturne.music.ui.theme.AuMenuItem
import com.nocturne.music.ui.theme.AuMenuPalette
import com.nocturne.music.ui.theme.AuPopupMenu
import com.nocturne.music.ui.theme.MenuAnchor
import com.nocturne.music.ui.theme.MenuSectionBreak
import com.nocturne.music.ui.theme.PaletteItem
import com.nocturne.music.ui.theme.PopType
import com.nocturne.music.ui.theme.SheetAction
import com.nocturne.engine.model.Track
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The full player's menu (the three-dot button, visual spec 7B.18): the app's own iOS pull-down menu, the same
 * component every other menu of Nocturne is made of. It springs out of the button and holds the quick actions
 * (Playlist, Bagikan, Radio, Timer), the "Lagu" rows, the "Suara" rows and "Tindakan lain" in one flat ReChord-style
 * list. Which entries it holds and when each can run is PlayerMenuState (PlayerMenuModel.kt); every action keeps what
 * it did in the old grid.
 */

/**
 * The menu and the sheet of "Bagikan" (song card or video), which must outlive the menu: [show] opens the menu below
 * [anchor], the button's bounds on the screen; with no song nothing shows.
 */
@Composable
internal fun PlayerMenuHost(
    player: PlayerConnection,
    graph: AppGraph,
    item: MediaItem?,
    show: Boolean,
    anchor: MenuAnchor?,
    onDismiss: () -> Unit,
    open: (Route) -> Unit,
) {
    val context = LocalContext.current
    // the feature actions are listed when the menu (or its share sheet) first needs them, not when the player is composed
    val listed = remember(IconFamily.style) { lazy(LazyThreadSafetyMode.NONE) { Features.playerActions() } }
    var shareChoice by remember { mutableStateOf(false) }
    var layoutChoice by remember { mutableStateOf(false) }
    var discChoice by remember { mutableStateOf(false) }
    // "Playlist": the song menu's add-to-playlist dialog straight away (not the whole song menu); it outlives the menu
    var addTo by remember { mutableStateOf<PlaylistTarget?>(null) }
    val scope = rememberCoroutineScope()
    val ctx = ActionContext(context, graph, player, open)
    if (show && item != null) {
        PlayerMenu(player, graph, item, listed.value, ctx, anchor, onDismiss, onAddToPlaylist = {
            val track = item.toTrack()
            // as in the song menu: a song not stored yet gets the online variant (with "Lagu yang disukai")
            scope.launch {
                val stored = runCatching { graph.db.songs().get(track.videoId) }.getOrNull()
                addTo = PlaylistTarget(track, online = stored == null)
            }
        }, onPickLayout = { layoutChoice = true }, onPickDisc = { discChoice = true }) { shareChoice = true }
    }
    if (layoutChoice) {
        val layoutNow by graph.prefs.state(com.nocturne.music.feature.appearance.NowPlayingPrefs.Layout)
        com.nocturne.music.ui.settings.ChoiceDialog(
            title = R.string.look_now_playing_layout,
            options = com.nocturne.music.feature.appearance.NowPlayingLayout.entries,
            selected = layoutNow,
            label = {
                stringResource(
                    when (it) {
                        com.nocturne.music.feature.appearance.NowPlayingLayout.VINYL -> R.string.look_layout_vinyl
                        com.nocturne.music.feature.appearance.NowPlayingLayout.POSTER -> R.string.look_layout_poster
                        com.nocturne.music.feature.appearance.NowPlayingLayout.TAPE_DECK -> R.string.look_layout_tape_deck
                        else -> R.string.look_layout_default
                    },
                )
            },
            onPick = {
                graph.prefs.put(com.nocturne.music.feature.appearance.NowPlayingPrefs.Layout, it)
                layoutChoice = false
            },
            onDismiss = { layoutChoice = false },
        )
    }
    if (discChoice) {
        val discNow by graph.prefs.state(com.nocturne.music.feature.appearance.NowPlayingPrefs.Disc)
        com.nocturne.music.ui.settings.ChoiceDialog(
            title = R.string.look_vinyl_disc,
            options = com.nocturne.music.feature.appearance.VinylDisc.entries,
            selected = discNow,
            label = {
                stringResource(
                    if (it == com.nocturne.music.feature.appearance.VinylDisc.PICTURE) R.string.look_disc_picture
                    else R.string.look_disc_label,
                )
            },
            onPick = {
                graph.prefs.put(com.nocturne.music.feature.appearance.NowPlayingPrefs.Disc, it)
                discChoice = false
            },
            onDismiss = { discChoice = false },
        )
    }
    addTo?.let { target ->
        AddToPlaylistDialog(
            graph,
            load = { listOf(graph.db.songs().get(target.track.videoId) ?: SongRepo.storeOne(graph, target.track)) },
            includeLiked = target.online,
            onDismiss = { addTo = null },
        )
    }
    if (shareChoice && item != null) {
        val actions = listed.value
        val shareVideo = actions.firstOrNull { it.id == "share_video" }
        AuActionSheet(
            title = stringResource(R.string.look_share),
            actions =
                listOfNotNull(
                    if (!item.isLocal) SheetAction(stringResource(R.string.share_song_card)) { shareCardNow(context, ctx, actions, item) } else null,
                    shareVideo?.let { v -> SheetAction(stringResource(R.string.lyrics_share_video)) { runCatching { v.onClick(ctx) } } },
                ),
            onDismiss = { shareChoice = false },
        )
    }
}

/** The song "Playlist" adds to; [online] = not stored yet (the dialog then offers "Lagu yang disukai" too). */
private data class PlaylistTarget(val track: Track, val online: Boolean)

/** The song card: the share-song-card action, or the plain link as text when the feature is not there. */
private fun shareCardNow(context: android.content.Context, ctx: ActionContext, actions: List<PlayerAction>, item: MediaItem) {
    val card = actions.firstOrNull { it.id == "share_song_card" }
    if (card != null) runCatching { card.onClick(ctx) } else shareSong(context, item)
}

@Composable
private fun PlayerMenu(
    player: PlayerConnection,
    graph: AppGraph,
    item: MediaItem,
    actions: List<PlayerAction>,
    ctx: ActionContext,
    anchor: MenuAnchor?,
    onDismiss: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onPickLayout: () -> Unit,
    onPickDisc: () -> Unit,
    onShareChoice: () -> Unit,
) {
    val context = LocalContext.current
    fun action(id: String): PlayerAction? = actions.firstOrNull { it.id == id }
    val artistId = item.mediaMetadata.extras?.getString(ItemExtras.ARTIST_ID)
    val albumId = item.mediaMetadata.extras?.getString(ItemExtras.ALBUM_ID)
    val shareVideo = action("share_video")
    val state = PlayerMenuState(item.isLocal, shareVideo != null, ItemMenus.available, artistId != null, albumId != null)
    val extras = actions.filter { it.id !in PlayerMenuKnownActions }
    val timerLeft = rememberTimerLeft()
    val track = item.toTrack()
    val liked = rememberLiked(graph, item)
    val download by remember(item.mediaId) { graph.db.downloads().observe(item.mediaId) }.collectAsState(initial = null)
    var details by remember(item.mediaId) { mutableStateOf(false) }
    if (details) DetailsDialog(graph, player, track.toEntity()) { details = false }
    // lyrics offset: the dialog and its storage already exist, the menu only had no way in
    val offsetMs by produceState(0L, item.mediaId) { value = graph.db.lyrics().get(item.mediaId)?.offsetMs?.toLong() ?: 0L }
    var offsetOpen by remember(item.mediaId) { mutableStateOf(false) }
    if (offsetOpen) OffsetDialog(offsetMs, onChange = { ms ->
        offsetOpen = false
        graph.scope.launch { LyricsRepository.get(graph).setOffset(item.mediaId, ms) }
    }, onDismiss = { offsetOpen = false })
    val pins by graph.prefs.state(QualityUpgrade.PinnedOriginal)

    AuPopupMenu(
        onDismiss = onDismiss,
        anchor = anchor,
        longPress = false,
    ) {
        // the layout chooser, then - only while the vinyl layout is on - its platter style
        val layoutNow = graph.prefs.now(com.nocturne.music.feature.appearance.NowPlayingPrefs.Layout)
        AuMenuItem(
            stringResource(R.string.look_now_playing_layout),
            onClick = {
                onDismiss()
                onPickLayout()
            },
            icon = AuIcons.Album,
            trailing = {
                MenuValue(
                    stringResource(
                        when (layoutNow) {
                            com.nocturne.music.feature.appearance.NowPlayingLayout.VINYL -> R.string.look_layout_vinyl
                            com.nocturne.music.feature.appearance.NowPlayingLayout.POSTER -> R.string.look_layout_poster
                            com.nocturne.music.feature.appearance.NowPlayingLayout.TAPE_DECK -> R.string.look_layout_tape_deck
                            else -> R.string.look_layout_default
                        },
                    ),
                )
            },
        )
        if (layoutNow == com.nocturne.music.feature.appearance.NowPlayingLayout.VINYL) {
            AuMenuItem(
                stringResource(R.string.look_vinyl_disc),
                onClick = {
                    onDismiss()
                    onPickDisc()
                },
                icon = AuIcons.Album,
                trailing = {
                    MenuValue(
                        stringResource(
                            if (graph.prefs.now(com.nocturne.music.feature.appearance.NowPlayingPrefs.Disc) == com.nocturne.music.feature.appearance.VinylDisc.PICTURE) R.string.look_disc_picture
                            else R.string.look_disc_label,
                        ),
                    )
                },
            )
        }
        val sleep = action("sleep_timer")
        AuMenuPalette(
            state.palette.map { entry ->
                when (entry) {
                    PlayerMenuEntry.PLAYLIST ->
                        PaletteItem(menuIcon(PlayerMenuEntry.PLAYLIST), stringResource(R.string.pm_cap_playlist), state.enabled(entry)) {
                            onDismiss()
                            onAddToPlaylist()
                        }
                    PlayerMenuEntry.SHARE ->
                        PaletteItem(menuIcon(PlayerMenuEntry.SHARE), stringResource(R.string.look_share), state.enabled(entry)) {
                            onDismiss()
                            // with the share video available the song card or the video is asked in an action sheet
                            if (shareVideo != null) onShareChoice() else shareCardNow(context, ctx, actions, item)
                        }
                    PlayerMenuEntry.RADIO ->
                        PaletteItem(menuIcon(PlayerMenuEntry.RADIO), stringResource(R.string.pm_cap_radio), state.enabled(entry)) {
                            onDismiss()
                            player.uiStartRadio(item)
                            Toasts.show(context.getString(R.string.look_starting_radio))
                        }
                    else ->
                        // the timer: its time left under the name while it runs; a tap cancels it or opens its dialog
                        PaletteItem(menuIcon(PlayerMenuEntry.TIMER), PlayerMenuText.timerLabel(stringResource(R.string.pm_cap_timer), timerLeft), sleep != null, active = timerLeft != null) {
                            onDismiss()
                            sleep?.let { runCatching { it.onClick(ctx) } }
                        }
                }
            },
        )

        // Lagu
        MenuSectionBreak()
        SectionRows(state.songRows) { entry ->
            when (entry) {
                PlayerMenuEntry.ALBUM ->
                    AuMenuItem(stringResource(R.string.go_to_album), onClick = {
                        onDismiss()
                        albumId?.let { ctx.open(Route.Album(it)) }
                    }, icon = menuIcon(PlayerMenuEntry.ALBUM))
                PlayerMenuEntry.ARTIST ->
                    AuMenuItem(stringResource(R.string.go_to_artist), onClick = {
                        onDismiss()
                        artistId?.let { ctx.open(Route.Artist(it)) }
                    }, icon = menuIcon(PlayerMenuEntry.ARTIST))
                PlayerMenuEntry.COPY_LINK ->
                    AuMenuItem(stringResource(R.string.look_copy_link), onClick = {
                        onDismiss()
                        copyText(context, "link", item.watchLink())
                        Toasts.show(context.getString(R.string.look_copied))
                    }, icon = menuIcon(PlayerMenuEntry.COPY_LINK))
                PlayerMenuEntry.POSTER ->
                    action("poster")?.let { a -> ActionRow(a, menuIcon(PlayerMenuEntry.POSTER), ctx, onDismiss) }
                else -> Unit
            }
        }

        // Suara
        MenuSectionBreak()
        SectionRows(state.soundRows) { entry ->
            when (entry) {
                PlayerMenuEntry.EQUALIZER ->
                    action("equalizer")?.let { a ->
                        val on by EqStore.enabled.collectAsState()
                        val data by EqStore.data.collectAsState()
                        val name = if (on) (data.active as? EqActive.Profile)?.let { p -> data.profiles.firstOrNull { it.id == p.id }?.name } else null
                        ActionRow(a, menuIcon(PlayerMenuEntry.EQUALIZER), ctx, onDismiss, value = name)
                    }
                PlayerMenuEntry.STYLE ->
                    action("sound_style")?.let { a ->
                        val styleNow by ctx.graph.prefs.state(SoundPrefs.Style)
                        ActionRow(a, menuIcon(PlayerMenuEntry.STYLE), ctx, onDismiss, value = stringResource(styleNow.label))
                    }
                PlayerMenuEntry.TEMPO -> {
                    val tempo by ctx.graph.prefs.state(SoundPrefs.Tempo)
                    val semis by ctx.graph.prefs.state(SoundPrefs.PitchSemitones)
                    val value = PlayerMenuText.tempoValue(tempo, semis, Locale.getDefault()) { context.getString(R.string.playback_semitones, it) }
                    AuMenuItem(stringResource(R.string.playback_tempo_title), onClick = {
                        onDismiss()
                        val a = action("tempo")
                        if (a != null) runCatching { a.onClick(ctx) } else PlaybackDialogs.open = PlaybackDialogs.Kind.TEMPO
                    }, icon = menuIcon(PlayerMenuEntry.TEMPO), trailing = { MenuValue(value) })
                }
                PlayerMenuEntry.AMBIENT ->
                    action("ambient")?.let { a -> ActionRow(a, menuIcon(PlayerMenuEntry.AMBIENT), ctx, onDismiss) }
                else ->
                    AuMenuItem(stringResource(R.string.sound_action_system_eq), onClick = {
                        onDismiss()
                        val a = action("system_equalizer")
                        if (a != null) runCatching { a.onClick(ctx) } else openSystemEqualizerPanel(context, player)
                    }, icon = menuIcon(PlayerMenuEntry.SYSTEM_EQ))
            }
        }

        // Aksi lagu yang dulu hanya ada di menu panjang: suka, antrean, unduh, rincian
        MenuSectionBreak()
        AuMenuItem(
            stringResource(if (liked) R.string.menus_unlike else R.string.menus_like),
            onClick = { setPlayerRating(graph, item, if (liked) null else true) },
            icon = if (liked) AuIcons.HeartFilled else AuIcons.Heart,
        )
        AuMenuItem(stringResource(R.string.menus_d_dislikes), onClick = { setPlayerRating(graph, item, false) }, icon = AuIcons.ThumbDown)
        AuMenuItem(stringResource(R.string.menus_play_next), onClick = {
            onDismiss()
            PlayerOps.playNext(context, graph.scope, player, listOf(track))
        }, icon = AuIcons.Next)
        AuMenuItem(stringResource(R.string.menus_add_to_queue), onClick = {
            onDismiss()
            PlayerOps.addToQueue(context, graph.scope, player, listOf(track))
        }, icon = AuIcons.Queue)
        if (!item.isLocal) {
            DownloadMenuRow(
                download.toDlState(),
                failedError = download?.error,
                onDownload = { Downloads.enqueue(context, graph, listOf(item.mediaId)) },
                onCancel = { Downloads.cancel(context, graph, listOf(item.mediaId)) },
                onRemove = { Downloads.remove(context, graph, listOf(item.mediaId)) },
            )
            AuMenuItem(stringResource(R.string.menus_details), onClick = { details = true }, icon = AuIcons.Info)
            if (item.mediaId in pins) {
                AuMenuItem(stringResource(R.string.menus_upgrade_quality), onClick = {
                    onDismiss()
                    graph.scope.launch { QualityUpgrade.upgradeQuality(graph, player) }
                }, icon = AuIcons.Update)
            } else if (QualityUpgrade.canRevert(graph, player)) {
                AuMenuItem(stringResource(R.string.menus_revert_original), onClick = {
                    onDismiss()
                    graph.scope.launch { QualityUpgrade.revertToOriginal(graph, player) }
                }, icon = AuIcons.Restore)
            }
        }
        AuMenuItem(stringResource(R.string.menus_lyrics_offset), onClick = { offsetOpen = true }, icon = AuIcons.Lyrics)
        AuMenuItem(stringResource(R.string.menus_copy_log), onClick = {
            onDismiss()
            copyRecentLog(context)
        }, icon = AuIcons.Bug)

        // player actions of features the menu does not know: rows of their own, then the full song menu
        MenuSectionBreak()
        extras.forEach { a -> ActionRow(a, a.icon, ctx, onDismiss) }
        state.lastRow.forEach {
            AuMenuItem(stringResource(R.string.look_more_actions), onClick = {
                onDismiss()
                // the song menu trimmed to the actions this menu does not already offer
                Menus.open(item.toTrack(), MenuContext(fromPlayer = true))
            }, icon = menuIcon(PlayerMenuEntry.MORE))
        }
    }
}

/** The icon of an entry in the active icon family (the keys are [PlayerMenuIcons]; reading it redraws when the family changes). */
@Composable
private fun menuIcon(entry: PlayerMenuEntry): ImageVector = IconFamily.get(PlayerMenuIcons.key(entry)) { CustomIcons.Blank }

/**
 * A section's rows. No grey title is drawn: the sections are told apart by the menu's separators, as in the ReChord-style
 * iOS panel this menu copies.
 */
@Composable
private fun SectionRows(entries: List<PlayerMenuEntry>, row: @Composable (PlayerMenuEntry) -> Unit) {
    if (entries.isEmpty()) return
    entries.forEach { row(it) }
}

/** A feature's action as a row: it closes the menu, then does what the action does (an own dialog, page or screen). */
@Composable
private fun ActionRow(a: PlayerAction, icon: androidx.compose.ui.graphics.vector.ImageVector, ctx: ActionContext, onDismiss: () -> Unit, value: String? = null) {
    val run = {
        onDismiss()
        runCatching { a.onClick(ctx) }
        Unit
    }
    if (value.isNullOrEmpty()) {
        AuMenuItem(stringResource(a.label), onClick = run, icon = icon)
    } else {
        AuMenuItem(stringResource(a.label), onClick = run, icon = icon, trailing = { MenuValue(value) })
    }
}

/** The grey value at the end of a row ("Sped up", "1,25×"). */
@Composable
private fun RowScope.MenuValue(text: String) {
    Text(text, style = PopType.itemSub(), color = Au.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
}

/** The time the sleep timer has left ("12:30"), "Akhir lagu" in end-of-song mode, or null; ticks every second while it counts down. */
@Composable
private fun rememberTimerLeft(): String? {
    val sleep by PlaybackHub.sleep.collectAsState()
    val left by produceState<Long?>(null, sleep) {
        val s = sleep
        if (s is SleepState.Countdown) {
            while (true) {
                value = (s.endsAtElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                delay(1000L - (SystemClock.elapsedRealtime() % 1000L))
            }
        } else {
            value = null
        }
    }
    return when (sleep) {
        is SleepState.Countdown -> left?.let { formatTime(it) }
        SleepState.EndOfSong -> stringResource(R.string.playback_sleep_end_of_song)
        else -> null
    }
}

/** Opens the phone's own equalizer panel for the app's audio session; does nothing when the phone has none. */
internal fun openSystemEqualizerPanel(context: android.content.Context, player: PlayerConnection) {
    val session = player.controller?.sessionExtras?.getInt("audio_session_id", 0) ?: 0
    val intent =
        Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
            .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session)
            .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { if (intent.resolveActivity(context.packageManager) != null) context.startActivity(intent) }
}
