package com.nocturne.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.music.R
import com.nocturne.music.graph
import com.nocturne.music.playback.VideoFinder
import com.nocturne.music.playback.VideoQualityPrefs
import com.nocturne.music.ui.theme.Au
import com.nocturne.music.ui.theme.AuActionSheet
import com.nocturne.music.ui.theme.SheetAction

/** The Audio | Video pill's own width (see [VideoPill]): the chip lives past its end, never on it. */
private val PillWidth = 168.dp

/** The chip's height and the line it shares with the pill's capsule: 36 dp inside the pill's 48 dp box, 6 dp up. */
private val ChipHeight = 36.dp
private val ChipBottom = 6.dp
private val ChipEnd = 12.dp

/** The room the chip needs at the end of the pill's row; under it nothing is drawn rather than half a label. */
private val ChipRoom = 60.dp

/**
 * The picture's quality in video mode (FEATURES 14.9): a small text capsule at the end of the row the Audio | Video pill
 * sits on, saying the height that is really on screen ("1080p"), or "Otomatis" while no frame has told us yet. A tap
 * opens [VideoQualitySheet].
 *
 * It never covers the pill — it is drawn past the pill's 168 dp and not at all when the row has no room for it (a card
 * on a narrow phone) — and it takes no space from the picture: it is an overlay on the letterbox band the pill already
 * keeps free, not part of the layout. [playing] is the decoded height (0 while unknown) and [row] is the width the pill
 * is centred in, so the two can be placed on the same line.
 */
@Composable
internal fun VideoQualityControl(
    mediaId: String,
    playing: Int,
    row: Dp,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if ((row - PillWidth) / 2 - ChipEnd < ChipRoom) return
    val context = LocalContext.current
    val graph = context.graph
    val cap by graph.prefs.state(VideoQualityPrefs.Cap)
    val missing = VideoFinder.unavailable[mediaId].orEmpty()
    var open by remember { mutableStateOf(false) }
    val shown = if (playing > 0) playing else cap
    val text = if (shown > 0) "${shown}p" else stringResource(R.string.core_video_quality_auto)
    val label = stringResource(R.string.core_video_quality_open)
    val shape = RoundedCornerShape(50)
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier
            .padding(end = ChipEnd, bottom = ChipBottom)
            .height(ChipHeight)
            .widthIn(min = 48.dp)
            .clip(shape)
            .background(Color.Black.copy(alpha = 0.38f))
            .border(0.8.dp, Color.White.copy(alpha = 0.22f), shape)
            .clickable(interactions, indication = null, role = Role.Button, onClickLabel = label) { open = true }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = Au.type.chip.copy(fontSize = 11.sp, letterSpacing = 0.4.sp),
            color = Color.White.copy(alpha = 0.85f),
            maxLines = 1,
        )
    }
    if (open) {
        // the pill's row changes with the network and the data saver, not per frame: read once while the list is open
        val autoCap = remember { VideoFinder.maxHeight(context, graph) }
        VideoQualitySheet(
            cap = cap,
            autoCap = autoCap,
            missing = missing,
            onPick = onPick,
            onDismiss = { open = false },
        )
    }
}

/**
 * What the picture is held to: Automatic, or one of [VideoQualityPrefs.HEIGHTS]. Automatic is what the player did before
 * the list existed — [VideoFinder.maxHeight], this phone's memory, the network and the data saver — and its row says the
 * height that comes out of it.
 *
 * A height the playing video did not give is greyed out with its reason: it is shown as unavailable instead of being
 * picked and quietly answered lower. A height above the tallest answer is not greyed, because nothing has asked for it
 * yet; picking it asks, and if the video has nothing there the row turns unavailable and the player says so.
 *
 * The choice is the app's, not this song's: it holds for the next video too, where that video has the height. Drawn on
 * the app's own action sheet, as every other list of choices is.
 */
@Composable
internal fun VideoQualitySheet(
    cap: Int,
    autoCap: Int,
    missing: Set<Int>,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val actions = ArrayList<SheetAction>(VideoQualityPrefs.HEIGHTS.size + 1)
    actions +=
        SheetAction(
            label = stringResource(R.string.core_video_quality_auto),
            selected = VideoQualityPrefs.isAuto(cap),
            description = stringResource(R.string.core_video_quality_auto_desc, autoCap),
            onClick = { onPick(0) },
        )
    VideoQualityPrefs.HEIGHTS.forEach { h ->
        val lost = h in missing
        actions +=
            SheetAction(
                label = "${h}p",
                selected = cap == h,
                enabled = !lost,
                description = if (lost) stringResource(R.string.core_video_quality_unavailable) else null,
                onClick = { onPick(h) },
            )
    }
    AuActionSheet(title = stringResource(R.string.core_video_quality), actions = actions, onDismiss = onDismiss)
}
