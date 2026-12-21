package com.nocturne.music.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * The full-screen player's glyphs, ported from the ReChord sources rather than redrawn. Path data is unchanged in
 * every vector; only the paint moves to `SolidColor(Color.Black)` so an `Icon` can tint it.
 *
 * Where each glyph comes from:
 *
 * - `sharedUi/src/jvmSharedMain/kotlin/com/music/bitchord/ui/icons/BitChordIcons.kt`: [Shuffle], [Repeat],
 *   [LyricsQuote], [QueueList], [Heart], [HeartFill]. Those are 24 unit stroke drawings, so their own stroke widths
 *   (2.2 for the transport-adjacent rows, 2 for the list and bubble) are kept with round caps and joins.
 * - `sharedUi/src/commonMain/composeResources/drawable/ic_player_play.xml`, `ic_player_pause.xml`,
 *   `ic_player_next.xml`, `ic_player_previous.xml`: [Play], [Pause], [Next], [Previous]. Filled solids on their own
 *   960 unit viewport, kept at 960 so the coordinates stay the ones they were drawn with.
 * - `sharedUi/src/commonMain/composeResources/drawable/ic_output_buds.xml`: [Bluetooth]. That is the glyph
 *   `PlayerControls` puts in the output pill for a Bluetooth device, an SF Symbols airpods port on a 42.89 unit
 *   viewport with its own offset group.
 * - AndroidX Material Icons Rounded, the set ReChord also draws through `Icons.Rounded.*`: [RepeatOne], [ShareUp],
 *   [SleepMoon], [EqualizerBars], [VolumeLow], [VolumeHigh], [Cast], [MoreDots], [Stop]. ReChord carries no path data
 *   for the SF Symbols it reaches through `SfIcons`, so the replacements are the Material glyphs as shipped; the
 *   transparent viewport box some of those SVGs open with is left out, since it would paint a black square.
 */
internal object PlayerSkinIcons {
    private fun icon(name: String, viewport: Float = 24f, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, viewport, viewport).apply(block).build()

