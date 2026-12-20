package com.nocturne.music.playback

import android.content.Context
import com.nocturne.music.AppGraph
import com.nocturne.music.core.settings.Pref

/**
 * The height video mode asks for (FEATURES 14.9). [Cap] is the user's choice; `0` is Automatic, the cap
 * [VideoFinder.maxHeight] derives from this phone's memory, the network and the data saver. Any other value is a height
 * in pixels, one of [HEIGHTS], that the extractors are asked for and that an HLS ladder is held to.
 *
 * The same value reaches every place a picture is sized: [InnerTubeXStreams.resolveVideo] (`maxVideoHeight`),
 * [NewPipeVideo.video] and the engine's own call get it as their `maxHeight`, and the playlist player gets it as
 * `setMaxVideoSize(Int.MAX_VALUE, cap)`. A choice is a preference of the app, not of a song: it holds for the next
 * video too, where that video has the height (see [VideoFinder.unavailable] for the ones it does not).
 *
 * Automatic is the default, so a phone whose owner never opens the quality list extracts exactly what it extracted
 * before this setting existed. The key is permanent.
 */
object VideoQualityPrefs {
    /** `0` = Automatic; anything else = the height asked for. */
    val Cap = Pref.int("playback_video_quality_cap", 0)

    /** YouTube's own rungs, 144p to 4K, tallest last: the list the sheet offers and the caps it allows. */
    val HEIGHTS: List<Int> = listOf(144, 240, 360, 480, 720, 1080, 1440, 2160)

    /** True when [chosen] is Automatic (the stored 0, or a value this build does not know). */
    fun isAuto(chosen: Int): Boolean = chosen !in HEIGHTS

    /**
     * The cap the player asks for now: the stored height, else the one this phone and its network deserve. The stored
     * value is read at every call, so a choice reaches the next extraction without a restart.
     */
    fun cap(context: Context, graph: AppGraph): Int {
        val chosen = graph.prefs.now(Cap)
        return if (chosen in HEIGHTS) chosen else VideoFinder.maxHeight(context, graph)
    }
}
