package com.nocturne.music.feature.appearance

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import com.nocturne.music.R
import com.nocturne.music.core.feature.SettingsScope
import com.nocturne.music.core.feature.settingsEntries
import com.nocturne.music.feature.library.LibrarySettings
import com.nocturne.music.graph
import com.nocturne.music.ui.icons.AuIcons
import com.nocturne.music.ui.nav.Route
import com.nocturne.music.ui.player.SeekBar
import com.nocturne.music.ui.settings.ActionRow
import com.nocturne.music.ui.settings.AuAlert
import com.nocturne.music.ui.settings.ChoiceRow
import com.nocturne.music.ui.settings.DialogAction
import com.nocturne.music.ui.settings.SettingsRow
import com.nocturne.music.ui.settings.SettingsSection
import com.nocturne.music.ui.settings.SwitchRow
import com.nocturne.music.ui.settings.rowTitleStyle
import com.nocturne.music.ui.theme.Au

/** A scrolling settings page body with room for the mini player and bar at the bottom. */
@Composable
internal fun PageColumn(scope: SettingsScope, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = scope.screen.bottomPadding.calculateBottomPadding() + 16.dp), content = content)
}

/**
 * "Tampilan" (spec settings.md 5.1, regrouped): Tema, Ikon aplikasi, Navigasi, Pemutar, Pemutar mini and the library's
 * automatic playlists. "Tema & Warna" is its own page, opened from the first row.
 */
