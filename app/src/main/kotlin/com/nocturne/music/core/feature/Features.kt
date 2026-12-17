package com.nocturne.music.core.feature

/**
 * Every feature of the app. Add your feature object here (one line); the order matters for audio processors and for
 * Home sections.
 */
object Features {
    val all: List<Feature> by lazy {
        listOf<Feature>(
            // feature objects are listed here
            com.nocturne.music.feature.performance.PerfFeature,
            com.nocturne.music.feature.library.LibraryFeature,
            com.nocturne.music.feature.account.AccountFeature,
            com.nocturne.music.feature.explore.ExploreFeature,
            com.nocturne.music.ui.screens.home.HomeFeature,
            com.nocturne.music.ui.screens.pages.PagesFeature,
            com.nocturne.music.feature.podcasts.PodcastsFeature,
            com.nocturne.music.feature.you.YouFeature,
            com.nocturne.music.feature.sound.SoundFeature,
            com.nocturne.music.feature.playback.PlaybackFeature,
            com.nocturne.music.feature.spotify.SpotifyFeature,
            com.nocturne.music.feature.canvas.CanvasFeature,
            com.nocturne.music.feature.ambient.AmbientFeature,
            com.nocturne.music.feature.imports.ImportsFeature,
            com.nocturne.music.feature.sync.SyncFeature,
            com.nocturne.music.feature.appearance.AppearanceFeature,
            com.nocturne.music.feature.about.AboutFeature,
            com.nocturne.music.feature.about.CrashFeature,
            com.nocturne.music.feature.poster.PosterFeature,
            com.nocturne.music.feature.share.ShareFeature,
            com.nocturne.music.feature.widget.WidgetFeature,
            com.nocturne.music.feature.recognition.RecognitionFeature,
            com.nocturne.music.feature.update.UpdateFeature,
            com.nocturne.music.feature.lyrics.LyricsFeature,
            com.nocturne.music.feature.chord.ChordFeature,
            com.nocturne.music.feature.island.IslandFeature,
            com.nocturne.music.feature.lockscreen.LockScreenFeature,
            com.nocturne.music.feature.temu.TemuFeature,
            com.nocturne.music.feature.live.LiveFeature,
            com.nocturne.music.feature.account.nocturne.NocturneAccountFeature,
            com.nocturne.music.feature.seal.SealFeature,
        )
    }

    fun settingsPages(): List<SettingsPage> = all.flatMap { it.settingsPages() }.sortedWith(compareBy({ it.group.ordinal }, { it.order }))

    fun screen(id: String): FeatureScreen? = all.firstNotNullOfOrNull { it.screens()[id] }

    fun playerActions(): List<PlayerAction> = all.flatMap { it.playerActions() }

    fun playerPlugins(): List<PlayerPlugin> = all.mapNotNull { it.playerPlugin() }

    fun homeSections(): List<HomeSection> = all.flatMap { it.homeSections() }
}
