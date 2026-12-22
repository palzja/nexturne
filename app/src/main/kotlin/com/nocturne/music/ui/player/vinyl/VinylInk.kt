/*
 * How a staged skin inks its type. ReChord measures the artwork and moves the accent towards white on a dark cover and
 * towards black on a pale one; painting the raw accent on a pale cover was unreadable (screenshot 20.35, pale green on
 * pale green). The theme's own light/dark decides which way its veil went, so it decides the direction here too.
 */
package com.nocturne.music.ui.player.vinyl

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.nocturne.music.ui.player.PlayerInk

/** The ink of a staged skin: hue from the cover, contrast from the theme. */
internal fun stagedInk(accent: Color, darkTheme: Boolean): PlayerInk {
    val ink = if (darkTheme) lerp(accent, Color.White, 0.55f) else lerp(accent, Color.Black, 0.62f)
    return PlayerInk(
        ink = ink,
        sub = ink.copy(alpha = 0.72f),
        rest = ink.copy(alpha = 0.28f),
        button = ink,
        onButton = if (darkTheme) Color.Black else Color.White,
    )
}

/** The glyph of a staged pill. */
internal fun pillInk(accent: Color, darkTheme: Boolean): Color = stagedInk(accent, darkTheme).ink

/** The fill behind a staged pill: the same ink, low. */
internal fun capsuleInk(accent: Color, darkTheme: Boolean): Color =
    stagedInk(accent, darkTheme).ink.copy(alpha = if (darkTheme) 0.16f else 0.12f)