internal object LookPage {
    val entries =
        settingsEntries {
            group(R.string.look_group_theme) {
                row(R.string.look_page_theme)
                row(R.string.look_color)
                row(R.string.look_display_style)
                row(R.string.look_icon_style)
                row(R.string.look_ios_motion)
                row(R.string.look_density)
            }
            group(R.string.settings_sec_app_icon) {
                row(R.string.look_app_icon)
                row(R.string.look_dynamic_icon_colors, R.string.look_dynamic_icon_colors_desc)
            }
            group(R.string.settings_sec_navigation) {
                row(R.string.look_collapse_bar)
                row(R.string.look_slim_bar)
                row(R.string.look_streak_home)
                row(R.string.library_set_grid_size)
            }
            group(R.string.look_group_player) {
                row(R.string.look_player_background)
                row(R.string.look_now_playing_layout)
                row(R.string.look_vinyl_disc)
                row(R.string.look_hide_thumbnail, R.string.look_hide_thumbnail_desc)
                row(R.string.look_full_cover)
                row(R.string.look_crop_art, R.string.look_crop_art_desc)
                row(R.string.look_button_colors)
                row(R.string.look_slider_style)
                row(R.string.look_swipe_song)
                row(R.string.canvas_spotify)
            }
            group(R.string.look_group_mini) {
                row(R.string.look_mini_background)
            }
        }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun Content(scope: SettingsScope) {
        val context = LocalContext.current
        val prefs = context.graph.prefs
        val style by prefs.state(LookPrefs.Style)
        val launcher by prefs.state(LookPrefs.LauncherIcon)
        val slider by prefs.state(LookPrefs.Slider)
        val density by prefs.state(LookPrefs.Density)
        var iconDialog by remember { mutableStateOf(false) }
        var sliderDialog by remember { mutableStateOf(false) }
        var densityDialog by remember { mutableStateOf(false) }
        var openThemeAfterCustom by remember { mutableStateOf(false) }
        val glass = style == DisplayStyle.GLASS

        PageColumn(scope) {
            SettingsSection(R.string.look_group_theme) {
                ActionRow(R.string.look_page_theme, icon = AuIcons.Contrast) { scope.screen.open(Route.Settings("look_theme")) }
                ChoiceRow(
                    prefs, LookPrefs.Color, R.string.look_color, ColorMode.entries,
                    { stringResource(when (it) { ColorMode.NEUTRAL -> R.string.look_color_neutral; ColorMode.COVER -> R.string.look_color_cover; ColorMode.CUSTOM -> R.string.look_color_custom }) },
                    icon = AuIcons.Palette,
                    onPicked = {
                        prefs.put(LookPrefs.Color, it)
                        // "Kustom" without an own colour yet opens Tema & Warna once the dialog has closed
                        if (it == ColorMode.CUSTOM && prefs.now(LookPrefs.CustomColor) == 0) openThemeAfterCustom = true
                    },
                )
                if (openThemeAfterCustom) {
                    LaunchedEffect(Unit) {
                        kotlinx.coroutines.delay(150)
                        openThemeAfterCustom = false
                        scope.screen.open(Route.Settings("look_theme"))
                    }
                }
                ChoiceRow(
                    prefs, LookPrefs.Style, R.string.look_display_style, listOf(DisplayStyle.FLAT, DisplayStyle.GLASS),
                    { stringResource(if (it == DisplayStyle.GLASS) R.string.look_style_glass else R.string.look_style_flat) },
                    icon = AuIcons.Layers,
                    // switching to Kaca also picks the iOS icons (the owner's choice); they can be changed again below
                    onPicked = { picked ->
                        if (picked == DisplayStyle.GLASS && style != DisplayStyle.GLASS) prefs.put(LookPrefs.Icons, IconStyle.IOS)
                        prefs.put(LookPrefs.Style, picked)
                    },
                )
                ChoiceRow(prefs, LookPrefs.Icons, R.string.look_icon_style, listOf(IconStyle.LINE, IconStyle.IOS, IconStyle.ROUND), {
                    stringResource(when (it) { IconStyle.LINE -> R.string.look_icons_line; IconStyle.IOS -> R.string.look_icons_ios; IconStyle.ROUND -> R.string.look_icons_round })
                }, icon = AuIcons.Grid)
                SwitchRow(prefs, LookPrefs.IosMotion, R.string.look_ios_motion, icon = AuIcons.GraphicEq)
                // the glass blur, the glass lens and the refresh rate are switches of the performance mode (Performa)
                com.nocturne.music.feature.performance.PerfLinkRow { scope.screen.open(Route.Settings("performance")) }
                SettingsRow(stringResource(R.string.look_density), icon = AuIcons.Scale, onClick = { densityDialog = true }, value = stringResource(densityLabel(density)))
            }
            SettingsSection(R.string.settings_sec_app_icon) {
                SettingsRow(stringResource(R.string.look_app_icon), icon = AuIcons.Apps, onClick = { iconDialog = true }, value = stringResource(LauncherIcons.labelOf(launcher)))
                SwitchRow(prefs, LookPrefs.DynamicIconColors, R.string.look_dynamic_icon_colors, R.string.look_dynamic_icon_colors_desc, icon = AuIcons.Palette)
            }
            SettingsSection(R.string.settings_sec_navigation) {
                if (glass) SwitchRow(prefs, LookPrefs.CollapseNavBar, R.string.look_collapse_bar, icon = AuIcons.NavBar)
                SwitchRow(prefs, LookPrefs.SlimBar, R.string.look_slim_bar, icon = AuIcons.NavBar)
                SwitchRow(prefs, LookPrefs.StreakOnHome, R.string.look_streak_home, icon = AuIcons.Flame)
                LibrarySettings.GridRow(prefs)
            }
            SettingsSection(R.string.look_group_player) {
                ChoiceRow(
                    prefs, NowPlayingPrefs.Layout, R.string.look_now_playing_layout, NowPlayingLayout.entries,
                    { stringResource(
                        when (it) {
                            NowPlayingLayout.VINYL -> R.string.look_layout_vinyl
                            NowPlayingLayout.POSTER -> R.string.look_layout_poster
                            NowPlayingLayout.TAPE_DECK -> R.string.look_layout_tape_deck
                            else -> R.string.look_layout_default
                        },
                    ) },
                    icon = AuIcons.Album,
                )
                ChoiceRow(
                    prefs, NowPlayingPrefs.Disc, R.string.look_vinyl_disc, VinylDisc.entries,
                    { stringResource(if (it == VinylDisc.PICTURE) R.string.look_disc_picture else R.string.look_disc_label) },
                    icon = AuIcons.Album,
                )
                val layoutNow by prefs.state(NowPlayingPrefs.Layout)
                if (layoutNow == NowPlayingLayout.TAPE_DECK) {
                    val reelColorMode by prefs.state(NowPlayingPrefs.TapeDeckColorMode)
                    val reelColor by prefs.state(NowPlayingPrefs.TapeDeckCustomColor)
                    ChoiceRow(
                        prefs, NowPlayingPrefs.TapeDeckFinish, R.string.look_tape_finish, ReelFinish.entries,
                        { stringResource(tapeFinishLabel(it)) },
                        icon = AuIcons.Album,
                    )
                    ChoiceRow(
                        prefs, NowPlayingPrefs.TapeDeckColorMode, R.string.look_tape_color_mode, ReelColorMode.entries,
                        { stringResource(tapeColorModeLabel(it)) },
                        icon = AuIcons.Palette,
                    )
                    if (reelColorMode == ReelColorMode.CUSTOM) {
                        FlowRow(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TAPE_REEL_SWATCHES.forEach { swatch ->
                                Box(
                                    Modifier.size(32.dp).clip(CircleShape).background(Color(swatch))
                                        .border(if (swatch == reelColor) 2.dp else 1.dp, if (swatch == reelColor) Au.colors.text else Au.colors.line, CircleShape)
                                        .clickable { prefs.put(NowPlayingPrefs.TapeDeckCustomColor, swatch) },
                                )
                            }
                        }
                    }
                    ChoiceRow(
                        prefs, NowPlayingPrefs.TapeDeckTapeColour, R.string.look_tape_color, TapeColour.entries,
                        { stringResource(if (it == TapeColour.BLACK) R.string.look_tape_color_black else R.string.look_tape_color_brown) },
                        icon = AuIcons.Palette,
                    )
                    ChoiceRow(
                        prefs, NowPlayingPrefs.TapeDeckCover, R.string.look_tape_cover, ReelCover.entries,
                        { stringResource(tapeCoverLabel(it)) },
                        icon = AuIcons.Album,
                    )
                    SwitchRow(prefs, NowPlayingPrefs.TapeDeckWholeReels, R.string.look_tape_whole_reels, icon = AuIcons.Album)
                    SwitchRow(prefs, NowPlayingPrefs.TapeDeckReelsLevel, R.string.look_tape_reels_level, icon = AuIcons.Equalizer)
                }
                ChoiceRow(prefs, LookPrefs.PlayerBg, R.string.look_player_background, PlayerBackground.entries.filter { it != PlayerBackground.BLUR || Build.VERSION.SDK_INT >= 31 }, {
                    stringResource(when (it) { PlayerBackground.THEME -> R.string.look_bg_theme; PlayerBackground.GRADIENT -> R.string.look_bg_gradient; PlayerBackground.BLUR -> R.string.look_bg_blur; PlayerBackground.MESH -> R.string.look_bg_mesh })
                }, icon = AuIcons.Gradient)
                SwitchRow(prefs, LookPrefs.HideThumbnail, R.string.look_hide_thumbnail, R.string.look_hide_thumbnail_desc, icon = AuIcons.HideImage)
                SwitchRow(prefs, LookPrefs.FullScreenCover, R.string.look_full_cover, icon = AuIcons.Fullscreen)
                SwitchRow(prefs, LookPrefs.CropArt, R.string.look_crop_art, R.string.look_crop_art_desc, icon = AuIcons.Crop)
                SwitchRow(prefs, LookPrefs.SquircleCovers, R.string.look_squircle_covers, R.string.look_squircle_covers_desc, icon = AuIcons.Crop)
                ChoiceRow(prefs, LookPrefs.ButtonColors, R.string.look_button_colors, PlayerButtonColors.entries, {
                    stringResource(when (it) { PlayerButtonColors.DEFAULT -> R.string.look_buttons_default; PlayerButtonColors.PRIMARY -> R.string.look_buttons_primary; PlayerButtonColors.TERTIARY -> R.string.look_buttons_tertiary })
                }, icon = AuIcons.Palette)
                SettingsRow(stringResource(R.string.look_slider_style), icon = AuIcons.Equalizer, onClick = { sliderDialog = true }, value = stringResource(sliderLabel(slider)))
                SwitchRow(prefs, LookPrefs.SwipeSong, R.string.look_swipe_song, icon = AuIcons.Swipe)
                com.nocturne.music.feature.canvas.AnimatedCoverRows(prefs, null)
            }
            SettingsSection(R.string.look_group_mini) {
                ChoiceRow(
                    prefs, LookPrefs.MiniBackground, R.string.look_mini_background,
                    MiniPlayerBackground.entries.filter { it != MiniPlayerBackground.BLUR || Build.VERSION.SDK_INT >= 31 },
                    {
                        stringResource(
                            when (it) {
                                MiniPlayerBackground.THEME -> R.string.look_bg_theme
                                MiniPlayerBackground.TRANSPARENT -> R.string.look_bg_transparent
                                MiniPlayerBackground.BLUR -> R.string.look_bg_blur
                                MiniPlayerBackground.GRADIENT -> R.string.look_bg_gradient
                                MiniPlayerBackground.BLACK -> R.string.look_bg_black
                            },
                        )
                    },
                    icon = AuIcons.Gradient,
                    valueAsSubtitle = true,
                )
            }
            Spacer(Modifier.height(12.dp))
        }
        if (iconDialog) LauncherIconDialog { iconDialog = false }
        if (sliderDialog) SliderStyleDialog { sliderDialog = false }
        if (densityDialog) DensityDialog { densityDialog = false }
    }

