package com.nocturne.music.ui.player

import android.util.Log
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.nocturne.engine.stream.VideoPick
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.feature.canvas.CanvasHooks
import com.nocturne.music.feature.playback.PlaybackPrefs
import com.nocturne.music.graph
import com.nocturne.music.playback.InnerTubeXStreams
import com.nocturne.music.playback.NewPipeVideo
import com.nocturne.music.playback.PlayerConnection
import com.nocturne.music.playback.VideoFinder
import com.nocturne.music.playback.VideoLookup
import com.nocturne.music.playback.VideoQualityPrefs
import com.nocturne.music.playback.VideoSource
import com.nocturne.music.playback.VideoTarget
import com.nocturne.music.playback.isVideoSong
import com.nocturne.music.ui.components.Toasts
import com.nocturne.music.ui.theme.Au
import com.nocturne.music.ui.theme.GlassKind
import com.nocturne.music.ui.theme.glass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Video mode (FEATURES 14.9, spec 7B.5.6): the "Audio | Video" pill chooses whether the cover area shows the song's
 * music video. The audio always plays from the queue entry; the video (the song itself when it is a video, else its
 * music video found by [VideoFinder]) plays muted beside it in its own small player, kept in step with the audio
 * (the audio is master). One decoder at a time: animated covers step aside meanwhile.
 */
object VideoMode {
    private const val KEEP = 64
    private const val ONCE_FOR_MS = 5 * 60_000L

    /** How many resolved pictures are kept: the songs of one listening session, nothing more. */
    private const val KEEP_STREAMS = 8

    /** How long a kept picture may be replayed. googlevideo's addresses expire; past this the extractors are asked. */
    private const val STREAM_FOR_MS = 30 * 60_000L

    /**
     * The last few resolved pictures by mediaId, least recently used first. Memory only — a restart of the app asks the
     * extractors again — and one entry per song: a picture is only ever replayed for the song it was resolved for, at
     * the height it was resolved at.
     */
    private val kept =
        object : LinkedHashMap<String, VideoStream>(KEEP_STREAMS, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, VideoStream>?): Boolean = size > KEEP_STREAMS
        }

    /**
     * The picture [mediaId] already had at [cap], or null when there is none, it was asked for at another height (the
     * quality list is not a label: a picture resolved at 720p must not be served for a 1080p choice), or it is older
     * than [STREAM_FOR_MS]. A stale entry is dropped on the way out.
     */
    internal fun keptStream(mediaId: String, cap: Int): VideoStream? {
        val k = synchronized(kept) { kept[mediaId] } ?: return null
        if (k.cap == cap && System.currentTimeMillis() - k.at <= STREAM_FOR_MS) return k
        synchronized(kept) { kept.remove(mediaId) }
        return null
    }

    /** [mediaId] resolved a picture at [cap]: the next time video mode opens for it, the player is built from it. */
    internal fun keepStream(mediaId: String, stream: VideoStream) {
        synchronized(kept) { kept[mediaId] = stream }
    }

    /**
     * The kept picture of [mediaId] must not be replayed: googlevideo refused it, its container would not parse, the
     * player failed on it, or the song went back to Audio because it had no usable video at all.
     */
    internal fun forgetStream(mediaId: String) {
        synchronized(kept) { kept.remove(mediaId) }
    }

    /** The pill's choice per song (the last 64), true = Video. */
    private val choices = mutableStateMapOf<String, Boolean>()
    private val order = ArrayDeque<String>()

    /** "Play video automatically from Video results": songs to open in video once, with the time the request ends. */
    private val once = HashMap<String, Long>()

    /**
     * A picture of the current song is on screen (a frame has landed and the fade has begun). The cover underneath it is
     * dropped for that time, as ReChord's player does: two pictures in the same box — the still cover showing through
     * around a letterboxed video — read as one image smeared over another.
     */
    var pictureShown by mutableStateOf(false)

    /** Looking up or preparing the video of the current song. */
    var busy by mutableStateOf(false)

    /** Video wanted for [mediaId]: the song's own choice, a pending Video-result request, else [default]. */
    fun isVideo(mediaId: String, default: Boolean): Boolean {
        choices[mediaId]?.let { return it }
        val until = synchronized(once) { once[mediaId] }
        if (until != null && until > System.currentTimeMillis()) return true
        return default
    }

    /** Video was asked for this song itself (a tap or a Video result), not only by the stored default. */
    fun askedFor(mediaId: String): Boolean = choices[mediaId] == true

    /** The song became current: a pending Video-result request turns into its choice (once). */
    fun consumeRequest(mediaId: String) {
        val until = synchronized(once) { once.remove(mediaId) } ?: return
        if (until > System.currentTimeMillis() && choices[mediaId] == null) remember(mediaId, true)
    }

    /** A tap on the pill: the choice for this song, and the default for later songs. */
    fun choose(graph: AppGraph, mediaId: String, video: Boolean) {
        remember(mediaId, video)
        graph.prefs.put(PlaybackPrefs.VideoDefault, video)
    }

    /** The song is not played as video (no usable video, or it failed); the stored default stays. */
    fun audioFor(mediaId: String) = remember(mediaId, false)

    /** A Videos-filter search result was tapped: open it in video once if it starts within 5 minutes. */
    fun requestOnce(mediaId: String) {
        synchronized(once) {
            val now = System.currentTimeMillis()
            once.entries.removeAll { it.value < now }
            once[mediaId] = now + ONCE_FOR_MS
        }
    }

    private fun remember(mediaId: String, video: Boolean) {
        choices[mediaId] = video
        order.remove(mediaId)
        order.addLast(mediaId)
        while (order.size > KEEP) choices.remove(order.removeFirst())
    }
}

