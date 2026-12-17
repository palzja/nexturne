package com.nocturne.engine.lyrics.sources

import com.nocturne.engine.YouTubeMusic
import com.nocturne.engine.lyrics.LyricsHttp
import com.nocturne.engine.lyrics.LyricsSource

/** Every lyrics source Nocturne knows, ready to hand to [com.nocturne.engine.lyrics.LyricsFinder]. */
object LyricsSources {
    fun all(http: LyricsHttp, youtube: YouTubeMusic): List<LyricsSource> =
        listOf(
            BetterLyricsSource(http),
            BiniLyricsSource(http),
            LrcRedSource(http),
            LrcLibSource(http),
            SimpMusicSource(http),
            UnisonSource(http),
            KuGouSource(http),
            PaxsenixSource(http),
            LyricsPlusSource(http),
            ZemerSource(http),
            YouTubeSubtitlesSource(youtube, http),
            YouTubeMusicLyricsSource(youtube),
        )
}
