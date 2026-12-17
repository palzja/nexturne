package com.nocturne.music.feature.recognition

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.snapshotFlow
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.db.RecognitionEntity
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.engine.model.ArtistRef
import com.nocturne.engine.model.SearchFilter
import com.nocturne.engine.model.Thumbnail
import com.nocturne.engine.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Play on Nocturne" for a recognised song. The app has no route to YouTube Music search results that a feature can
 * open yet, so this first offers the app a music.youtube.com search link (used as soon as the main screen handles such
 * links, FEATURES.md 2.3); until then it searches YouTube Music itself and plays the best song with its radio.
 */
internal object PlayOnNocturne {
    fun query(row: RecognitionEntity): String = listOf(row.title, row.artist).filter { it.isNotBlank() }.joinToString(" ")

    /** The search link, when some screen of this app opens it. */
    fun searchLink(context: Context, query: String): Intent? {
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/search?q=" + Uri.encode(query)))
                .setPackage(context.packageName)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val handlers =
            runCatching { context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY) }.getOrDefault(emptyList())
        return intent.takeIf { handlers.isNotEmpty() }
    }

    /**
     * Opens the search or plays the song. [player] is the screen's player connection. Returns false (after a message)
     * when nothing could be played.
     */
    suspend fun play(context: Context, graph: AppGraph, player: PlayerConnection, row: RecognitionEntity): Boolean {
        val q = query(row)
        searchLink(context, q)?.let { intent ->
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        val track =
            try {
                withContext(Dispatchers.IO) {
                    graph.youtube.search(q, SearchFilter.SONGS).shelves.flatMap { it.items }.filterIsInstance<Track>().firstOrNull()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: row.matchedVideoId?.let { id ->
                Track(
                    videoId = id,
                    title = row.title,
                    artists = listOf(ArtistRef(row.artist)),
                    thumbnails = listOfNotNull((row.artworkLargeUrl ?: row.artworkUrl)?.let { Thumbnail(it, 400, 400) }),
                )
            }
        val connected = withTimeoutOrNull(5_000) { snapshotFlow { player.controller }.filterNotNull().first() }
        if (track == null || connected == null) {
            Toast.makeText(context, R.string.recognition_not_found, Toast.LENGTH_SHORT).show()
            return false
        }
        player.playWithRadio(track)
        return true
    }
}
