/*
 * The staged skin's backdrop: the playing cover, pre-blurred once (the same CPU blur the Default player's background
 * uses), centre-cropped and scaled 1.35x, under a veil built from the cover's own colour. Not a flat tint: the picture
 * has to be readable as the cover.
 */
package com.nocturne.music.ui.player.vinyl

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import com.nocturne.music.ui.player.rememberBlurredCover
import com.nocturne.music.ui.theme.Au

@Composable
internal fun VinylBackdrop(artwork: String?, accent: Color, modifier: Modifier = Modifier) {
    val c = Au.colors
    val blurred = rememberBlurredCover(artwork)
    Box(modifier.background(c.background)) {
        if (blurred != null) {
            Crossfade(blurred, animationSpec = tween(600), label = "vinylBg") { bmp ->
                Image(
                    bmp,
                    null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.35f; scaleY = 1.35f },
                )
            }
        }
        // the veil: black enough that the white type and the pills read, keeping the cover's hue visible
        val veil =
            if (c.dark) listOf(Color.Black.copy(alpha = 0.46f), Color.Black.copy(alpha = 0.74f))
            else listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.78f))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(veil)))
        // the cover colour, low, so the disc and the deck sit on the song's own tone
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.14f), Color.Transparent))))
    }
}