    private fun ImageVector.Builder.line(width: Float = 1.9f, pathBuilder: PathBuilder.() -> Unit) =
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = pathBuilder,
        )

    private fun ImageVector.Builder.fill(pathBuilder: PathBuilder.() -> Unit) = path(fill = SolidColor(Color.Black), pathBuilder = pathBuilder)

    /** A filled glyph kept as the source path string, so no coordinate is retyped on the way over. */
    private fun ImageVector.Builder.solid(pathData: String) = addPath(pathData = addPathNodes(pathData), fill = SolidColor(Color.Black))

    // ---- Transport, from the ic_player_* drawables ----

    val Play =
        icon("player_play", viewport = 960f) {
            solid(
                "M406.6,242.0 L699.6,433.1 A56,56 0 0 1 699.6,526.9 L406.6,718.0 " +
                    "A56,56 0 0 1 320.0,671.0 L320.0,289.0 A56,56 0 0 1 406.6,242.0 Z",
            )
        }

    val Pause =
        icon("player_pause", viewport = 960f) {
            solid(
                "M325,240 L405,240 A40,40 0 0 1 445,280 L445,680 A40,40 0 0 1 405,720 " +
                    "L325,720 A40,40 0 0 1 285,680 L285,280 A40,40 0 0 1 325,240 Z " +
                    "M555,240 L635,240 A40,40 0 0 1 675,280 L675,680 A40,40 0 0 1 635,720 " +
                    "L555,720 A40,40 0 0 1 515,680 L515,280 A40,40 0 0 1 555,240 Z",
            )
        }

    val Next =
        icon("player_next", viewport = 960f) {
            solid(
                "M144.5,207.9 L462.0,434.4 A56,56 0 0 1 462.0,525.6 L144.5,752.1 " +
                    "A56,56 0 0 1 55.9,706.5 L55.9,253.5 A56,56 0 0 1 144.5,207.9 Z " +
                    "M563.7,207.9 L881.3,434.4 A56,56 0 0 1 881.3,525.6 L563.7,752.1 " +
                    "A56,56 0 0 1 475.2,706.5 L475.2,253.5 A56,56 0 0 1 563.7,207.9 Z",
            )
        }

    val Previous =
        icon("player_previous", viewport = 960f) {
            solid(
                "M814.2,207.9 L496.7,434.4 A56,56 0 0 0 496.7,525.6 L814.2,752.1 " +
                    "A56,56 0 0 0 902.7,706.5 L902.7,253.5 A56,56 0 0 0 814.2,207.9 Z " +
                    "M398.3,207.9 L80.7,434.4 A56,56 0 0 0 80.7,525.6 L398.3,752.1 " +
                    "A56,56 0 0 0 486.8,706.5 L486.8,253.5 A56,56 0 0 0 398.3,207.9 Z",
            )
        }

    // ---- Queue modes and the two bottom row glyphs, from BitChordIcons ----

    val Shuffle =
        icon("player_shuffle") {
            line(width = 2.2f) {
                // Strand that crosses downwards, with its arrow head
                moveTo(3.4f, 7.4f)
                lineTo(7f, 7.4f)
                lineTo(16.6f, 16.6f)
                lineTo(20.6f, 16.6f)
                moveTo(18.1f, 14.1f)
                lineTo(20.6f, 16.6f)
                lineTo(18.1f, 19.1f)
                // Strand that crosses upwards, broken around the intersection
                moveTo(3.4f, 16.6f)
                lineTo(7f, 16.6f)
                lineTo(9.8f, 13.9f)
                moveTo(13.9f, 10.1f)
                lineTo(16.6f, 7.4f)
                lineTo(20.6f, 7.4f)
                moveTo(18.1f, 4.9f)
                lineTo(20.6f, 7.4f)
                lineTo(18.1f, 9.9f)
            }
        }

    val Repeat =
        icon("player_repeat") {
            line(width = 2.2f) {
                moveTo(8.6f, 7.6f)
                lineTo(15.4f, 7.6f)
                arcToRelative(4.4f, 4.4f, 0f, false, true, 0f, 8.8f)
                lineTo(8.6f, 16.4f)
                arcToRelative(4.4f, 4.4f, 0f, false, true, 0f, -8.8f)
                close()
                // Direction of travel: right along the top, left along the bottom.
                moveTo(13.5f, 5.7f)
                lineTo(15.4f, 7.6f)
                lineTo(13.5f, 9.5f)
                moveTo(10.5f, 14.5f)
                lineTo(8.6f, 16.4f)
                lineTo(10.5f, 18.3f)
            }
        }

    /**
     * Material Rounded `repeat_one`. ReChord has no repeat-one path: it draws [Repeat] and sets a "1" label beside it,
     * so the closest glyph of the same family is this one.
     */
    val RepeatOne =
        icon("player_repeat_one") {
            solid(
                "M7 7h10v1.79c0 .45.54.67.85.35l2.79-2.79c.2-.2.2-.51 0-.71l-2.79-2.79c-.31-.31-.85-.09-.85.36V5H6c-.55 0-1 .45-1 1v4c0 .55.45 1 1 1s1-.45 1-1V7z" +
                    "m10 10H7v-1.79c0-.45-.54-.67-.85-.35l-2.79 2.79c-.2.2-.2.51 0 .71l2.79 2.79c.31.31.85.09.85-.36V19h11c.55 0 1-.45 1-1v-4c0-.55-.45-1-1-1s-1 .45-1 1v3z" +
                    "m-4-2.75V9.81c0-.45-.36-.81-.81-.81-.13 0-.25.03-.36.09l-1.49.74c-.21.1-.34.32-.34.55 0 .34.28.62.62.62h.88v3.25c0 .41.34.75.75.75s.75-.34.75-.75z",
            )
        }

    val LyricsQuote =
        icon("player_lyrics_quote") {
            line(width = 2f) {
                moveTo(6f, 3.5f)
                lineTo(18f, 3.5f)
                quadTo(21f, 3.5f, 21f, 6.5f)
                lineTo(21f, 15f)
                quadTo(21f, 18f, 18f, 18f)
                lineTo(10f, 18f)
                lineTo(6f, 21f)
                lineTo(6f, 18f)
                quadTo(3f, 18f, 3f, 15f)
                lineTo(3f, 6.5f)
                quadTo(3f, 3.5f, 6f, 3.5f)
                close()
            }
            fill {
                for (x in listOf(7.6f, 12.8f)) {
                    moveTo(x, 8f)
                    lineTo(x + 3f, 8f)
                    lineTo(x + 3f, 11.1f)
                    quadTo(x + 3f, 13.2f, x + 0.5f, 13.7f)
                    lineTo(x + 0.5f, 12.3f)
                    quadTo(x + 1.7f, 12f, x + 1.7f, 11f)
                    lineTo(x, 11f)
                    close()
                }
            }
        }

    val QueueList =
        icon("player_queue_list") {
            line(width = 2f) {
                for (y in listOf(6f, 12f, 18f)) {
                    moveTo(8f, y)
                    lineTo(21f, y)
                }
            }
            fill {
                for (y in listOf(6f, 12f, 18f)) {
                    moveTo(4.35f, y)
                    arcToRelative(1.25f, 1.25f, 0f, true, true, -2.5f, 0f)
                    arcToRelative(1.25f, 1.25f, 0f, true, true, 2.5f, 0f)
                    close()
                }
            }
        }

    // ---- Like control, from BitChordIcons.Heart and .HeartFilled ----

    val Heart: ImageVector = heart("player_heart", filled = false)

    val HeartFill: ImageVector = heart("player_heart_fill", filled = true)

    private fun heart(name: String, filled: Boolean): ImageVector =
        icon(name) {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                fill = if (filled) SolidColor(Color.Black) else null,
            ) {
                // Two lobes meeting at the top notch, falling to a single point.
                moveTo(12f, 20f)
                curveTo(12f, 20f, 3.2f, 14.6f, 3.2f, 8.9f)
                arcToRelative(4.5f, 4.5f, 0f, false, true, 8.8f, -1.5f)
                arcToRelative(4.5f, 4.5f, 0f, false, true, 8.8f, 1.5f)
                curveTo(20.8f, 14.6f, 12f, 20f, 12f, 20f)
                close()
            }
        }

    // ---- Output and volume, from ic_output_buds and Material Rounded ----

    /**
     * The Bluetooth device glyph: ReChord's output pill draws `ic_output_buds` for a paired set of earphones, an SF
     * Symbols airpods port. Three filled parts inside the drawable's own offset group, unchanged.
     */
    val Bluetooth =
        icon("player_bluetooth", viewport = 42.89f) {
            addGroup(translationX = 3.22f, translationY = 9.29f)
            solid(
                "M12.6367 22.0122C12.6367 22.7154 12.1875 23.0962 11.4453 23.0962L10.459 23.0962" +
                    "C9.7168 23.0962 9.25781 22.7154 9.25781 22.0122L9.25781 14.3491C10.6901 14.2393 11.749 13.9978 12.6367 13.6655Z" +
                    "M26.8359 14.3491L26.8359 22.0122C26.8359 22.7154 26.377 23.0962 25.6348 23.0962L24.6484 23.0962" +
                    "C23.9062 23.0962 23.457 22.7154 23.457 22.0122L23.457 13.6655C24.3448 13.9978 25.4036 14.2393 26.8359 14.3491Z",
            )
            solid(
                "M17.168 6.12355C17.168 8.85793 15.5273 10.8111 13.4082 11.9829C12.5075 12.4801 11.527 12.855 9.98236 13.0443" +
                    "C10.2255 12.4658 10.3613 11.7979 10.3613 11.0454C10.3613 8.54269 8.31913 6.03995 5.50116 5.597" +
                    "C5.73334 5.13479 5.97932 4.7512 6.15234 4.53176C7.68555 2.26613 10.0977 1.18215 12.2656 1.21144" +
                    "C15.0098 1.24074 17.168 3.05715 17.168 6.12355Z" +
                    "M29.9414 4.53176C30.1144 4.7512 30.3604 5.13479 30.5926 5.597C27.7746 6.03996 25.7324 8.54269 25.7324 11.0454" +
                    "C25.7324 11.7979 25.8682 12.4658 26.1114 13.0443C24.5667 12.855 23.5863 12.4801 22.6855 11.9829" +
                    "C20.5664 10.8111 18.9258 8.85793 18.9258 6.12355C18.9258 3.05715 21.084 1.24074 23.8281 1.21144" +
                    "C25.9961 1.18215 28.4082 2.26613 29.9414 4.53176Z" +
                    "M13.8477 4.00441L12.0605 5.50832C11.8164 5.7134 11.7871 6.06496 11.9824 6.29934" +
                    "C12.1875 6.55324 12.5488 6.57277 12.7734 6.37746L14.5898 4.87355C14.834 4.66848 14.8438 4.31691 14.6387 4.08254" +
                    "C14.4531 3.82863 14.0918 3.79934 13.8477 4.00441Z" +
                    "M21.4551 4.08254C21.25 4.31691 21.2598 4.66848 21.5039 4.87355L23.3203 6.37746" +
                    "C23.5449 6.57277 23.9062 6.55324 24.1113 6.29934C24.3066 6.06496 24.2773 5.7134 24.0332 5.50832" +
                    "L22.2461 4.00441C22.002 3.79934 21.6406 3.82863 21.4551 4.08254Z",
            )
            solid(
                "M5.63477 14.5904C7.57812 14.5904 9.19922 13.3794 9.19922 11.0454C9.19922 8.89699 7.20703 6.68996 4.59961 6.68996" +
                    "C2.45117 6.68996 1.16211 8.36965 1.16211 10.1861C1.16211 12.8032 3.38867 14.5904 5.63477 14.5904Z" +
                    "M5.03906 12.7837C4.6875 13.0864 4.0918 12.7739 3.36914 11.895C2.65625 11.0357 2.46094 10.4204 2.80273 10.1177" +
                    "C3.16406 9.81496 3.75 10.1177 4.47266 10.9966C5.17578 11.8853 5.38086 12.4907 5.03906 12.7837Z" +
                    "M30.459 14.5904C32.7051 14.5904 34.9316 12.8032 34.9316 10.1861C34.9316 8.36965 33.6426 6.68996 31.4941 6.68996" +
                    "C28.8867 6.68996 26.8945 8.89699 26.8945 11.0454C26.8945 13.3794 28.5156 14.5904 30.459 14.5904Z" +
                    "M31.0547 12.7837C30.7129 12.4907 30.918 11.8853 31.6211 10.9966C32.3438 10.1177 32.9297 9.81496 33.291 10.1177" +
                    "C33.6328 10.4204 33.4375 11.0357 32.7246 11.895C32.0117 12.7739 31.4062 13.0864 31.0547 12.7837Z",
            )
            clearGroup()
        }

    /** Material Rounded `volume_down`, the glyph ReChord uses through `Icons.AutoMirrored.Rounded.VolumeDown`. */
    val VolumeLow =
        icon("player_volume_low") {
            solid(
                "M18.5 12c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02z" +
                    "M5 10v4c0 .55.45 1 1 1h3l3.29 3.29c.63.63 1.71.18 1.71-.71V6.41c0-.89-1.08-1.34-1.71-.71L9 9H6c-.55 0-1 .45-1 1z",
            )
        }

    /** Material Rounded `volume_up`, the glyph ReChord uses through `Icons.AutoMirrored.Rounded.VolumeUp`. */
    val VolumeHigh =
        icon("player_volume_high") {
            solid(
                "M3 10v4c0 .55.45 1 1 1h3l3.29 3.29c.63.63 1.71.18 1.71-.71V6.41c0-.89-1.08-1.34-1.71-.71L7 9H4c-.55 0-1 .45-1 1z" +
                    "m13.5 2c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02z" +
                    "M14 4.45v.2c0 .38.25.71.6.85C17.18 6.53 19 9.06 19 12s-1.82 5.47-4.4 6.5c-.36.14-.6.47-.6.85v.2" +
                    "c0 .63.63 1.07 1.21.85C18.6 19.11 21 15.84 21 12s-2.4-7.11-5.79-8.4c-.58-.23-1.21.22-1.21.85z",
            )
        }

    /** Material Rounded `cast`, the glyph ReChord uses through `Icons.Rounded.Cast`. */
    val Cast =
        icon("player_cast") {
            solid(
                "M21 3H3c-1.1 0-2 .9-2 2v2c0 .55.45 1 1 1s1-.45 1-1V6c0-.55.45-1 1-1h16c.55 0 1 .45 1 1v12c0 .55-.45 1-1 1h-5" +
                    "c-.55 0-1 .45-1 1s.45 1 1 1h6c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z" +
                    "M2.14 14.09c-.6-.1-1.14.39-1.14 1 0 .49.36.9.85.98 2.08.36 3.72 2 4.08 4.08.08.49.49.85.98.85" +
                    ".61 0 1.09-.54 1-1.14-.48-2.96-2.82-5.29-5.77-5.77z" +
                    "M1 18v3h3c0-1.66-1.34-3-3-3z" +
                    "m1.1-7.95c-.59-.05-1.1.41-1.1 1 0 .51.38.94.88.99 4.27.41 7.67 3.81 8.08 8.08.05.5.48.87.99.87" +
                    ".6 0 1.06-.52 1-1.11-.53-5.19-4.66-9.31-9.85-9.83z",
            )
        }

    /** Material Rounded `more_vert`, the glyph ReChord uses through `Icons.Rounded.MoreVert`. */
    val MoreDots =
        icon("player_more_dots") {
            solid(
                "M12 8c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2z" +
                    "m0 2c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z" +
                    "m0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z",
            )
        }

    // ---- Material Rounded stand-ins for glyphs ReChord only has behind a library ----

    /**
     * Material Rounded `ios_share`. ReChord's Share is SF Symbols square.and.arrow.up, which it reaches through
     * `SfIcons.Share`; that vector lives in the Jetpack_SF_Symbols artifact, so there is no path data in the repo to
     * port, and this is the same square-and-arrow-up shape in the Material Rounded family.
     */
    val ShareUp =
        icon("player_share_up") {
            solid(
                "M18,8h-2c-0.55,0-1,0.45-1,1v0c0,0.55,0.45,1,1,1h2v11H6V10h2c0.55,0,1-0.45,1-1v0c0-0.55-0.45-1-1-1H6" +
                    "c-1.1,0-2,0.9-2,2v11c0,1.1,0.9,2,2,2h12c1.1,0,2-0.9,2-2V10C20,8.9,19.1,8,18,8z",
            )
            solid(
                "M12,16L12,16c0.55,0,1-0.45,1-1V5h1.79c0.45,0,0.67-0.54,0.35-0.85l-2.79-2.79c-0.2-0.2-0.51-0.2-0.71,0L8.85,4.15" +
                    "C8.54,4.46,8.76,5,9.21,5H11v10C11,15.55,11.45,16,12,16z",
            )
        }

    /** Material Rounded `bedtime`, standing in for ReChord's `SfIcons.SleepTimer` (SF Symbols moon.zzz). */
    val SleepMoon =
        icon("player_sleep_moon") {
            solid(
                "M11.65 3.46c.27-.71-.36-1.45-1.12-1.34-5.52.8-9.47 6.07-8.34 11.88.78 4.02 4.09 7.21 8.14 7.87" +
                    "3.74.61 7.16-.87 9.32-3.44.48-.57.19-1.48-.55-1.62-6.02-1.15-9.68-7.54-7.45-13.35z",
            )
        }

    /** Material Rounded `graphic_eq`, standing in for ReChord's `SfIcons.GraphicEq` (SF Symbols waveform). */
    val EqualizerBars =
        icon("player_equalizer_bars") {
            solid(
                "M8 18c.55 0 1-.45 1-1V7c0-.55-.45-1-1-1s-1 .45-1 1v10c0 .55.45 1 1 1z" +
                    "m4 4c.55 0 1-.45 1-1V3c0-.55-.45-1-1-1s-1 .45-1 1v18c0 .55.45 1 1 1z" +
                    "m-8-8c.55 0 1-.45 1-1v-2c0-.55-.45-1-1-1s-1 .45-1 1v2c0 .55.45 1 1 1z" +
                    "m12 4c.55 0 1-.45 1-1V7c0-.55-.45-1-1-1s-1 .45-1 1v10c0 .55.45 1 1 1z" +
                    "m3-7v2c0 .55.45 1 1 1s1-.45 1-1v-2c0-.55-.45-1-1-1s-1 .45-1 1z",
            )
        }

    /** Material Rounded `stop`: ReChord has no stop glyph at all, not even behind `SfIcons`. */
    val Stop =
        icon("player_stop") {
            solid("M8 6h8c1.1 0 2 .9 2 2v8c0 1.1-.9 2-2 2H8c-1.1 0-2-.9-2-2V8c0-1.1.9-2 2-2z")
        }
}
