package com.nocturne.music.feature.playback.tile

import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.nocturne.music.R
import com.nocturne.music.playback.PlaybackHub
import com.nocturne.music.playback.PlaybackService

/**
 * Quick Settings tile "Play or pause": draws the state of the app's current playback session and toggles that session
 * with one tap. It never owns a player.
 *
 * While the shade is open it holds one [MediaController] to [PlaybackService] and drops it in [onStopListening]; until
 * that connection is up it draws from the running service's own player ([PlaybackHub.service]), so the first frame is
 * right without waiting for the binder. A tap goes through the controller, which is the session's player: the user's
 * play/pause reaches the same bookkeeping as the notification (crossfade, audio focus, sleep timer).
 */
class PlaybackTileService : TileService() {
    /** The session's player, connected only while the shade listens; null = not connected. */
    private var controller: MediaController? = null

    /** A connection that has not answered yet, released when the shade closes first. */
    private var connecting: ListenableFuture<MediaController>? = null

    /** A tap that came before the controller was ready, applied as soon as it is. */
    private var toggleWhenReady = false

    private val listener =
        object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                publish()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                publish()
            }
        }

    override fun onStartListening() {
        super.onStartListening()
        runCatching {
            publish()
            // Nothing is running: binding a controller would build a player and restore the queue just to draw a tile.
            if (controller == null && connecting == null && PlaybackHub.serviceReady.value) connect()
        }.onFailure { Log.w(TAG, "tile listen failed", it) }
    }

    override fun onClick() {
        super.onClick()
        runCatching {
            val c = controller
            if (c != null) {
                toggle(c)
                return
            }
            // The first tap of a fresh listening session can arrive while the connection is still in flight.
            toggleWhenReady = true
            if (connecting == null && PlaybackHub.serviceReady.value) connect()
        }.onFailure { Log.w(TAG, "tile tap failed", it) }
    }

    override fun onStopListening() {
        super.onStopListening()
        disconnect()
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    /** Drops the connection of this listening session; a tile that keeps a [MediaController] alive is a leak. */
    private fun disconnect() {
        toggleWhenReady = false
        val c = controller
        controller = null
        if (c != null) {
            runCatching { c.removeListener(listener) }
            runCatching { c.release() }.onFailure { Log.w(TAG, "controller release failed", it) }
        }
        connecting?.let { f -> if (!f.isCancelled) MediaController.releaseFuture(f) }
        connecting = null
    }

    /** Connects to the running session; a failure leaves the tile showing "nothing playing" instead of crashing. */
    private fun connect() {
        if (connecting != null || controller != null) return
        runCatching {
            val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
            val future = MediaController.Builder(this, token).buildAsync()
            connecting = future
            future.addListener(
                {
                    if (connecting !== future) {
                        // the shade closed first: disconnect() already handed this late controller back
                        return@addListener
                    }
                    connecting = null
                    val c = runCatching { future.get() }.getOrNull()
                    if (c == null) {
                        Log.w(TAG, "playback session not reachable")
                        toggleWhenReady = false
                        publish()
                        return@addListener
                    }
                    controller = c
                    c.addListener(listener)
                    publish()
                    if (toggleWhenReady) {
                        toggleWhenReady = false
                        runCatching { toggle(c) }.onFailure { Log.w(TAG, "tile toggle failed", it) }
                    }
                },
                ContextCompat.getMainExecutor(this),
            )
        }.onFailure { Log.w(TAG, "could not connect to the playback session", it) }
    }

    /** The player behind the tile: the connected controller, or the running service's own player before it answers. */
    private fun player(): Player? = controller ?: PlaybackHub.service?.player

    /** Toggles the session the way the notification's play/pause does. */
    private fun toggle(p: Player) {
        if (playing(p)) {
            p.pause()
        } else {
            if (p.playbackState == Player.STATE_IDLE && p.mediaItemCount > 0) p.prepare()
            p.play()
        }
    }

    /** Played, or buffering after a play: either way the button offers pause, not play. */
    private fun playing(p: Player): Boolean =
        p.isPlaying || (p.playWhenReady && p.playbackState == Player.STATE_BUFFERING)

    /** Draws the tile from [player]: active while it plays, inactive while paused, unavailable when no session runs. */
    private fun publish() {
        val tile = qsTile ?: return
        runCatching {
            val p = player()
            val plays = runCatching { p != null && playing(p) }.getOrDefault(false)
            val label =
                when {
                    p == null -> R.string.playback_tile_media_label
                    plays -> R.string.playback_tile_pause_label
                    else -> R.string.playback_tile_play_label
                }
            tile.state =
                when {
                    p == null -> Tile.STATE_UNAVAILABLE
                    plays -> Tile.STATE_ACTIVE
                    else -> Tile.STATE_INACTIVE
                }
            tile.label = getString(label)
            tile.icon = Icon.createWithResource(this, if (plays) R.drawable.ic_tile_pause else R.drawable.ic_tile_play)
            if (Build.VERSION.SDK_INT >= 29) tile.contentDescription = getString(label)
            tile.updateTile()
        }.onFailure { Log.w(TAG, "tile update failed", it) }
    }

    private companion object {
        const val TAG = "PlaybackTile"
    }
}
