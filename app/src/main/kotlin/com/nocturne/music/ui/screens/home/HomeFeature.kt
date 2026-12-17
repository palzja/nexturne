package com.nocturne.music.ui.screens.home

import android.content.Context
import com.nocturne.music.AppGraph
import com.nocturne.music.core.feature.Feature

/**
 * Background work of Home: the related songs of played songs (seeds of "Picked for you" and "Fresh today"). Home
 * itself is a tab of AppRoot ([HomeRoot]); its data loads once per process in [HomeData] when the tab first shows.
 */
object HomeFeature : Feature {
    override val id = "home"

    override fun onAppStart(context: Context, graph: AppGraph) {
        RelatedSongs.start(graph)
    }
}