    fun sliderLabel(s: SliderStyle): Int =
        when (s) {
            SliderStyle.DEFAULT -> R.string.look_slider_default
            SliderStyle.WAVY -> R.string.look_slider_wavy
            SliderStyle.SLIM -> R.string.look_slider_slim
            SliderStyle.SQUIGGLY -> R.string.look_slider_squiggly
            SliderStyle.IOS -> R.string.look_slider_ios
        }

    fun densityLabel(d: UiDensity): Int =
        when (d) {
            UiDensity.LARGE -> R.string.look_density_large
            UiDensity.SLIGHTLY_LARGE -> R.string.look_density_slightly_large
            UiDensity.NATIVE -> R.string.look_density_native
            UiDensity.SLIGHTLY_COMPACT -> R.string.look_density_slightly_compact
            UiDensity.COMPACT -> R.string.look_density_compact
            UiDensity.VERY_COMPACT -> R.string.look_density_very_compact
            UiDensity.ULTRA_COMPACT -> R.string.look_density_ultra_compact
        }
}

/**
 * "Gaya ikon aplikasi": a 4-column grid of the launcher icons, each with a 1 dp grey outline (3 dp ink when marked) and
 * its name (bold when marked); a tap only marks, OK applies.
 */
@Composable
private fun LauncherIconDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val current by prefs.state(LookPrefs.LauncherIcon)
    val dynamic by prefs.state(LookPrefs.DynamicIconColors)
    var picked by remember(current) { mutableStateOf(current) }
    val c = Au.colors
    AuAlert(
        stringResource(R.string.look_app_icon),
        null,
        listOf(
            DialogAction(stringResource(R.string.look_cancel)) {},
            DialogAction(stringResource(R.string.look_ok), main = true) {
                if (picked != current) {
                    prefs.put(LookPrefs.LauncherIcon, picked)
                    LauncherIcons.apply(context, picked, dynamic)
                }
            },
        ),
        onDismiss,
    ) {
        LazyVerticalGrid(GridCells.Fixed(4), modifier = Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(LauncherIcons.all, key = { it.id }) { icon ->
                val bitmap = remember(icon.id) {
                    runCatching { ResourcesCompat.getDrawable(context.resources, icon.mipmap, context.theme)?.toBitmap(144, 144)?.asImageBitmap() }.getOrNull()
                }
                val marked = picked == icon.id
                Column(Modifier.clickable { picked = icon.id }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp))
                            .border(if (marked) 3.dp else 1.dp, if (marked) c.text else c.line, RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bitmap != null) androidx.compose.foundation.Image(bitmap, null, modifier = Modifier.fillMaxSize().padding(4.dp).clip(RoundedCornerShape(13.dp)))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(icon.label),
                        style = Au.type.caption.copy(fontSize = 11.sp, fontWeight = if (marked) FontWeight.Bold else FontWeight.Normal),
                        color = c.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.look_app_icon_note), style = Au.type.small.copy(fontWeight = FontWeight.Normal), color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

/** "Gaya slider pemutar": no title, a grid of square previews (2 x 2 and the iOS one) of square previews with a label under each; a tap saves; "Batal". */
@Composable
private fun SliderStyleDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val current by prefs.state(LookPrefs.Slider)
    val c = Au.colors
    val glass = Au.look.glass
    AuAlert(null, null, listOf(DialogAction(stringResource(R.string.look_cancel)) {}), onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(listOf(SliderStyle.DEFAULT to 0.35f, SliderStyle.WAVY to 0.5f), listOf(SliderStyle.SLIM to 0.65f, SliderStyle.SQUIGGLY to 0.5f), listOf(SliderStyle.IOS to 0.45f)).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { (s, at) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp))
                                    .border(1.dp, if (s == current) c.text else c.line, RoundedCornerShape(16.dp))
                                    .clickable {
                                        prefs.put(LookPrefs.Slider, s)
                                        onDismiss()
                                    }
                                    .padding(12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                SeekBar(progress = { at }, playing = true, style = s, glass = glass, active = c.text, rest = c.text.copy(alpha = 0.25f), enabled = false, height = 28.dp)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(LookPage.sliderLabel(s)), style = Au.type.caption, color = c.text)
                        }
                    }
                    // the fifth style ("iOS") sits alone in the last row, as wide as the others
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** "Skala tampilan": no title, a plain list (the current one in the primary colour); a tap saves; "Batal". */
@Composable
private fun DensityDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.graph.prefs
    val current by prefs.state(LookPrefs.Density)
    val c = Au.colors
    AuAlert(null, null, listOf(DialogAction(stringResource(R.string.look_cancel)) {}), onDismiss) {
        UiDensity.entries.forEach { d ->
            Text(
                stringResource(LookPage.densityLabel(d)),
                style = rowTitleStyle().copy(fontWeight = if (d == current) FontWeight.Bold else FontWeight.Normal),
                color = if (d == current) c.accent else c.text,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                    prefs.put(LookPrefs.Density, d)
                    onDismiss()
                }.padding(vertical = 12.dp),
            )
        }
    }
}

