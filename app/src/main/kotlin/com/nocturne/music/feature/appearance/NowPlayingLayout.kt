package com.nocturne.music.feature.appearance

import com.nocturne.music.core.settings.Pref

/**
 * The full player's layout. [DEFAULT] is this app's own player; the staged skins are ports of ReChord's
 * (GPL-3.0, see licenses/components.json), and only Vinyl exists so far - the enum keeps room for the others.
 */
enum class NowPlayingLayout { DEFAULT, VINYL }

object NowPlayingPrefs {
    /** "look_now_playing_layout" (the key the removed staged skins used): never rename it; an unknown name reads as [NowPlayingLayout.DEFAULT]. */
    val Layout = Pref.enum("look_now_playing_layout", NowPlayingLayout.DEFAULT)
}
