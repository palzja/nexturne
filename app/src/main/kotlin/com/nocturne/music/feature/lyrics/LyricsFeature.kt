package com.nocturne.music.feature.lyrics

import android.content.Context
import com.nocturne.music.AppGraph
import android.widget.Toast
import com.nocturne.music.R
import com.nocturne.music.core.feature.Feature
import com.nocturne.music.core.feature.PlayerAction
import com.nocturne.music.core.feature.PlayerPlugin
import com.nocturne.music.core.feature.PlayerSlots
import com.nocturne.music.core.feature.SettingsPage
import com.nocturne.music.feature.lyrics.share.ShareVideoActivity
import com.nocturne.music.feature.lyrics.share.VideoStyle
import com.nocturne.music.feature.lyrics.romanize.Romanizer
import com.nocturne.music.feature.lyrics.translate.LyricsTranslation
import com.nocturne.music.playback.isEpisode
import com.nocturne.music.ui.icons.AuIcons

/** Lyrics (spec 16): sources and lookup, the lyrics view in the player, the small lyric line, settings. */
object LyricsFeature : Feature {
    override val id = "lyrics"

    override fun onAppStart(context: Context, graph: AppGraph) {
        PlayerSlots.lyrics = { player, modifier -> LyricsPanel(player, modifier) }
        PlayerSlots.lyricLine = { player, onOpen, modifier -> SmallLyricLine(player, onOpen, modifier) }
    }

    /** Gives the lock screen and the Dynamic Island the service's player inside the app process. */
    override fun playerPlugin(): PlayerPlugin = PlayerHub.plugin

    /**
     * "Bagikan sebagai video" in the player's menu: the player card video of the playing song from where it is now
     * (songs without lyrics too). Podcasts have no video.
     */
    override fun playerActions(): List<PlayerAction> =
        listOf(
            PlayerAction("share_video", AuIcons.Video, R.string.lyrics_share_video) { ctx ->
                val item = ctx.player.current ?: return@PlayerAction
                if (item.isEpisode) {
                    Toast.makeText(ctx.context, R.string.lyrics_video_no_podcast, Toast.LENGTH_SHORT).show()
                    return@PlayerAction
                }
                runCatching { ctx.context.startActivity(ShareVideoActivity.intent(ctx.context, item, emptyList(), VideoStyle.CARD)) }
            },
        )

    /** "Lirik" and the two pages it opens (AI translation, romanization). */
    override fun settingsPages(): List<SettingsPage> = listOf(LyricsSettings.settingsPage(), LyricsTranslation.settingsPage(), Romanizer.settingsPage())
}
