/*
 * The tape deck stage: the two reels, the tape path, the transport parts, the reload between songs and the
 * reel scrubber. Ported from ReChord's TapeDeck.kt (GPL-3.0, see licenses/components.json) with the same
 * contract as the vinyl record: it takes the place of the disc and the arm in the Tape Deck layout.
 */
package com.nocturne.music.ui.player.tape

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import coil3.compose.AsyncImage
import com.nocturne.music.feature.appearance.ReelCover
import com.nocturne.music.feature.appearance.TapeDeckAppearance
import com.nocturne.music.ui.player.formatTime

/**
 * Keeps the player's background, its ink and the song title in step with the Tape Deck reload: the old song's colour
 * and title stay while the old reels are on the deck (including while the new song loads), the title
 * fades as those reels leave, and the new colour and title come in as the new reels slide in.
 */
internal object TapeDeckReloadBackdrop {
    private var lastTone: Color = Color.Unspecified
    private var fromTone: Color = Color.Unspecified
    private var lastTargetTone: Color = Color.Unspecified
    private var heldAccent: Color = Color.Unspecified
    private var active = false
    private var activeToken: Long = 0L
    private var activeKey by mutableStateOf<String?>(null)
    private var blend by mutableFloatStateOf(1f)

    /** How far the running reload has got (0 to 1); -1 when none is playing. */
    private var reloadT by mutableFloatStateOf(-1f)

    /** True once the running reload has passed the point where the new song's title takes over. */
    private var captionSwapped by mutableStateOf(false)

    /** Opacity the held title starts the reload from: below 1 when it was still fading in. */
    private var captionFrom by mutableFloatStateOf(1f)

    /** Opacity of the held title between an interrupted reload and the one replacing it. */
    private var captionRest by mutableFloatStateOf(1f)

    /** How far the new reels had arrived when the running reload took over, so its blend starts from 0. */
    private var blendFrom = 0f

    /** The song whose reels are seated on the deck; only its colour and title are held for the next reload. */
    var seatedKey by mutableStateOf<String?>(null)
        private set
    private var seatedItem by mutableStateOf<MediaItem?>(null)
    private var seatedArtwork by mutableStateOf<String?>(null)

    /** Current reel pairs on screen. With none (the portrait queue covers them) nothing is held back. */
    private var reelsInView by mutableIntStateOf(0)

    fun reelsShown() { reelsInView++ }
    fun reelsHidden() { reelsInView = (reelsInView - 1).coerceAtLeast(0) }
    fun hasVisibleReels(): Boolean = reelsInView > 0

    /** True when the title and colour for [key] have no reload to wait for. */
    private fun settled(key: String): Boolean {
        if (reelsInView <= 0 || seatedItem == null) return true
        if (active && key == activeKey) return false
        return key == seatedKey
    }

    /** Records [item] (keyed [key]) as the one whose reels now sit on the deck. */
    fun seat(key: String, item: MediaItem?, artwork: String?) {
        if (seatedKey != key) seatedKey = key
        if (seatedItem?.mediaId != item?.mediaId) seatedItem = item
        if (seatedArtwork != artwork) seatedArtwork = artwork
        if (!active) captionRest = 1f
    }

    /** True once the running reload shows [key]'s own title; a song that interrupts it has yet to get there. */
    private fun swappedTo(key: String): Boolean = captionSwapped && (activeKey == null || activeKey == key)

    /** True while the title on screen is still the previous song's, not that of the current song [key]. */
    fun captionHeld(key: String, tapeDeck: Boolean): Boolean = tapeDeck && !settled(key) && !swappedTo(key)

    /** The background colour on screen now. */
    internal fun displayedTone(): Color = when {
        active && fromTone != Color.Unspecified && lastTargetTone != Color.Unspecified ->
            lerp(fromTone, lastTargetTone, blend.coerceIn(0f, 1f))
        active && fromTone != Color.Unspecified -> fromTone
        else -> lastTone
    }

    private fun displayedCaption(): Float {
        val t = reloadT
        return when {
            t < 0f -> captionRest
            t < CAPTION_SWAP -> captionFrom * (1f - ReloadBeats(t).out)
            else -> ((t - CAPTION_SWAP) / CAPTION_FADE_IN).coerceIn(0f, 1f)
        }
    }

