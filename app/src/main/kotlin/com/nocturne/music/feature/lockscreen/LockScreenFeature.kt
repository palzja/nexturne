package com.nocturne.music.feature.lockscreen

import android.content.Context
import com.nocturne.music.AppGraph
import com.nocturne.music.core.feature.Feature

/** Lyrics on the lock screen (spec 17). */
object LockScreenFeature : Feature {
    override val id = "lockscreen"

    override fun onAppStart(context: Context, graph: AppGraph) {
        LockScreenLyrics.start(context)
    }
}
