package com.nocturne.music.feature.playback

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.feature.Feature
import com.nocturne.music.core.feature.PlayerAction
import com.nocturne.music.core.feature.SettingsPage
import com.nocturne.music.feature.playback.alarm.Alarms
import com.nocturne.music.playback.NetworkWatch
import com.nocturne.music.playback.PlaybackHub
import com.nocturne.music.playback.SleepState
import kotlinx.coroutines.launch

/**
 * The player's behaviour: settings page "Pemutaran", sleep timer, tempo and pitch, music alarms and the Quick
 * Settings tile. The playback service itself lives in [com.nocturne.music.playback].
 */
object PlaybackFeature : Feature {
    override val id = "playback"

    override fun onAppStart(context: Context, graph: AppGraph) {
        NetworkWatch.start(context)
        graph.scope.launch { runCatching { QualityMigration.run(graph.prefs) } }
        Alarms.onAppStart(context, graph)
    }

    override fun settingsPages(): List<SettingsPage> = listOf(PlaybackSettingsPage)

    override fun playerActions(): List<PlayerAction> =
        listOf(
            PlayerAction(
                id = "sleep_timer",
                icon = PlaybackIcons.Sleep,
                label = R.string.playback_sleep_title,
                active = { player ->
                    // hosts the player's dialogs too (sleep timer, tempo, sound style)
                    PlaybackDialogs.Host(player)
                    val s by PlaybackHub.sleep.collectAsState()
                    s != SleepState.Off
                },
                onClick = { ctx ->
                    if (PlaybackHub.sleep.value != SleepState.Off) {
                        // running: a tap cancels at once, without a message (old app)
                        ctx.player.cancelSleepTimer()
                    } else {
                        PlaybackDialogs.open = PlaybackDialogs.Kind.SLEEP
                    }
                },
            ),
            PlayerAction(
                id = "tempo",
                icon = PlaybackIcons.Tempo,
                label = R.string.playback_tempo_title,
                onClick = { PlaybackDialogs.open = PlaybackDialogs.Kind.TEMPO },
            ),
        )
}
