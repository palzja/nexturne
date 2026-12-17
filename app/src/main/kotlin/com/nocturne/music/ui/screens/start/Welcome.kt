package com.nocturne.music.ui.screens.start

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.music.R
import com.nocturne.music.core.feature.ScreenScope
import com.nocturne.music.ui.components.NocturneMark
import com.nocturne.music.ui.components.drawNocturneMark
import com.nocturne.music.ui.nav.Route
import com.nocturne.music.ui.screens.common.YtScreens
import com.nocturne.music.ui.theme.Au
import com.nocturne.music.ui.theme.pressScale
import kotlinx.coroutines.launch

/** The welcome overlay: sign in to YouTube Music directly, or skip. */
@Composable
internal fun Welcome(scope: ScreenScope, onDone: () -> Unit) {
    val c = Au.colors
    val shown = remember { Animatable(0f) }
    val co = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(300)) }
    fun close(then: () -> Unit) {
        if (closing) return
        closing = true
        co.launch {
            shown.animateTo(0f, tween(350))
            then()
        }
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.background(c.background).clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Intro(
            onSkip = { close(onDone) },
            onYoutube = { close { onDone(); scope.open(Route.Feature(YtScreens.SIGN_IN)) } },
        )
    }
}
/** The 56 dp primary pill and the quiet secondary one of the welcome. */
@Composable
private fun PrimaryPill(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    val c = Au.colors
    val press = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().height(56.dp).pressScale(press).clip(RoundedCornerShape(50)).background(c.accent)
            .clickable(press, null, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = c.onAccent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = Au.type.body.copy(fontWeight = FontWeight.SemiBold), color = c.onAccent, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The first screen (beta 40): the live mark building itself over 1.5 s and then moving gently (3.2 s loop), one
 * headline rising in under it ("Dengar sepuasnya."), and at the bottom the YouTube Music sign-in button and the quiet
 * "Lewati". No feature list, no explaining line, no footnote (owner, 29 Nov 2026: too much text read as made-up).
 */
@Composable
private fun Intro(onSkip: () -> Unit, onYoutube: () -> Unit) {
    val c = Au.colors
    val rise = remember { Animatable(0f) }
    val wave = rememberInfiniteTransition(label = "wave").animateFloat(0f, 1f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "phase")
    LaunchedEffect(Unit) { rise.animateTo(1f, tween(1500, easing = FastOutSlowInEasing)) }
    // the headline rises in after the mark has drawn itself
    val words = remember { Animatable(0f) }
    LaunchedEffect(Unit) { words.animateTo(1f, tween(600, delayMillis = 700, easing = FastOutSlowInEasing)) }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // the mark and one line, nothing else (owner, 29 Nov 2026: less text, nothing that reads made-up)
        Spacer(Modifier.weight(1f))
        val look = remember(c.dark) { NocturneMark.forPage(c.dark) }
        val levels = remember { FloatArray(3) }
        androidx.compose.foundation.Canvas(Modifier.size(112.dp)) {
            // the ring draws in over the first 60 %, the tick grows over the last 70 %, then it breathes (80-100 %)
            val r = rise.value
            val grown = ((r - 0.3f) / 0.7f).coerceIn(0f, 1f)
            NocturneMark.levels(wave.value, 0.8f, levels)
            levels[0] = grown * (1f - grown + grown * levels[0])
            drawNocturneMark(look, arc = (r / 0.6f).coerceIn(0f, 1f), bars = levels)
        }
        Spacer(Modifier.height(36.dp))
        Text(
            stringResource(R.string.start_welcome_headline),
            fontSize = 34.sp,
            lineHeight = 40.sp,
            fontWeight = FontWeight.Bold,
            color = c.text,
            textAlign = TextAlign.Center,
            modifier = Modifier.graphicsLayer { alpha = words.value; translationY = (1f - words.value) * 24.dp.toPx() },
        )
        Spacer(Modifier.weight(1.3f))
        PrimaryPill(stringResource(R.string.start_welcome_sign_in), icon = Icons.AutoMirrored.Rounded.Login, onClick = onYoutube)
        Spacer(Modifier.height(8.dp))
        QuietButton(stringResource(R.string.start_welcome_skip), onClick = onSkip)
        Spacer(Modifier.height(12.dp))
    }
}

/** The quiet text action under a main button ("Lewati"): no fill, the page's text colour, 52 dp to tap. */
@Composable
private fun QuietButton(text: String, onClick: () -> Unit) {
    val c = Au.colors
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxWidth().height(52.dp).pressScale(press).clip(RoundedCornerShape(50)).clickable(press, null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Au.type.body.copy(fontWeight = FontWeight.SemiBold), color = c.text, maxLines = 1) }
}
