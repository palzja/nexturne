package com.nocturne.music.playback

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.nocturne.music.core.settings.Prefs
import com.nocturne.music.feature.playback.PlaybackPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Crossfade (FEATURES 14.12) with a second "tail" player: shortly before the fade the tail player is prepared with the
 * current song at the fade point (it reads from the cache); at song length minus the fade length the tail takes over
 * the end of the song while the main player moves on to the next song (or the same one with repeat-one) and rises
 * as 1-(1-p)^2 while the tail falls as (1-p)^2, over fade length / speed. The queue, the session and the notification
 * stay with the main player. The fade waits while paused; any user seek or skip ends it at once.
 *
 * Both players are summed by the output, so the overlap is normalised to constant power ([blendTrim]): the blend is
 * never louder or quieter than either song, and a song played without a crossfade is untouched (trim exactly 1).
 *
 * Skipped when the song is shorter than the fade, when there is no next song (unless repeat-one), when an end-of-song
 * sleep timer is set, and with "Disable for gapless albums" when the next song has the same album title.
 */
@OptIn(UnstableApi::class)
internal class Crossfader(
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val main: () -> ExoPlayer,
    private val newTail: () -> ExoPlayer,
    private val mixer: VolumeMixer,
    private val blocked: () -> Boolean,
) {
    private enum class Phase { IDLE, ARMED, HANDOVER, FADING }

    private var phase = Phase.IDLE
    private var tail: ExoPlayer? = null
    private var job: Job? = null
    private var fadeMs = 5_000L
    private var progressMs = 0L
    private var lastTick = 0L
    private var armedFor: String? = null

    /**
     * The transport fade's factor lives in [VolumeMixer.base] (see [TransportFade]); this only drives it, so it rides
     * inside the same base instead of becoming a third writer of ExoPlayer.volume. A blend pins it at 1.
     */
    private val transport =
        TransportFade(
            mixer,
            scope,
            { runCatching { main().isPlaying }.getOrDefault(false) },
        ) { active }

    /** Gain of the main player during a fade (the new song rising). */
    var mainGain = 1f
        private set
    private var tailGain = 0f

    fun start() {
        job?.cancel()
        job =
            scope.launch {
                // the clock runs only while crossfade is switched on (it used to wake up four times a second for nothing)
                prefs.flow(PlaybackPrefs.Crossfade).collectLatest { on ->
                    if (!on) {
                        if (phase != Phase.IDLE) this@Crossfader.cancel()
                        return@collectLatest
                    }
                    while (isActive) {
                        delay(if (phase == Phase.IDLE) 250 else 50)
                        runCatching { step() }.onFailure { this@Crossfader.cancel() }
                    }
                }
            }
    }

    fun stop() {
        job?.cancel()
        cancel()
        transport.claim()
        tail?.release()
        tail = null
    }

    // ------------------------------------------------------------- transport fade

    /** Sound is starting (play, or the first sound of a new queue): faded in inside the mixer base. */
    fun transportStart() = transport.start()

    /** Sound is stopping (pause): faded out first, then [commit] runs, so the step never reaches the speaker. */
    fun transportStop(commit: () -> Unit) = transport.stop(commit)

    /** A jump (next/previous): cut at once so the seek gains no latency, then the new song fades in. */
    fun transportSkip() = transport.skip()

    private fun step() {
        val m = main()
        if (!prefs.now(PlaybackPrefs.Crossfade)) {
            if (phase != Phase.IDLE) cancel()
            return
        }
        when (phase) {
            Phase.IDLE -> maybeArm(m)
            Phase.ARMED -> maybeBegin(m)
            Phase.HANDOVER -> {}
            Phase.FADING -> advance(m)
        }
    }

    private fun fadeLength(): Long = (prefs.now(PlaybackPrefs.CrossfadeSeconds).toInt().coerceIn(1, 15) * 1000L)

    private fun eligible(m: ExoPlayer): Boolean {
        if (!m.isPlaying || blocked()) return false
        val d = m.duration
        if (d == C.TIME_UNSET || d <= 0) return false
        fadeMs = fadeLength()
        if (d < fadeMs + 2_000) return false
        val cur = m.currentMediaItem ?: return false
        if (m.repeatMode == Player.REPEAT_MODE_ONE) return true
        if (!m.hasNextMediaItem()) return false
        val next = m.getMediaItemAt(m.nextMediaItemIndex)
        if (prefs.now(PlaybackPrefs.CrossfadeSkipGapless)) {
            val a = cur.mediaMetadata.albumTitle?.toString()
            if (!a.isNullOrBlank() && a == next.mediaMetadata.albumTitle?.toString()) return false
        }
        return true
    }

    private fun maybeArm(m: ExoPlayer) {
        if (!eligible(m)) return
        val speed = m.playbackParameters.speed.coerceAtLeast(0.25f)
        val left = m.duration - m.currentPosition
        // prepare the tail about 6 s (of playing time) before the fade
        if (left > fadeMs + (6_000 * speed).toLong()) return
        if (left <= fadeMs) return
        val item = m.currentMediaItem ?: return
        val t = tail ?: newTail().also { tail = it }
        t.setMediaItem(item, m.duration - fadeMs)
        t.playbackParameters = m.playbackParameters
        t.volume = 0f
        t.playWhenReady = false
        t.prepare()
        armedFor = item.mediaId
        phase = Phase.ARMED
    }

    private fun maybeBegin(m: ExoPlayer) {
        val t = tail ?: return cancel()
        // a pause that is still fading out must not turn into a blend underneath itself
        if (transport.pausing) return cancel()
        if (m.currentMediaItem?.mediaId != armedFor || !m.isPlaying && m.playbackState != Player.STATE_READY) return cancel()
        if (!eligible(m)) return cancel()
        val left = m.duration - m.currentPosition
        if (left > fadeMs) return
        if (t.playbackState != Player.STATE_READY) {
            // the tail is not ready: no fade this time, the song ends gaplessly
            return cancel()
        }
        // the tail continues the song from where the main player is
        phase = Phase.HANDOVER
        // the blend now owns the gain path: the transport fade is pinned at 1 (and any ramp of it dropped)
        transport.claim()
        t.seekTo(m.currentPosition + 60)
        t.volume = 0f
        t.playWhenReady = true
        scope.launch {
            // wait until the tail really plays, then swap over in 40 ms
            val until = SystemClock.elapsedRealtime() + 1_500
            while (!t.isPlaying && SystemClock.elapsedRealtime() < until) delay(10)
            if (phase != Phase.HANDOVER) return@launch
            if (!t.isPlaying) return@launch cancel()
            for (i in 1..4) {
                val x = i / 4f
                tailGain = x
                mainGain = 1f - x
                applyGains()
                delay(10)
            }
            val mm = main()
            mainGain = 0f
            applyGains()
            if (mm.repeatMode == Player.REPEAT_MODE_ONE) mm.seekTo(mm.currentMediaItemIndex, 0) else mm.seekToNextMediaItem()
            progressMs = 0
            lastTick = SystemClock.elapsedRealtime()
            phase = Phase.FADING
            PlaybackHub.crossfadingState.value = true
        }
    }

    private fun advance(m: ExoPlayer) {
        val t = tail ?: return cancel()
        val now = SystemClock.elapsedRealtime()
        val playing = m.playWhenReady
        if (!playing) {
            // the fade waits while paused
            if (t.playWhenReady) t.playWhenReady = false
            lastTick = now
            return
        }
        if (!t.playWhenReady) t.playWhenReady = true
        progressMs += now - lastTick
        lastTick = now
        val speed = m.playbackParameters.speed.coerceAtLeast(0.25f)
        val p = (progressMs / (fadeMs / speed)).coerceIn(0f, 1f)
        mainGain = 1f - (1f - p) * (1f - p)
        tailGain = (1f - p) * (1f - p)
        applyGains()
        if (p >= 1f || t.playbackState == Player.STATE_ENDED) finish()
    }

    private fun finish() {
        phase = Phase.IDLE
        tail?.let {
            it.stop()
            it.clearMediaItems()
        }
        mainGain = 1f
        tailGain = 0f
        applyGains()
        armedFor = null
        PlaybackHub.crossfadingState.value = false
    }

    /** Ends any fade at once (user seek, skip, new queue, setting off). */
    fun cancel() {
        // Nothing to unwind: no blend is running and the crossfade gain is at unity. The transport fade is a factor of
        // the base itself (see applyGains), so a ramp in flight is not this object's to cancel here - this runs on every
        // user play/pause, and cancelling the ramp would put the step straight back. The condition still has to include
        // it: "idle" may only mean "the gain path is at unity" when no ramp is shaping it.
        if (phase == Phase.IDLE && mainGain == 1f && transport.settled) return
        finish()
    }

    /**
     * Applies the mixer's volume (with the fade gains and the blend trim) to both players. The transport fade is already
     * a factor of [VolumeMixer.base], so it composes with the sleep fade, the duck, the system-bar trim and the app
     * volume instead of replacing any of them; this only adds what belongs to the two players.
     */
    fun applyGains() {
        val base = mixer.base
        val trim = blendTrim()
        runCatching { main().volume = base * mainGain * trim }
        tail?.let { runCatching { it.volume = base * tailGain * trim } }
    }

    /**
     * Headroom for the overlap. The two players are summed by the output: their powers add (g1^2 + g2^2) while their
     * peaks add linearly (g1 + g2), so an un-normalised blend is up to 2 dB down in the middle of the fade while the
     * peaks of the two songs can still meet at the level of either one - the transition sags and then settles instead of
     * holding one level.
     *
     * Power normalisation, 1 / sqrt(g1^2 + g2^2), was chosen over ReChord's 1 / sqrt(g1 + g2):
     *  - it is exactly 1.0 whenever only one player is sounding (g2 = 0 at p = 0, g1 = 0 at p = 1), so a song played
     *    without a crossfade is never quieter than it is today, and the trim vanishes the moment the blend ends;
     *  - it makes the summed power constant for the whole fade - the equal-power crossfade, only factored out as one
     *    trim shared by both players, so neither side is ever louder than base (each gain stays <= 1);
     *  - 1 / sqrt(g1 + g2) is not unity at the ends of a fade whose two curves do not sum to 1, and here it would be
     *    worse than useless: the crossfade curve is complementary, g1 + g2 = 1 at every point, so that formula would
     *    return 1.0 for the whole blend and leave the sag exactly where it is.
     *
     * With this curve the trim only ever lifts (max 1 / sqrt(0.625) = 1.265, about +2 dB at the middle); the clamp is
     * there so a future gain pair can never ask for more than that.
     */
    private fun blendTrim(): Float {
        if (phase != Phase.HANDOVER && phase != Phase.FADING) return 1f
        val power = mainGain * mainGain + tailGain * tailGain
        if (power <= 1e-4f) return 1f
        return (1f / sqrt(power)).coerceIn(1f, MAX_TRIM)
    }

    val active: Boolean get() = phase == Phase.FADING || phase == Phase.HANDOVER

    private companion object {
        /** Ceiling for [blendTrim]: +3.2 dB, never reached by the 1-(1-p)^2 / (1-p)^2 pair. */
        const val MAX_TRIM = 1.45f
    }
}
