package com.nocturne.music.feature.appearance

import androidx.compose.runtime.Composable
import com.nocturne.music.core.settings.Pref
import com.nocturne.music.ui.settings.AuAlert
import com.nocturne.music.ui.settings.DialogAction

/** How the full player shows a playing song: the plain player, the vinyl record, the poster card or the tape deck. */
enum class NowPlayingLayout { DEFAULT, VINYL, POSTER, TAPE }

/**
 * The Now Playing layout setting. The key is permanent.
 *
 * Every layout but [NowPlayingLayout.DEFAULT] is a staged skin: the same control block (credits, pill rail, footer)
 * under a different stage, so the buttons sit in the same place whichever stage is picked.
 */
object NowPlayingPrefs {
    val Layout = Pref.enum("look_now_playing_layout", NowPlayingLayout.DEFAULT)
}

/**
 * The Now Playing layout picker: one row per layout, the current one marked with a check.
 * [labels] localizes the rows (the caller passes string resources); [title] null = no title.
 */
@Composable
fun NowPlayingLayoutDialog(
    current: NowPlayingLayout,
    onPick: (NowPlayingLayout) -> Unit,
    onDismiss: () -> Unit,
    title: String? = null,
    labels: (NowPlayingLayout) -> String = { it.name },
    // every layout the player can show; Poster joined once its stage used the shared control block
    options: List<NowPlayingLayout> = NowPlayingLayout.entries,
) {
    AuAlert(
        title,
        null,
        options.map { layout ->
            DialogAction(if (layout == current) labels(layout) + " ✓" else labels(layout)) { onPick(layout) }
        },
        onDismiss,
    )
}