    /** Starts the reload for [forKey] at [from], above 0 when it carries on one that was interrupted. */
    fun begin(forKey: String? = null, from: Float = 0f): Long {
        val token = ++activeToken
        val currentDisplayed = displayedTone()
        // Carrying on, the title keeps fading as it was; otherwise it leaves from the opacity it has now.
        if (from <= 0f) captionFrom = displayedCaption()
        activeKey = forKey
        reloadT = from
        captionSwapped = false
        blendFrom = if (from <= 0f) 0f else ReloadBeats(from).into.coerceIn(0f, 0.99f)
        if (currentDisplayed != Color.Unspecified) {
            fromTone = currentDisplayed
            lastTone = currentDisplayed
            active = true
            blend = 0f
        }
        return token
    }

    fun update(t: Float, into: Float, token: Long = activeToken) {
        if (token != activeToken) return
        reloadT = t
        if (t >= CAPTION_SWAP && !captionSwapped) captionSwapped = true
        if (active) blend = ((into - blendFrom) / (1f - blendFrom)).coerceIn(0f, 1f)
    }

    /** Stops a reload part way, keeping the colour and title opacity on screen for whatever follows. */
    fun cancel(token: Long) {
        if (token != activeToken) return
        lastTone = displayedTone()
        captionRest = displayedCaption()
        active = false
        activeKey = null
        blend = 1f
        reloadT = -1f
        captionSwapped = false
    }

    fun end(token: Long = activeToken) {
        if (token != activeToken) return
        if (active && lastTargetTone != Color.Unspecified) lastTone = lastTargetTone
        active = false
        activeKey = null
        blend = 1f
        reloadT = -1f
        captionSwapped = false
        captionFrom = 1f
        captionRest = 1f
    }

    /** The song whose title and artist to show for [current]: the seated one until the reload swaps them. */
    fun captionItem(current: MediaItem?, tapeDeck: Boolean): MediaItem? {
        if (!tapeDeck) return current
        val held = seatedItem ?: return current
        val key = current?.mediaId.orEmpty()
        if (settled(key) || swappedTo(key)) return current
        return held
    }

    /** The cover to draw behind the deck for the song [key]: the seated song's until the reload swaps them. */
    fun captionArtwork(current: String?, key: String, tapeDeck: Boolean): String? {
        if (!tapeDeck) return current
        val held = seatedArtwork ?: return current
        if (settled(key) || swappedTo(key)) return current
        return held
    }

    /**
     * Opacity of the line under the title (the lyrics preview), which always belongs to the current
     * song [key]: hidden while the seated song's title is still held, so the two never mismatch.
     */
    fun lineAlpha(key: String, tapeDeck: Boolean): Float =
        if (captionHeld(key, tapeDeck)) 0f else 1f

    /**
     * Opacity of the title for [key] (the current song): the held title fades as the old reels leave,
     * and the new one fades in as the new reels arrive.
     */
    fun captionAlpha(key: String, tapeDeck: Boolean): Float =
        if (!tapeDeck || settled(key)) 1f else displayedCaption()

    /**
     * The colour of the buttons and text for [target], the ink of song [key]: the seated song's is held
     * until the title swaps, when nothing is left on the deck to mismatch.
     */
    fun accent(target: Color, key: String, tapeDeck: Boolean): Color {
        if (captionHeld(key, tapeDeck) && heldAccent != Color.Unspecified) return heldAccent
        heldAccent = target
        return target
    }

    /** Notes [tone], the colour of the current song [key], as what the background is heading for or resting at. */
    internal fun aim(tone: Color, key: String) {
        if (!active || activeKey == null || key == activeKey) lastTargetTone = tone
        if (!active && (settled(key) || lastTone == Color.Unspecified)) lastTone = tone
    }
}

/** Clips the landscape reels to the screen's own edges, so they crop them the way the reference does. */
@Composable
internal fun Modifier.clipLandscapeReels(): Modifier {
    val controlsOnLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    return drawWithContent {
        val bounds = landscapeReelBounds(size, controlsOnLeft)
        clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) { this@drawWithContent.drawContent() }
    }
}

