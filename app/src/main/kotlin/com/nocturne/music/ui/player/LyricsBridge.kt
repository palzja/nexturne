package com.nocturne.music.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What the full player and the lyrics view tell each other (spec 7D.2): the lyrics fullscreen mode lives in the player
 * (the transport and dock slide away, the title row hosts the fullscreen and menu buttons); the lyrics view opens its
 * menu when [menuRequests] grows; the small lyric line reports whether it is showing so the 20 dp gap above the seek
 * bar can close. The lyrics view stays composed (hidden) in the full player: [shown] says when it is on screen (it
 * ticks, keeps the screen on and looks lyrics up only then), [covered] when the lyrics fully cover the cover (the small
 * lyric line then stands still).
 */
object LyricsBridge {
    /** Lyrics fullscreen (in place). */
    var fullscreen by mutableStateOf(false)

    /** Grows every time the title row's lyrics menu button is tapped. */
    var menuRequests by mutableIntStateOf(0)
        private set

    /** The lyrics view has lyrics and a menu to show (the menu button is enabled). */
    var menuAvailable by mutableStateOf(false)

    /** The small lyric line under the title is showing. */
    var smallLineShown by mutableStateOf(false)

    /** The lyrics view is on screen: opening, open or closing. */
    var shown by mutableStateOf(false)

    /** The lyrics are fully open (the cover and the small lyric line are not on screen). */
    var covered by mutableStateOf(false)

    /** While the progress bar is held: the position the finger points at (the lyrics follow it), else -1. */
    var scrubMs by mutableStateOf(-1L)

    /**
     * A staged skin (poster) shows the lyrics view in its own band, not through the cover-to-lyrics motion. The view
     * ticks while either this or [shown] is true, so the skin's band no longer fights the motion's own flag.
     */
    var bandVisible by mutableStateOf(false)

    /**
     * The ink of a staged skin (its cover-derived colour). The lyrics view belongs to the player, so a staged layout
     * paints it with its own ink instead of the theme's; null while the Default layout is on.
     */
    var ink: androidx.compose.ui.graphics.Color? by mutableStateOf(null)

    fun requestMenu() {
        menuRequests++
    }
}
