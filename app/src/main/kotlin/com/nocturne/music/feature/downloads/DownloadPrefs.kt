package com.nocturne.music.feature.downloads

import com.nocturne.music.core.settings.Pref

/** Settings of downloads, the song cache and the image cache. Key names are permanent. */
object DownloadPrefs {
    /** Newly liked songs are downloaded (never phone songs). */
    val AutoOnLike = Pref.bool("downloads_auto_on_like", false)

    /**
     * The download queue waits for an unmetered network ([DownloadEngine]): no transfer starts while the phone is on
     * mobile data or offline, nothing fails and no retry is spent. Off by default, so a download the user asked for is
     * never held back without them switching this on.
     */
    val WifiOnly = Pref.bool("downloads_wifi_only", false)

    /** The player cache: off = never read or written. */
    val CacheEnabled = Pref.bool("downloads_cache_enabled", true)

    /** Player cache limit in MB: 0 = disabled, -1 = unlimited. */
    val CacheMaxMb = Pref.int("downloads_cache_max_mb", 1024)

    /** Disk image cache limit in MB: 0 = no disk cache. Applied when the app starts. */
    val ImageCacheMaxMb = Pref.int("downloads_image_cache_max_mb", 512)

    /** Choices of the song cache size slider (MB, -1 = unlimited). */
    val SONG_CACHE_STEPS = listOf(0, 128, 256, 512, 1024, 2048, 4096, 8192, -1)

    /** Choices of the image cache size slider (MB). */
    val IMAGE_CACHE_STEPS = listOf(0, 128, 256, 512, 1024, 2048, 4096, 8192)

    const val MB = 1024L * 1024L
}