/**
 * An album cover of [radius] on the reel at [center], cut to suit [cover] and moved with its reel by [place].
 * One that fills the reel is printed into it: [ink] deep, and fading into the rim.
 */
@Composable
private fun ReelCoverArt(
    artwork: String?,
    center: Offset,
    radius: Float,
    cover: ReelCover,
    ink: Float,
    modifier: Modifier = Modifier,
    place: GraphicsLayerScope.() -> Unit,
) {
    with(LocalDensity.current) {
        Box(
            Modifier
                .absoluteOffset(x = (center.x - radius).toDp(), y = (center.y - radius).toDp())
                .wrapContentSize(AbsoluteAlignment.TopLeft, unbounded = true)
                .requiredSize((radius * 2f).toDp())
                .then(modifier)
                .graphicsLayer(place)
                .clip(if (cover == ReelCover.WHOLE_REEL) FlangeCoverShape else CircleShape)
                .then(if (cover == ReelCover.CENTER) Modifier else Modifier.printed(ink)),
        ) {
            AsyncImage(
                model = artwork,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * The Tape Deck layout's pair of tape reels, drawn in place of the vinyl record with the same contract:
 * [spin] turns them, [coastOnPause] lets them run down on pause, and [labelPlacement] reports the album-art hub
 * for the player's cover moves. When the song changes while the deck is on screen, the rest of the old tape winds
 * on and runs off, its reels leave, the new ones go on, and their tape is threaded over the rollers.
 */
@Composable
internal fun TapeDeck(
    artwork: String?,
    trackKey: String,
    palette: Color,
    spin: Boolean,
    shown: () -> Float,
    seeking: () -> Boolean,
    modifier: Modifier,
    labelPlacement: ((LayoutCoordinates, () -> Float) -> Unit)? = null,
    coastOnPause: Boolean = false,
    coverAlpha: () -> Float = { 1f },
    maxDiscBottom: Float? = null,
    landscape: Boolean = false,
    look: TapeDeckAppearance = TapeDeckAppearance(),
    wholeReels: Boolean = true,
    levelReels: Boolean = false,
    item: MediaItem? = null,
    activeDeck: Boolean = true,
) {
    val reels = remember(trackKey) { ReelState() }
    val previousArtwork = remember(trackKey) { TapeDeckMemory.artwork }
    val cover = look.cover
    val previousPalette = remember(trackKey) { TapeDeckMemory.palette }
    val previousReels = remember(trackKey) { TapeDeckMemory.reels ?: ReelState() }
    val start = remember(trackKey) { ReloadStart.after(TapeDeckMemory.running, previousReels.progress) }
    // A reload plays only when the song changes while this deck is on screen; a deck that just appeared seats at once.
    val previousKey = remember { mutableStateOf<String?>(null) }
    val isNewSong = remember(trackKey) { previousKey.value != null && previousKey.value != trackKey }
    // 1 while a reload is still to play, running down to 0 as it plays; 0 when the reels are seated.
    val reload = remember(trackKey) { Animatable(if (isNewSong) 1f - start.t else 0f) }
    val spinRate = remember(trackKey) { Animatable(if (spin && reload.value <= 0f) 1f else 0f) }
    // How much of the old song's remaining tape has been wound on, which happens before the reload's beats.
    val windOn = remember(trackKey) { mutableFloatStateOf(start.wound) }
    var reloadedKey by remember { mutableStateOf<String?>(null) }
    val latestSeeking by rememberUpdatedState(seeking)
    val latestShown by rememberUpdatedState(shown)
    val latestArtwork by rememberUpdatedState(artwork)
    val latestPalette by rememberUpdatedState(palette)
    val latestItem by rememberUpdatedState(item)
    val scrubbing by remember { derivedStateOf { latestSeeking() } }
    SideEffect { previousKey.value = trackKey }
    LaunchedEffect(trackKey, activeDeck) {
        if (!activeDeck) {
            // Skipped away from but still mounted: coming straight back is a change of song like any other.
            reloadedKey = null
            reload.snapTo(0f)
            return@LaunchedEffect
        }
        if (!isNewSong) {
            reloadedKey = trackKey
            // Nothing to play, so never leave the reels waiting part way through a reload.
            if (reload.value > 0f) reload.snapTo(0f)
            TapeDeckMemory.seat(latestArtwork, latestPalette, reels)
            TapeDeckReloadBackdrop.seat(trackKey, latestItem, latestArtwork)
            return@LaunchedEffect
        }
        if (reloadedKey != trackKey && reload.value > 0f) {
            reloadedKey = trackKey
            val token = TapeDeckReloadBackdrop.begin(trackKey, start.t)
            var finished = false
            fun record(t: Float) {
                TapeDeckMemory.running = ReloadStart(t, start.windFrom, windOn.floatValue, start.arrival)
            }
            try {
                windOn.floatValue = start.wound
                reload.snapTo(1f - start.t)
                var promoted = false
                // A song change can stall the first frames while the new track loads; start the clock
                // once frames flow again, bounded to at most 6 frames / 180 ms so <20fps devices never hang.
                var last = withFrameNanos { it }
                val settleDeadlineNs = last + 180_000_000L
                var smooth = 0
                var waited = 0
                while (smooth < 2 && waited < 6 && last < settleDeadlineNs) {
                    val now = withFrameNanos { it }
                    smooth = if (now - last < 50_000_000L) smooth + 1 else 0
                    last = now
                    waited++
                }
                // Step the reload frame by frame with a cap on each step, so a stalled frame slows it
                // down rather than skipping a beat (such as the old reels lifting off) entirely.
                var t = start.t
                var previous = withFrameNanos { it }
                val windMs = start.windMillis
                while (windMs > 0f && windOn.floatValue < 1f) {
                    val now = withFrameNanos { it }
                    val stepMs = ((now - previous) / 1_000_000f).coerceIn(0f, MAX_RELOAD_STEP_MS)
                    previous = now
                    windOn.floatValue = (windOn.floatValue + stepMs / windMs).coerceAtMost(1f)
                    record(t)
                }
                if (start.threaded) windOn.floatValue = 1f
                while (t < 1f) {
                    val now = withFrameNanos { it }
                    val stepMs = ((now - previous) / 1_000_000f).coerceIn(0f, MAX_RELOAD_STEP_MS)
                    previous = now
                    t = (t + stepMs / RELOAD_MS).coerceAtMost(1f)
                    reload.snapTo(1f - t)
                    val beats = ReloadBeats(t)
                    TapeDeckReloadBackdrop.update(t, beats.into, token)
                    if (!promoted && t >= CAPTION_SWAP) {
                        // Old reels have left and the new title is now on screen: promote this song
                        // so a rapid skip during the second half of the reload never flashes back.
                        promoted = true
                        reels.progress = latestShown()
                        TapeDeckMemory.hold(latestArtwork, latestPalette, reels)
                        TapeDeckReloadBackdrop.seat(trackKey, latestItem, latestArtwork)
                    }
                    record(t)
                }
                TapeDeckMemory.running = null
                // Seat the new song before the reload ends, so its title shows without a frame of the old one.
                TapeDeckReloadBackdrop.seat(trackKey, latestItem, latestArtwork)
                finished = true
            } finally {
                if (finished) TapeDeckReloadBackdrop.end(token) else TapeDeckReloadBackdrop.cancel(token)
            }
        } else {
            reloadedKey = trackKey
            if (reload.value > 0f) reload.snapTo(0f)
        }
    }
    DisposableEffect(activeDeck) {
        if (activeDeck) TapeDeckReloadBackdrop.reelsShown()
        onDispose { if (activeDeck) TapeDeckReloadBackdrop.reelsHidden() }
    }
    val seated by remember(reload) { derivedStateOf { reload.value <= 0f } }
    if (activeDeck && seated) SideEffect {
        TapeDeckMemory.seat(artwork, palette, reels)
        TapeDeckReloadBackdrop.seat(trackKey, item, artwork)
    }
    LaunchedEffect(spin, coastOnPause, trackKey, seated) {
        when {
            !seated -> spinRate.snapTo(0f)
            spin -> spinRate.animateTo(1f, tween(700, easing = FastOutSlowInEasing))
            coastOnPause -> spinRate.animateTo(0f, tween(900, easing = FastOutSlowInEasing))
            else -> spinRate.snapTo(0f)
        }
    }
    LaunchedEffect(spin, coastOnPause, scrubbing, trackKey) {
        if (!spin && !coastOnPause && !scrubbing) return@LaunchedEffect
        var previousFrame = withInfiniteAnimationFrameNanos { it }
        var previousShown = latestShown()
        while (spin || scrubbing || spinRate.value > 0f) {
            val frame = withInfiniteAnimationFrameNanos { it }
            val seconds = ((frame - previousFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
            previousFrame = frame
            val progress = latestShown()
            val base = REEL_BASE_DEG_PER_SEC * spinRate.value * seconds
            // While seeking by hand the reels follow the finger exactly.
            val scrub = (progress - previousShown) * 360f / REEL_SEEK_PER_TURN
            previousShown = progress
            val supplyTurn = if (scrubbing) scrub else base * reelSpinRatio(reelPackFraction(progress))
            val takeUpTurn = if (scrubbing) scrub else base * reelSpinRatio(reelPackFraction(1f - progress))
            // Both reels turn counter-clockwise going forward, the way the tape is wound.
            reels.supplyAngle = (reels.supplyAngle - supplyTurn) % 360f
            reels.takeUpAngle = (reels.takeUpAngle - takeUpTurn) % 360f
            reels.travel += (if (scrubbing) scrub * 0.7f else base * REEL_FULL_FRACTION) / DEGREES
        }
    }

    val colors = remember(look, palette) { reelColors(look, palette) }
    val oldColors = remember(look, previousPalette) { reelColors(look, previousPalette) }
    val wound = rememberWoundTape(colors)
    val density = LocalDensity.current
    val artAngle = remember(reels) { { reels.supplyAngle } }

    val showOutgoingArt by remember(reload, previousArtwork) {
        derivedStateOf { previousArtwork != null && reload.value > 0f && ReloadBeats(1f - reload.value).oldVisible }
    }

    BoxWithConstraints(modifier, contentAlignment = AbsoluteAlignment.TopLeft) {
        val geometry = with(density) {
            ReelsGeometry(Size(maxWidth.toPx(), maxHeight.toPx()), landscape, maxDiscBottom, wholeReels, levelReels)
        }
        Box(Modifier.fillMaxSize().drawWithCache {
            val g = ReelsGeometry(size, landscape, maxDiscBottom, wholeReels, levelReels)
            val deck = DeckArt(g)
            val supplyArt = ReelArt(g.supply, g.radius, colors, density.density, wound)
            val takeUpArt = ReelArt(g.takeUp, g.radius, colors, density.density, wound)
            val oldSupplyArt = ReelArt(g.supply, g.radius, oldColors, density.density, wound)
            val oldTakeUpArt = ReelArt(g.takeUp, g.radius, oldColors, density.density, wound)
            val oldSupplyAway = oldSupplyAway(g)
            val oldTakeUpAway = oldTakeUpAway(g)
            val supplyAway = newSupplyAway(g)
            val takeUpAway = newTakeUpAway(g)
            onDrawBehind {
                if (g.radius <= 1f) return@onDrawBehind
                val beats = ReloadBeats(1f - reload.value)
                val progress = shown()
                val reloading = reload.value > 0f
                if (activeDeck && !reloading) reels.progress = progress
                // While threading, the tape moves by however much has been drawn off or onto a reel.
                val threadLeft = if (start.threaded) 1f else start.threadLeft(beats)
                val threaded = g.tapeLength * when {
                    !reloading -> 0f
                    beats.into > 0f -> beats.thread - 1f
                    start.threaded -> beats.unthread
                    else -> threadLeft - 1f
                }
                val wind = WindOn(start.windFrom, windOn.floatValue)
                val travel = reels.travel + threaded + if (reloading && beats.into <= 0f) wind.length else 0f
                val tapeInSensor = when {
                    !reloading -> true
                    beats.into > 0f -> beats.thread > g.sensorShare
                    start.threaded -> beats.unthread < g.sensorShare
                    else -> threadLeft > g.sensorShare
                }
                drawDeck(deck, travel, tapeInSensor)
                if (reloading && beats.oldVisible) {
                    // The old song's reels, from how they were last seen: the rest of the tape winds on, then they leave.
                    val shrink = start.scale(beats)
                    val supplyAt = start.place(supplyAway, oldSupplyAway, beats)
                    val takeUpAt = start.place(takeUpAway, oldTakeUpAway, beats)
                    // Each reel is drawn in two halves with the loose tape between them, so the tape is seen
                    // joining the pack inside the reel instead of stopping at its rim.
                    fun supplyMoved(block: DrawScope.() -> Unit) = withTransform({
                        translate(supplyAt.x, supplyAt.y)
                        scale(shrink, shrink, g.supply)
                    }) { block() }
                    fun takeUpMoved(block: DrawScope.() -> Unit) = withTransform({
                        translate(takeUpAt.x, takeUpAt.y)
                        scale(shrink, shrink, g.takeUp)
                    }) { block() }
                    val supplyPack = g.supplyPack(wind.progress) * if (start.threaded) 1f - BARE_REEL * beats.unthread else 1f
                    val takeUpPack = g.takeUpPack(wind.progress) * (1f - BARE_REEL * (1f - threadLeft))
                    val supplyAngle = oldSupplyAngle(g, beats, previousReels, wind, start)
                    val takeUpAngle = oldTakeUpAngle(g, beats, previousReels, wind, start)
                    supplyMoved { drawReelBase(oldSupplyArt, supplyPack, supplyAngle, onto = false) }
                    takeUpMoved { drawReelBase(oldTakeUpArt, takeUpPack, takeUpAngle, onto = true) }
                    drawTape(deck, supplyPack, takeUpPack, if (start.threaded) beats.unthread else 0f, threadLeft, travel, oldColors)
                    supplyMoved { drawReelFront(oldSupplyArt, supplyAngle, blankHub = previousArtwork == null, cover) }
                    takeUpMoved { drawReelFront(oldTakeUpArt, takeUpAngle, blankHub = cover == ReelCover.CENTER || previousArtwork == null, cover) }
                }
                if (!reloading || beats.into > 0f) {
                    // The new pair lands first; its tape is then drawn along the rollers to the take-up reel.
                    val away = if (reloading) 1f - beats.into else 0f
                    val s = 1f + 0.06f * away
                    fun supplyMoved(block: DrawScope.() -> Unit) = withTransform({
                        translate(supplyAway.x * away, supplyAway.y * away)
                        scale(s, s, g.supply)
                    }) { block() }
                    fun takeUpMoved(block: DrawScope.() -> Unit) = withTransform({
                        translate(takeUpAway.x * away, takeUpAway.y * away)
                        scale(s, s, g.takeUp)
                    }) { block() }
                    val supplyAngle = reels.supplyAngle + if (reloading) newSupplyTurn(g, beats, progress) else 0f
                    // Bare until the tape reaches it.
                    val takeUpPack = g.takeUpPack(progress) * if (reloading) 1f - BARE_REEL * (1f - beats.thread) else 1f
                    val takeUpAngle = reels.takeUpAngle + rollDegrees(takeUpAway, g.radius) * away
                    takeUpMoved { drawReelBase(takeUpArt, takeUpPack, takeUpAngle, onto = true) }
                    supplyMoved { drawReelBase(supplyArt, g.supplyPack(progress), supplyAngle, onto = false) }
                    drawTape(deck, g.supplyPack(progress), takeUpPack, 0f, if (reloading) beats.thread else 1f, travel, colors)
                    takeUpMoved { drawReelFront(takeUpArt, takeUpAngle, blankHub = cover == ReelCover.CENTER, cover) }
                    supplyMoved { drawReelFront(supplyArt, supplyAngle, blankHub = false, cover) }
                }
            }
        })
        val coverRadius = geometry.coverRadius(cover)
        if (showOutgoingArt) {
            // The outgoing reels' album art, lifting off with its reels.
            fun GraphicsLayerScope.leave(from: Offset, away: Offset, angle: (ReloadBeats) -> Float) {
                val beats = ReloadBeats(1f - reload.value)
                val at = start.place(from, away, beats)
                translationX = at.x
                translationY = at.y
                scaleX = start.scale(beats)
                scaleY = start.scale(beats)
                rotationZ = angle(beats)
            }
            ReelCoverArt(previousArtwork, geometry.supply, coverRadius, cover, oldColors.coverInk) {
                leave(newSupplyAway(geometry), oldSupplyAway(geometry)) { oldSupplyAngle(geometry, it, previousReels, WindOn(start.windFrom, windOn.floatValue), start) }
            }
            if (cover != ReelCover.CENTER) ReelCoverArt(previousArtwork, geometry.takeUp, coverRadius, cover, oldColors.coverInk) {
                leave(newTakeUpAway(geometry), oldTakeUpAway(geometry)) { oldTakeUpAngle(geometry, it, previousReels, WindOn(start.windFrom, windOn.floatValue), start) }
            }
        }
        fun GraphicsLayerScope.arrive(from: Offset, angle: (ReloadBeats, Float) -> Float) {
            val beats = ReloadBeats(1f - reload.value)
            val seatedNow = reload.value <= 0f
            val away = if (seatedNow) 0f else 1f - beats.into
            translationX = from.x * away
            translationY = from.y * away
            scaleX = 1f + 0.06f * away
            scaleY = 1f + 0.06f * away
            rotationZ = angle(beats, away)
            alpha = if (seatedNow || beats.into > 0f) 1f else 0f
        }
        if (cover != ReelCover.CENTER) ReelCoverArt(artwork, geometry.takeUp, coverRadius, cover, colors.coverInk) {
            arrive(newTakeUpAway(geometry)) { _, away ->
                reels.takeUpAngle + rollDegrees(newTakeUpAway(geometry), geometry.radius) * away
            }
        }
        ReelCoverArt(
            artwork, geometry.supply, coverRadius, cover, colors.coverInk,
            if (labelPlacement == null) Modifier else Modifier.onGloballyPositioned { labelPlacement(it, artAngle) },
        ) {
            arrive(newSupplyAway(geometry)) { beats, _ ->
                reels.supplyAngle + if (reload.value <= 0f) 0f else newSupplyTurn(geometry, beats, shown())
            }
            alpha *= coverAlpha()
        }
        Box(Modifier.fillMaxSize().drawWithCache {
            val g = ReelsGeometry(size, landscape, maxDiscBottom, wholeReels, levelReels)
            val supplyArt = ReelArt(g.supply, g.radius, colors, density.density, wound)
            val takeUpArt = ReelArt(g.takeUp, g.radius, colors, density.density, wound)
            val supplyAway = newSupplyAway(g)
            val takeUpAway = newTakeUpAway(g)
            val oldSupplyArt = ReelArt(g.supply, g.radius, oldColors, density.density, wound)
            val oldTakeUpArt = ReelArt(g.takeUp, g.radius, oldColors, density.density, wound)
            val oldAway = oldSupplyAway(g)
            val oldTakeUpAway = oldTakeUpAway(g)
            onDrawBehind {
                if (g.radius <= 1f) return@onDrawBehind
                val beats = ReloadBeats(1f - reload.value)
                if (reload.value > 0f && beats.oldVisible && previousArtwork != null) {
                    val wind = WindOn(start.windFrom, windOn.floatValue)
                    val shrink = start.scale(beats)
                    val supplyAt = start.place(supplyAway, oldAway, beats)
                    val takeUpAt = start.place(takeUpAway, oldTakeUpAway, beats)
                    withTransform({
                        translate(supplyAt.x, supplyAt.y)
                        scale(shrink, shrink, g.supply)
                    }) { drawHubFittings(oldSupplyArt, oldSupplyAngle(g, beats, previousReels, wind, start), cover) }
                    if (cover != ReelCover.CENTER) withTransform({
                        translate(takeUpAt.x, takeUpAt.y)
                        scale(shrink, shrink, g.takeUp)
                    }) { drawHubFittings(oldTakeUpArt, oldTakeUpAngle(g, beats, previousReels, wind, start), cover) }
                }
                val k = if (reload.value <= 0f) 1f else beats.into
                if (k <= 0f) return@onDrawBehind
                val away = 1f - k
                val s = 1f + 0.06f * away
                withTransform({
                    translate(supplyAway.x * away, supplyAway.y * away)
                    scale(s, s, g.supply)
                }) {
                    val turn = if (reload.value <= 0f) 0f else newSupplyTurn(g, beats, shown())
                    drawHubFittings(supplyArt, reels.supplyAngle + turn, cover)
                }
                if (cover != ReelCover.CENTER) withTransform({
                    translate(takeUpAway.x * away, takeUpAway.y * away)
                    scale(s, s, g.takeUp)
                }) { drawHubFittings(takeUpArt, reels.takeUpAngle + rollDegrees(takeUpAway, g.radius) * away, cover) }
            }
        })
    }
}

/**
 * The Tape Deck layout's stand-in for the tonearm: grab either reel and turn it to wind the tape forward
 * (counter-clockwise, the way the reels play) or back, with the time shown under the album art.
 */
@Composable
internal fun TapeDeckScrubber(
    shown: () -> Float,
    onScrub: ((Float) -> Unit)?,
    onFinish: () -> Unit,
    onCancel: () -> Unit,
    onSeeking: (Boolean) -> Unit,
    reduced: Boolean,
    modifier: Modifier,
    durationMs: Long,
    mountTopInset: Int,
    maxDiscBottom: Float?,
    landscape: Boolean,
    wholeReels: Boolean,
    levelReels: Boolean,
) {
    var seeking by remember { mutableStateOf(false) }
    val scrubState = remember { ReelScrubState() }
    val timeAlpha by animateFloatAsState(
        if (seeking) 1f else 0f,
        animationSpec = if (reduced) snap() else tween(200),
        label = "reelSeekTime",
    )
    val measurer = rememberTextMeasurer()
    val timeStyle = MaterialTheme.typography.labelLarge.copy(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        shadow = Shadow(Color.Black.copy(alpha = 0.7f), blurRadius = 8f),
    )
    val seek = Modifier.pointerInput(onScrub, landscape, maxDiscBottom, wholeReels, levelReels) {
        val bounds = Size(size.width.toFloat(), size.height.toFloat())
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (onScrub == null) return@awaitEachGesture
            val reel = ReelsGeometry(bounds, landscape, maxDiscBottom, wholeReels, levelReels).reelAt(down.position, 0f)
                ?: return@awaitEachGesture
            scrubState.start(reel, down.position, shown())
            seeking = true
            onSeeking(true)
            var moved: Float? = null
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                // Turning a reel: the finger moves tangentially around its centre, letting radial/horizontal
                // swipes pass through unconsumed.
                if (change.positionChanged() && turnsReel(down.position - reel, change.position - change.previousPosition)) {
                    val fraction = scrubState.update(change.position)
                    moved = fraction
                    onScrub(fraction)
                    change.consume()
                }
                if (!change.pressed) break
            }
            seeking = false
            onSeeking(false)
            if (moved == null) onCancel() else onFinish()
        }
    }
    Box(
        modifier
            .then(seek)
            .drawWithCache {
                val g = ReelsGeometry(size, landscape, maxDiscBottom, wholeReels, levelReels)
                onDrawBehind {
                    if (g.radius <= 1f || timeAlpha <= 0.01f || durationMs <= 0L) return@onDrawBehind
                    val label = measurer.measure(formatTime((durationMs * shown().coerceIn(0f, 1f)).toLong()), timeStyle)
                    val pad = Offset(10.dp.toPx(), 4.dp.toPx())
                    val margin = 6.dp.toPx()
                    val minX = pad.x + margin
                    val maxX = (size.width - label.size.width - pad.x - margin).coerceAtLeast(minX)
                    val minY = mountTopInset + pad.y + margin
                    val bottomLimit = (maxDiscBottom?.takeIf { it > 0f } ?: size.height).coerceAtMost(size.height)
                    val maxY = (bottomLimit - label.size.height - pad.y - margin).coerceAtLeast(minY)
                    val raw = g.timeAnchor - Offset(label.size.width / 2f, label.size.height / 2f)
                    val at = Offset(raw.x.coerceIn(minX, maxX), raw.y.coerceIn(minY, maxY))
                    val pill = Size(label.size.width + pad.x * 2f, label.size.height + pad.y * 2f)
                    drawRoundRect(Color.Black.copy(alpha = 0.68f * timeAlpha), at - pad, pill, CornerRadius(pill.height / 2f))
                    drawText(label, Color.White.copy(alpha = timeAlpha), topLeft = at)
                }
            },
    )
}
