package com.nocturne.music.feature.appearance

import com.nocturne.music.core.settings.Pref

/**
 * The full player's layout. [DEFAULT] is this app's own player; the staged skins are ports of ReChord's
 * (GPL-3.0, see licenses/components.json): the vinyl record, the poster and the tape deck.
 */
enum class NowPlayingLayout { DEFAULT, VINYL, POSTER, TAPE_DECK }

/** How the vinyl's platter is printed: [LABEL] is black wax with the cover in the centre, [PICTURE] the cover itself. */
enum class VinylDisc { LABEL, PICTURE }

/** The metal (or plastic) the tape deck's reels are made of (ReChord PlayerEnums.kt). */
enum class ReelFinish { ALUMINUM, BLACK, GOLD, CHROME, SMOKED }

/** What colours the tape deck's reels: their own finish, the album art, or a picked colour. */
enum class ReelColorMode { NATURAL, ALBUM, CUSTOM }

/** The colour of the tape wound on the tape deck's reels. */
enum class TapeColour { BROWN, BLACK }

/**
 * How much of the tape deck's reels the album cover fills: the supply reel's centre, the whole face of both reels with
 * their windows left open to the tape, or both reels as solid cover discs.
 */
enum class ReelCover { CENTER, WHOLE_REEL, FULL }

/** The tape deck's look; the defaults are ReChord's own (AppSettings.kt:704-705, 896). */
data class TapeDeckAppearance(
    val finish: ReelFinish = ReelFinish.ALUMINUM,
    val colorMode: ReelColorMode = ReelColorMode.NATURAL,
    val customColor: Int = 0xFF33668D.toInt(),
    val tape: TapeColour = TapeColour.BROWN,
    val cover: ReelCover = ReelCover.CENTER,
)

object NowPlayingPrefs {
    /** "look_now_playing_layout" (the key the removed staged skins used): never rename it; an unknown name reads as [NowPlayingLayout.DEFAULT]. */
    val Layout = Pref.enum("look_now_playing_layout", NowPlayingLayout.DEFAULT)

    /** "look_vinyl_disc": the platter style of the vinyl skin; [VinylDisc.LABEL] is what the reference shows by default. */
    val Disc = Pref.enum("look_vinyl_disc", VinylDisc.LABEL)

    /** The tape deck's appearance and its two reel switches, as ReChord keeps them. */
    val TapeDeckFinish = Pref.enum("look_tape_finish", ReelFinish.ALUMINUM)
    val TapeDeckColorMode = Pref.enum("look_tape_color_mode", ReelColorMode.NATURAL)
    val TapeDeckCustomColor = Pref.int("look_tape_custom_color", 0xFF33668D.toInt())
    val TapeDeckTapeColour = Pref.enum("look_tape_color", TapeColour.BROWN)
    val TapeDeckCover = Pref.enum("look_tape_cover", ReelCover.CENTER)
    val TapeDeckWholeReels = Pref.bool("look_tape_whole_reels", true)
    val TapeDeckReelsLevel = Pref.bool("look_tape_reels_level", false)
}