private fun tapeFinishLabel(f: ReelFinish): Int = when (f) {
    ReelFinish.ALUMINUM -> R.string.look_tape_finish_aluminum
    ReelFinish.BLACK -> R.string.look_tape_finish_black
    ReelFinish.GOLD -> R.string.look_tape_finish_gold
    ReelFinish.CHROME -> R.string.look_tape_finish_chrome
    ReelFinish.SMOKED -> R.string.look_tape_finish_smoked
}

private fun tapeColorModeLabel(m: ReelColorMode): Int = when (m) {
    ReelColorMode.NATURAL -> R.string.look_tape_color_natural
    ReelColorMode.ALBUM -> R.string.look_tape_color_album
    ReelColorMode.CUSTOM -> R.string.look_tape_color_custom
}

private fun tapeCoverLabel(c: ReelCover): Int = when (c) {
    ReelCover.CENTER -> R.string.look_tape_cover_center
    ReelCover.WHOLE_REEL -> R.string.look_tape_cover_whole
    ReelCover.FULL -> R.string.look_tape_cover_full
}

/** The reel colours offered in custom mode, the same set as ReChord's tape appearance editor. */
private val TAPE_REEL_SWATCHES =
    listOf(0xFFC53C54, 0xFFD39433, 0xFF278170, 0xFF33668D, 0xFF704D99, 0xFFE3D8BE, 0xFF14161A).map { it.toInt() }