/**
 * The "Audio | Video" pill (7B.5.6): a 168 x 48 dp touch box with 6 dp bottom padding around a 168 x 36 dp capsule with
 * 3 dp inner padding and a sliding half-width puck (spring 0.72 / 1500). Over the full-bleed cover the track is control
 * glass and the puck white 14 % with a 0.8 dp white 12 % border (dark) or surface-1 with a 3 dp shadow (light); over a
 * card the track is black 38 % with a 0.8 dp white 22 % border and the puck white 26 %. Shown for YouTube songs that
 * are videos or whose music video was found; while the search runs (it starts only here, so only while the player is
 * open) the Video side shows a small spinner, and the pill disappears when nothing is found.
 */
@Composable
internal fun VideoPill(player: PlayerConnection, overCover: Boolean, modifier: Modifier = Modifier) {
    val item = player.current ?: return
    if (!VideoFinder.eligible(item)) return
    val graph = LocalContext.current.graph
    // "Mode video" (Pemutar dan audio, default on)
    val enabled by graph.prefs.state(PlaybackPrefs.VideoMode)
    if (!enabled) return
    val default by graph.prefs.state(PlaybackPrefs.VideoDefault)
    LaunchedEffect(item.mediaId) {
        VideoMode.consumeRequest(item.mediaId)
        if (!item.isVideoSong) VideoFinder.find(graph, item)
    }
    val lookup = if (item.isVideoSong) VideoLookup.FOUND else VideoFinder.lookups[item.mediaId]
    if (lookup == VideoLookup.NONE || lookup == null) return
    val searching = lookup == VideoLookup.SEARCHING
    val c = Au.colors
    val glass = Au.look.glass
    val video = VideoMode.isVideo(item.mediaId, default)
    val puck = remember { Animatable(if (video) 1f else 0f) }
    LaunchedEffect(video) { puck.animateTo(if (video) 1f else 0f, spring(dampingRatio = 0.72f, stiffness = 1500f)) }
    val density = LocalDensity.current
    Box(modifier.size(168.dp, 48.dp).padding(bottom = 6.dp), contentAlignment = Alignment.BottomCenter) {
        val track = RoundedCornerShape(50)
        Box(
            Modifier
                .size(168.dp, 36.dp)
                .then(
                    if (overCover) Modifier.clip(track).background(Color.Black.copy(alpha = 0.38f)).border(0.8.dp, Color.White.copy(alpha = 0.22f), track)
                    else if (glass) Modifier.glass(track, GlassKind.CONTROL)
                    else Modifier.clip(track).background(c.surfaceHigh),
                )
                .padding(3.dp),
        ) {
            // the puck
            Box(
                Modifier
                    .offset { IntOffset((with(density) { 81.dp.toPx() } * puck.value).roundToInt(), 0) }
                    .width(81.dp)
                    .fillMaxHeight()
                    .then(
                        when {
                            overCover -> Modifier.clip(track).background(Color.White.copy(alpha = 0.26f)).border(0.8.dp, Color.White.copy(alpha = 0.30f), track)
                            c.dark -> Modifier.clip(track).background(Color.White.copy(alpha = 0.14f)).border(0.8.dp, Color.White.copy(alpha = 0.12f), track)
                            else -> Modifier.shadow(3.dp, track, ambientColor = Color.Black.copy(alpha = 0.08f), spotColor = Color.Black.copy(alpha = 0.14f)).clip(track).background(c.surface)
                        },
                    ),
            )
            Row(Modifier.fillMaxSize()) {
                PillLabel(stringResource(R.string.core_audio), selected = !video, overCover = overCover, busy = false) { VideoMode.choose(graph, item.mediaId, false) }
                PillLabel(stringResource(R.string.core_video), selected = video, overCover = overCover, busy = searching || (video && VideoMode.busy)) {
                    VideoMode.choose(graph, item.mediaId, true)
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.PillLabel(text: String, selected: Boolean, overCover: Boolean, busy: Boolean, onClick: () -> Unit) {
    val c = Au.colors
    val interactions = remember { MutableInteractionSource() }
    val color =
        if (overCover) (if (selected) Color.White else Color.White.copy(alpha = 0.72f))
        else (if (selected) c.text else c.muted)
    Box(
        Modifier.weight(1f).fillMaxHeight().clickable(interactions, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // press feedback: a 30 dp capsule, not the whole touch box
        Box(Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(50)).indication(interactions, ripple()))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                CircularProgressIndicator(color = color, strokeWidth = 1.5.dp, modifier = Modifier.size(11.dp))
                Spacer(Modifier.width(5.dp))
            }
            Text(text, style = Au.type.chip.copy(fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium), color = color, maxLines = 1)
        }
    }
}

/**
 * A resolved picture: its address, the headers its bytes must wear, the client that minted it, and whether the
 * address is an HLS playlist (a ladder of renditions) instead of one progressive file.
 *
 * Not private to this file any more: [VideoMode] keeps a few resolved ones, so stepping back to Audio and to Video
 * again does not ask the extractors for a picture the song already had.
 */
internal class Picture(
    val url: String,
    val hls: Boolean,
    val height: Int,
    val headers: Map<String, String>,
    /** InnerTubeX's profile id, or the engine client's name: a refusal benches exactly this one. */
    val profileId: String,
)

/**
 * A resolved video stream: the picture, how song time maps to it, the height it was asked at, and when it was resolved.
 * [at] is what lets [VideoMode] drop a kept stream: a googlevideo address expires, and a stale one would only cost a
 * refusal before the extractors were asked anyway.
 */
internal class VideoStream(
    val picture: Picture,
    val target: VideoTarget,
    val cap: Int,
    val at: Long = System.currentTimeMillis(),
)

private const val TAG = "NocturneVideo"

/** googlevideo's ways of saying it no longer honours an address; asking the same client again cannot help. */
private val REFUSAL_CODES = setOf(403, 404, 410)

/** How many attempts a picture gets before video mode gives up on the song. */
private const val MAX_ATTEMPTS = 2

/** Past this the picture jumps to the sound; under it only its rate is nudged. */
private const val SEEK_DRIFT_MS = 2_000L

/** No second drift seek inside this, however far the picture is: a seek here re-opens the stream. */
private const val SEEK_COOLDOWN_MS = 10_000L

/** Drift under this is in sync: the rate is not rewritten on every tick for it. */
private const val IGNORE_DRIFT_MS = 40L

/** A picture unready this long while the sound plays counts as stalled. */
private const val STALL_MS = 20_000L

/** How long one extractor may spend on a picture before the next one is asked (ReChord's own deadlines). */
private const val ITX_WAIT_MS = 10_000L
private const val NEWPIPE_WAIT_MS = 26_000L
private const val ENGINE_WAIT_MS = 12_000L

/** After InnerTubeX answers nothing for a song, the catalogue is left alone this long (ReChord's 10 minutes). */
private const val ITX_COOLDOWN_MS = 10 * 60_000L

/** Wall clock until which InnerTubeX is skipped: its empty answer would otherwise cost a whole stage on every retry. */
@Volatile
private var innerTubeCoolUntil = 0L

/** [error] is googlevideo refusing the address being read, not a decoder or a network failure. */
private fun isRefusal(error: PlaybackException): Boolean =
    generateSequence<Throwable>(error) { it.cause }
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .any { it.responseCode in REFUSAL_CODES }

/**
 * [error] is the container itself: the extractor could not enter the file it was handed (Build 18's
 * "Skipping atom with length > 2147483647"), or a playlist did not parse. A fresh address of the same kind cannot
 * help — the other kind of answer can.
 */
private fun isContainerError(error: PlaybackException): Boolean =
    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ||
        generateSequence<Throwable>(error) { it.cause }.any { it is ParserException }

/** A picture minted by InnerTubeX: the headers it returns already name the client that minted it. */
private fun innerTubePicture(source: VideoSource): Picture =
    Picture(source.url, source.hls, source.height, source.headers, source.profileId)

/**
 * NewPipe's picture. Its address comes from the watch page instead of a player call, so it is bound to no client
 * identity; the bytes are asked for as a browser — the dressing [NewPipeVideo] returns, and the same one the engine's
 * addresses already wear in [com.nocturne.music.playback.SongSources].
 */
private fun newPipePicture(source: VideoSource): Picture =
    Picture(source.url, source.hls, source.height, source.headers, source.profileId)

/**
 * The engine's own answer, kept from Build 18 as the last fallback. Its address was minted by one of the engine's
 * clients, which carry no headers of their own, so the bytes wear that client's agent plus the identity dressing the
 * engine's clients expect (no agent is ever invented for the InnerTubeX path — see the player below).
 */
private fun enginePicture(pick: VideoPick): Picture =
    Picture(
        url = pick.url,
        hls = false,
        height = pick.format.height,
        headers =
            mapOf(
                "User-Agent" to pick.userAgent,
                "Accept-Encoding" to "identity",
                "Origin" to "https://www.youtube.com",
                "Referer" to "https://www.youtube.com/",
            ),
        profileId = pick.clientName,
    )

/**
 * The video over the current cover while video mode is on: the song's cover blown up and blurred under the picture (the
 * cover area keeps its colour instead of turning into a black hole), with the whole picture letterboxed (16:9 until
 * known) between (status bar + 72 dp) and 56 dp above the bottom; it fades in 300 ms after the first frame. The video
 * player exists only while this is on screen and the app is in front; in the background it pauses and is released
 * after 3 s, and it is rebuilt at the audio position on return. Its bytes are fetched as the client that minted the
 * address; when googlevideo refuses that address mid-stream (403/404/410) the next client is asked instead, and when
 * the container will not parse the HLS answer of the same video is asked once. A song without a usable video turns back
 * to Audio with a short message.
 *
 * A resolved picture is kept by [VideoMode] (the last few songs, at the height it was resolved at), so stepping back to
 * Audio and to Video again mounts it without asking an extractor and without the pill's spinner. The height the chain
 * asks for is [VideoQualityPrefs.cap]: the chip at the end of the pill's row opens the list, and a height chosen while
 * this picture is on screen replaces it ([swap]) instead of only relabelling it.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoLayer(player: PlayerConnection, item: MediaItem?, modifier: Modifier) {
    val context = LocalContext.current
    val graph = context.graph
    val enabled by graph.prefs.state(PlaybackPrefs.VideoMode)
    val default by graph.prefs.state(PlaybackPrefs.VideoDefault)
    val wanted = item != null && enabled && VideoFinder.eligible(item) && VideoMode.isVideo(item.mediaId, default)
    if (item == null || !wanted) {
        LaunchedEffect(Unit) {
            CanvasHooks.videoModeActive.value = false
            VideoMode.busy = false
            VideoMode.pictureShown = false
        }
        return
    }
    val scope = rememberCoroutineScope()
    val alpha = remember(item.mediaId) { Animatable(0f) }
    var stream by remember(item.mediaId) { mutableStateOf<VideoStream?>(null) }
    var attempt by remember(item.mediaId) { mutableIntStateOf(0) }
    // a height picked in the quality list while this song plays: the picture is dropped and resolved again (see swap)
    var revision by remember(item.mediaId) { mutableIntStateOf(0) }
    // heights that were asked for and not given, per song: the player says so once, the list keeps saying it
    val toldLow = remember(item.mediaId) { HashSet<Int>() }
    // clients whose addresses googlevideo refused for this song: each gets one fresh address, then the next client
    val refused = remember(item.mediaId) { HashSet<String>() }
    // a progressive answer whose container would not parse: ask for the HLS ladder instead, once per song
    var hlsTried by remember(item.mediaId) { mutableStateOf(false) }
    var preferHls by remember(item.mediaId) { mutableStateOf(false) }
    var view by remember { mutableStateOf<TextureView?>(null) }
    var size by remember { mutableStateOf(VideoSize.UNKNOWN) }
    // a frame has been drawn by this player (the fade may still be waiting for the picture to reach the sound)
    var framed by remember(item.mediaId) { mutableStateOf(false) }

    // in front (started) or not; the video player is dropped 3 s after the app left the screen
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var front by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    var alive by remember { mutableStateOf(front) }
    DisposableEffect(lifecycle) {
        val obs =
            LifecycleEventObserver { _, e ->
                when (e) {
                    Lifecycle.Event.ON_START -> {
                        front = true
                        alive = true
                    }
                    Lifecycle.Event.ON_STOP -> front = false
                    else -> {}
                }
            }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(front) {
        if (!front) {
            delay(3_000)
            alive = false
        }
    }

    fun giveUp(missing: Boolean) {
        // "no video" is only worth a message when video was asked for this song (not just the stored default)
        val asked = VideoMode.askedFor(item.mediaId)
        VideoMode.pictureShown = false
        // whatever was kept for the song is not a picture worth replaying
        VideoMode.forgetStream(item.mediaId)
        VideoFinder.markUnusable(item.mediaId)
        VideoMode.audioFor(item.mediaId)
        if (!missing || asked) Toasts.show(context.getString(if (missing) R.string.core_video_missing else R.string.core_video_failed))
    }

    /**
     * Drops the picture and its fade, then resolves again: the next client after a refusal, the HLS ladder after a
     * container error, or a fresh mint of the same answer. The fade starts at 0 again so a new stream cannot pop in at
     * the old picture's place.
     */
    fun retry() {
        stream = null
        framed = false
        VideoMode.pictureShown = false
        scope.launch { alpha.snapTo(0f) }
        scope.launch {
            delay(if (attempt == 0) 1_000 else 3_000)
            attempt++
        }
    }

    /**
     * The height was changed while a picture was on screen: that picture is dropped, the fade starts at 0 and the stream
     * is resolved again at the new height — the shape of [retry] without its wait, since nothing was refused and the
     * choice is simply new. It does not spend an [MAX_ATTEMPTS] either: a choice the user made must not use up the tries
     * a real failure needs. The picture kept at the old height stays in [VideoMode], so going back to it is instant.
     */
    fun swap() {
        Log.i(TAG, "video of ${item.mediaId}: height changed, resolving again")
        stream = null
        framed = false
        VideoMode.pictureShown = false
        scope.launch { alpha.snapTo(0f) }
        revision++
    }

    // The chosen height reaches the extraction below through the resolve effect's own read of the pref; this only makes
    // sure a picture already on screen is replaced rather than left claiming a height it is not at. The pill's spinner
    // comes back for the re-resolve, since a fresh picture is exactly what the pill's Video side shows.
    val quality by graph.prefs.state(VideoQualityPrefs.Cap)
    LaunchedEffect(quality) {
        val shown = stream ?: return@LaunchedEffect
        if (shown.cap == VideoQualityPrefs.cap(context, graph)) return@LaunchedEffect
        swap()
    }

    /**
     * One InnerTubeX ask, with a deadline. The catalogue sets no timeout of its own, and a call that never returns
     * keeps the picture from ever being mounted: the pill shows Video, nothing else happens, and the cover simply stays
     * on screen — the shape of both failing builds. A timed-out stage is treated as an empty one, so the next extractor
     * is asked.
     */
    suspend fun itxPicture(videoId: String, cap: Int, allowHls: Boolean, skip: Set<String>): VideoSource? =
        withTimeoutOrNull(ITX_WAIT_MS) {
            InnerTubeXStreams.resolveVideo(videoId, cap, allowHls = allowHls, skipClients = skip)
        }.also {
            if (it == null) Log.w(TAG, "video of $videoId: innertubex answered nothing (allowHls=$allowHls)")
        }

    LaunchedEffect(item.mediaId, attempt, revision) {
        CanvasHooks.videoModeActive.value = true
        // The height in force now: the user's choice, else the one the phone and its network deserve.
        val cap = VideoQualityPrefs.cap(context, graph)
        // A picture this song already had at this very height — kept when it stepped back to Audio, or before the height
        // was changed — is mounted straight away: no extractor is asked, no stage deadline is waited for, and the pill
        // shows no spinner. Only the player's first frame and its fade are waited for, exactly as for a fresh picture.
        val kept = VideoMode.keptStream(item.mediaId, cap)
        if (kept != null) {
            Log.i(TAG, "video of ${item.mediaId}: kept picture at $cap, no lookup")
            stream = kept
            return@LaunchedEffect
        }
        VideoMode.busy = true
        try {
            val target = VideoFinder.find(graph, item)
            if (target == null) {
                giveUp(missing = true)
                return@LaunchedEffect
            }
            // never ask a client that already refused this song: the resolver moves on to the next one
            val skip = refused.toSet()
            // Three extractors behind three deadlines, the way ReChord runs them. InnerTubeX mints as one of its
            // catalogue's clients (the same catalogue that mints the audio this phone plays); NewPipe works the watch
            // page itself and solves the signature and the `n` throttling there, which is why it still answers when the
            // catalogue has nothing; the engine's own clients are the last word. A stage without a deadline is a stage
            // that can hang for the length of the song: the picture never appears, the pill stays on Video and the
            // cover just sits there, which is exactly what Build 18 and 19 did.
            val picture =
                withContext(Dispatchers.IO) {
                    val started = System.currentTimeMillis()
                    val itx =
                        if (System.currentTimeMillis() < innerTubeCoolUntil) {
                            Log.i(TAG, "video of ${target.videoId}: innertubex cooling down, straight to newpipe")
                            null
                        } else {
                            val first = if (preferHls) null else itxPicture(target.videoId, cap, allowHls = false, skip)
                            first
                                ?: itxPicture(target.videoId, cap, allowHls = true, skip)
                                ?: run {
                                    // nothing usable for this song: an empty catalogue answer costs a whole stage, so
                                    // it is left alone for a while instead of being asked again on every retry
                                    innerTubeCoolUntil = System.currentTimeMillis() + ITX_COOLDOWN_MS
                                    Log.w(TAG, "video of ${target.videoId}: innertubex no picture, cooling down")
                                    null
                                }
                        }
                    val found =
                        itx?.let(::innerTubePicture)
                            ?: withTimeoutOrNull(NEWPIPE_WAIT_MS) {
                                NewPipeVideo.video(target.videoId, cap, graph.http, preferHls = preferHls)
                            }?.let(::newPipePicture)
                            ?: withTimeoutOrNull(ENGINE_WAIT_MS) { graph.youtube.videoStream(target.videoId, cap, skip) }
                                ?.let(::enginePicture)
                    if (found != null) {
                        Log.i(TAG, "video of ${target.videoId}: picture found in ${System.currentTimeMillis() - started} ms")
                    } else {
                        Log.w(TAG, "video of ${target.videoId}: no extractor had a picture")
                    }
                    found
                }
            if (picture == null) {
                // nothing asked had a picture: a first attempt means the song has none, a later one that it failed
                giveUp(missing = attempt == 0)
            } else {
                if (picture.hls) Log.i(TAG, "video of ${target.videoId}: hls answered ${picture.height}")
                // what the extractor could give at this height: the quality list greys out the rungs it did not reach
                VideoFinder.notePicture(item.mediaId, picture.height, cap)
                // and the stream itself is kept, so coming back to Video for this song asks nothing again
                val resolved = VideoStream(picture, target, cap)
                VideoMode.keepStream(item.mediaId, resolved)
                stream = resolved
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "video stream of ${item.mediaId} failed", e)
            if (attempt < MAX_ATTEMPTS) {
                delay(if (attempt == 0) 1_000 else 3_000)
                attempt++
            } else {
                giveUp(missing = false)
            }
        } finally {
            if (stream == null) VideoMode.busy = false
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            CanvasHooks.videoModeActive.value = false
            VideoMode.busy = false
            VideoMode.pictureShown = false
        }
    }

    val s = stream
    if (s == null || !alive) return
    val exo =
        remember(s) {
            // The bytes under the identity the mint bound to the address: googlevideo compares the fetch against the
            // client named in the URL (c=/cver=), and a mismatch gets a throttled trickle or a 403. InnerTubeX returns
            // exactly that identity in the headers of its answer; when they name no User-Agent the address does not
            // care, and OkHttp's own default is used — no agent is invented here.
            val http = OkHttpDataSource.Factory(graph.http).setDefaultRequestProperties(s.picture.headers)
            // Plain media3 sources, no custom range window: the answer is either one progressive file or a whole
            // playlist, and media3's own extractors know how to enter both.
            val media = MediaItem.fromUri(s.picture.url)
            val source =
                if (s.picture.hls) HlsMediaSource.Factory(http).createMediaSource(media)
                else ProgressiveMediaSource.Factory(http).createMediaSource(media)
            val builder = ExoPlayer.Builder(context.applicationContext)
            if (!s.picture.hls) {
                // progressive buffer 10-25 s, start after 0.5 s (1 s after a stall): a cushion to catch up with.
                // A playlist keeps media3's own load control.
                builder.setLoadControl(
                    DefaultLoadControl.Builder()
                        .setBufferDurationsMs(10_000, 25_000, 500, 1_000)
                        .build(),
                )
            }
            builder.build()
                .apply {
                    volume = 0f
                    trackSelectionParameters =
                        trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                            .apply {
                                // a playlist lists every rendition up to 4K: hold it to the height asked for. One
                                // progressive file is already the height asked for, so nothing is constrained there.
                                if (s.picture.hls) setMaxVideoSize(Int.MAX_VALUE, s.cap) else clearVideoSizeConstraints()
                            }
                            .build()
                    setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
                    // Open where the sound already is. Opening at byte 0 and then seeking to the sound is exactly
                    // the mid-file entry the extractor of Build 18 could not survive (an unknown atom with a bogus
                    // 32-bit length), and the picture has nothing to show at 0 anyway.
                    setMediaSource(source, s.target.videoMs(player.positionMs()))
                    prepare()
                }
        }
    DisposableEffect(exo) {
        val l =
            object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    // the picture only counts once it is at the sound's place, not merely drawn somewhere
                    framed = true
                    // the height that landed is the truth about what this video could give; a height that was asked for
                    // and not given is said out loud once, and the quality list keeps saying it
                    if (size.height > 0) {
                        VideoFinder.notePicture(item.mediaId, size.height, s.cap)
                        val chosen = graph.prefs.now(VideoQualityPrefs.Cap)
                        if (chosen in VideoQualityPrefs.HEIGHTS && size.height < chosen && toldLow.add(chosen)) {
                            Toasts.show(context.getString(R.string.core_video_quality_no_height, "${chosen}p"))
                        }
                    }
                    if (abs(exo.currentPosition - s.target.videoMs(player.positionMs())) > 1_500) return
                    VideoMode.busy = false
                    // the still cover under this layer is dropped now, so the picture is never two images at once
                    VideoMode.pictureShown = true
                    scope.launch { alpha.animateTo(1f, tween(300)) }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    size = videoSize
                }

                override fun onPlayerError(error: PlaybackException) {
                    Log.w(TAG, "video player of ${item.mediaId} failed: ${error.errorCodeName}", error)
                    // the kept picture is the address that just failed: it is never replayed, whatever goes wrong
                    VideoMode.forgetStream(item.mediaId)
                    val profile = s.picture.profileId
                    when {
                        // a refusal of this address: the client that minted it is done for this song, so the next
                        // client is asked instead of handing the same URL back
                        isRefusal(error) -> {
                            refused.add(profile)
                            Log.w(TAG, "video of ${item.mediaId}: $profile refused, asking the next client")
                            if (attempt < MAX_ATTEMPTS) retry() else giveUp(missing = false)
                        }
                        // the container will not parse: another progressive mint would fail the same way, so the HLS
                        // ladder of the same video is asked for (once per song)
                        isContainerError(error) && !s.picture.hls && !hlsTried -> {
                            Log.w(TAG, "video of ${item.mediaId}: container error, switching to hls")
                            hlsTried = true
                            preferHls = true
                            retry()
                        }
                        // anything else gets a fresh address once or twice; then the song keeps its sound only
                        attempt < MAX_ATTEMPTS -> retry()
                        else -> giveUp(missing = false)
                    }
                }
            }
        exo.addListener(l)
        onDispose {
            exo.removeListener(l)
            exo.release()
        }
    }
    // keep the picture in step with the sound (the audio is master): every 180 ms while playing, 1 s while paused
    LaunchedEffect(exo, player) {
        // how long the seek that has not landed yet is taking: that is the lead the next one aims ahead with
        var seekStartedAt = 0L
        var seekLeadMs = 180L
        var lastSeekAt = 0L
        var waitingSince = 0L

        fun seek(positionMs: Long) {
            exo.seekTo(positionMs.coerceAtLeast(0L))
            lastSeekAt = System.currentTimeMillis()
            seekStartedAt = lastSeekAt
            // the re-buffer a seek causes is the seek, not a stall of its own
            waitingSince = 0L
        }

        while (isActive) {
            val playing = player.isPlaying
            if (!front) {
                exo.playWhenReady = false
                delay(1_000)
                continue
            }
            val now = System.currentTimeMillis()
            val state = exo.playbackState
            val ready = state == Player.STATE_READY
            val buffering = state == Player.STATE_BUFFERING
            // the seek has landed (the player is ready again): its wall time, smoothed, is what the next one aims with
            if (seekStartedAt > 0L && ready) {
                seekLeadMs = ((seekLeadMs + (now - seekStartedAt)) / 2).coerceIn(0L, 500L)
                seekStartedAt = 0L
            }
            val want = s.target.videoMs(player.positionMs())
            val dur = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 }
            val base = player.speed.coerceIn(0.25f, 2f)
            // hold the last frame near the video's end
            val atEnd = dur != null && want >= dur - 200
            exo.playWhenReady = playing && !atEnd
            when {
                // a stream still loading has nothing to sync against and is no stall; seeking it would throw away
                // what it is fetching
                buffering -> waitingSince = 0L
                !ready -> {
                    // a picture that stays unready for this long while the audio plays counts as stalled
                    if (playing) {
                        if (waitingSince == 0L) waitingSince = now
                        if (now - waitingSince > STALL_MS) {
                            Log.w(TAG, "video of ${item.mediaId} stalled")
                            giveUp(missing = false)
                            break
                        }
                    } else {
                        waitingSince = 0L
                    }
                }
                atEnd -> if (dur != null && exo.currentPosition < dur - 400) seek(dur - 200)
                !playing -> {
                    waitingSince = 0L
                    // paused: the exact frame, so a scrub shows where it lands
                    if (abs(exo.currentPosition - want) > 250) seek(want)
                    if (exo.playbackParameters.speed != base) exo.playbackParameters = PlaybackParameters(base)
                }
                else -> {
                    waitingSince = 0L
                    val err = exo.currentPosition - want
                    if (abs(err) >= SEEK_DRIFT_MS) {
                        // too far to wait out and no longer a nudge's job: jump, at most once per cooldown, aiming
                        // where the sound will have got to by the time the seek has landed
                        if (now - lastSeekAt > SEEK_COOLDOWN_MS) seek(want + seekLeadMs)
                        if (exo.playbackParameters.speed != base) exo.playbackParameters = PlaybackParameters(base)
                    } else if (abs(err) > IGNORE_DRIFT_MS) {
                        // everything closer than a jump is caught by the rate, up to 15 % faster or slower
                        val nudge = (-err / 650f).coerceIn(-0.15f, 0.15f)
                        exo.playbackParameters = PlaybackParameters(base * (1f + nudge))
                    } else if (exo.playbackParameters.speed != base) {
                        exo.playbackParameters = PlaybackParameters(base)
                    }
                }
            }
            // a fresh stream puts its first frame on screen before it has reached the sound's place (the gate above
            // then stays shut): show it as soon as it is there, whatever it opened at
            if (ready && framed && alpha.value == 0f && abs(exo.currentPosition - want) <= 300) {
                VideoMode.busy = false
                VideoMode.pictureShown = true
                scope.launch { alpha.animateTo(1f, tween(300)) }
            }
            delay(if (playing) 180 else 1_000)
        }
    }

    Box(modifier.graphicsLayer { this.alpha = alpha.value }) {
        // No backdrop of its own, exactly like ReChord's player: the still cover under this layer is dropped the moment
        // a frame lands (VideoMode.pictureShown), so what surrounds a letterboxed picture is the page's own background
        // rather than a second, blurred copy of the artwork. Cover and video drawn into the same box is what read as one
        // picture smeared over another.
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // inside the square cover card: the whole card; over the full-screen cover: between the header and the pill
            val fullScreen = abs((maxHeight - maxWidth).value) > 4f
            val top = if (fullScreen) with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() } + 72.dp else 0.dp
            val room = (maxHeight - top - if (fullScreen) 56.dp else 0.dp).coerceAtLeast(0.dp)
            val ratio = if (size.width > 0 && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 16f / 9f
            val w = minOf(maxWidth, room * ratio)
            val h = w / ratio
            Box(Modifier.fillMaxWidth().padding(top = top).height(room), contentAlignment = Alignment.Center) {
                AndroidView(
                    factory = { ctx -> TextureView(ctx).also { view = it } },
                    modifier = Modifier.size(w, h),
                )
            }
            // The height the picture is really at, on the Audio | Video pill's own line, past its end: the pill keeps
            // its place and the picture keeps the whole width it had, because the chip is drawn over the letterbox band
            // the pill already keeps free rather than added to the layout. A chosen height is stored at once; the
            // picture already on screen is replaced by the effect above, never left claiming a height it is not at.
            VideoQualityControl(
                mediaId = item.mediaId,
                playing = if (framed && size.height > 0) size.height else s.picture.height,
                row = maxWidth,
                onPick = { chosen -> graph.prefs.put(VideoQualityPrefs.Cap, chosen) },
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
    val tv = view
    if (tv != null) {
        DisposableEffect(tv, exo) {
            exo.setVideoTextureView(tv)
            onDispose { exo.clearVideoTextureView(tv) }
        }
    }
}
