package com.nocturne.music.feature.lyrics

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nocturne.engine.lyrics.LyricsTimeline
import com.nocturne.music.core.feature.LocalPlayerSheet
import com.nocturne.music.graph
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.ui.player.LyricsBridge
import com.nocturne.music.ui.theme.Au

/** A quiet three-line preview of the real lyrics, opening the full lyrics when tapped. */
@Composable
fun VinylLyricPreview(
    player: PlayerConnection,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    singleLine: Boolean = false,
    /** The landscape strip: one 16 sp line, the size the reference gives it, instead of the portrait's 22 sp headline. */
    strip: Boolean = false,
) {
    val graph = LocalContext.current.graph
    val enabled by graph.prefs.state(LyricsPrefs.SmallLine)
    val item = player.current
    val sheet = LocalPlayerSheet.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val life by lifecycle.currentStateFlow.collectAsState()
    val visible = sheet?.hidden?.value != true && !LyricsBridge.covered && life.isAtLeast(Lifecycle.State.STARTED)
    // No lookup, collection or ticker is kept alive under the collapsed sheet or the full lyrics.
    if (!enabled || item == null || !visible) return

    val repo = remember(graph) { LyricsRepository.get(graph) }
    val state by remember(repo, item.mediaId) { repo.state(item) }.collectAsState(initial = LyricsState.Loading)
    val lyrics = (state as? LyricsState.Ready)?.lyrics?.takeIf { it.songId == item.mediaId } ?: return
    key(item.mediaId) {
        VinylLyricContent(
            player, lyrics, onOpen, modifier, compact, singleLine, strip,
            paused = { sheet?.hidden?.value == true || LyricsBridge.covered || !life.isAtLeast(Lifecycle.State.STARTED) },
        )
    }
}

/** Keep early exits in a normal composable function, not inside Compose's inline key block (R8 dex lowering). */
@Composable
private fun VinylLyricContent(
    player: PlayerConnection,
    lyrics: SongLyrics,
    onOpen: () -> Unit,
    modifier: Modifier,
    compact: Boolean,
    singleLine: Boolean,
    strip: Boolean,
    paused: () -> Boolean,
) {
    val ink = LocalContentColor.current
    val interaction = remember { MutableInteractionSource() }
    val clickable = modifier.fillMaxWidth().clickable(interaction, indication = null, role = Role.Button, onClick = onOpen)
    if (!lyrics.synced) {
        val lines = remember(lyrics.doc, singleLine) { lyrics.doc.lines.filter { !it.background && it.text.isNotBlank() }.take(if (singleLine) 1 else 3) }
        if (lines.isEmpty()) return
        // Plain lyrics have no invented position or progression: just their first three actual lines.
        Column(clickable, verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 6.dp)) {
            lines.forEachIndexed { index, line ->
                VinylPreviewLine(line.text, dominant = index == 0, active = false, ink = ink, compact = compact, strip = strip)
            }
        }
    } else {
        if (lyrics.timeline.mainLines.isEmpty()) return
        // A song, document or offset change starts a fresh clock, rather than inheriting the old song's time.
        key(lyrics.timeline, lyrics.offsetMs) {
            val ticker = rememberLyricsTicker(
                player,
                lyrics.offsetMs,
                paused = paused,
            )
            val initialTime = remember(player, lyrics.timeline, lyrics.offsetMs) { player.positionMs() + lyrics.offsetMs }
            val window by remember(lyrics.timeline, ticker) {
                derivedStateOf {
                    val tick = ticker.time
                    // Before the first frame, use the actual position (including offset), not the ticker's zero.
                    vinylLyricWindow(lyrics.timeline, if (ticker.nowNanos == 0L) initialTime else tick)
                }
            }
            Column(clickable, verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 6.dp)) {
                if (singleLine) {
                    // one line only: the staged skins give the lyric slot a fixed 32 dp, so the neighbours would clip
                    (window.current ?: window.previous ?: window.next)?.let {
                        VinylPreviewLine(it, dominant = true, active = window.active, ink = ink, compact = compact, strip = strip)
                    }
                } else {
                    window.previous?.let { VinylPreviewLine(it, dominant = false, active = false, ink = ink, compact = compact, strip = strip) }
                    window.current?.let { VinylPreviewLine(it, dominant = true, active = window.active, ink = ink, compact = compact, strip = strip) }
                    window.next?.let { VinylPreviewLine(it, dominant = false, active = false, ink = ink, compact = compact, strip = strip) }
                }
            }
        }
    }
}

internal data class VinylLyricWindow(val previous: String?, val current: String?, val next: String?, val active: Boolean)

/** Neighbors come from mainLines, never backing vocals, blanks or fabricated elapsed-time buckets. */
internal fun vinylLyricWindow(timeline: LyricsTimeline, timeMs: Long): VinylLyricWindow {
    val main = timeline.mainLines
    if (main.isEmpty()) return VinylLyricWindow(null, null, null, false)
    var current = timeline.singleLineAt(timeMs, 120L)
    val latest = timeline.latestStarted(timeMs)
    // Preserve a short instrumental breath, but stop claiming the old line is current after three seconds.
    if (current < 0 && latest >= 0 && timeMs - timeline.singleLineEnd(latest) < 3_000L) current = latest
    val active = current >= 0
    val anchor = if (active) current else if (latest >= 0) latest else main[0]
    val ordinal = main.binarySearch(anchor).coerceAtLeast(0)
    fun text(at: Int): String? = if (at in main.indices) timeline.lines[main[at]].text else null
    // Before singing starts, the upcoming first line is visible but muted; long gaps keep real context, also muted.
    return VinylLyricWindow(text(ordinal - 1), text(ordinal), text(ordinal + 1), active)
}

@Composable
private fun VinylPreviewLine(text: String, dominant: Boolean, active: Boolean, ink: Color, compact: Boolean, strip: Boolean = false) {
    Text(
        text,
        style = when {
            strip && dominant -> Au.type.item.copy(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
            dominant ->
                Au.type.title.copy(fontSize = if (compact) 20.sp else 22.sp, lineHeight = if (compact) 24.sp else 28.sp, fontWeight = FontWeight.SemiBold)
            else -> Au.type.small.copy(fontSize = if (compact) 12.sp else 14.sp, lineHeight = if (compact) 14.sp else 18.sp)
        },
        color = ink.copy(alpha = ink.alpha * if (dominant) { if (active) 1f else 0.72f } else 0.48f),
        maxLines = if (strip) 1 else if (dominant && !compact) 2 else 1,
        overflow = TextOverflow.Ellipsis,
    )
}
