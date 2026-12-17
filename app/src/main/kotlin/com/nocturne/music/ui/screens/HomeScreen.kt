package com.nocturne.music.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import com.nocturne.music.core.feature.ScreenScope
import com.nocturne.music.ui.components.ItemActions
import com.nocturne.music.ui.nav.Entry
import com.nocturne.music.ui.nav.Route
import com.nocturne.music.ui.screens.home.HomeRoot
import com.nocturne.engine.YouTubeMusic

/** The Home tab (AppRoot calls this); the page lives in ui/screens/home. */
@Composable
fun HomeScreen(entry: Entry, yt: YouTubeMusic, actions: ItemActions, open: (Route) -> Unit, bottomPadding: PaddingValues, screen: ScreenScope) =
    HomeRoot(entry, yt, actions, open, bottomPadding, screen)
