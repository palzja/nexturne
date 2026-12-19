package com.nocturne.music.ui.player

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.annotation.MainThread
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.nocturne.music.ui.findActivity

/** An untouched player does not own orientation; the first manual toggle captures the previous request. */
internal data class VinylOrientationPolicy(
    val originalOrientation: Int? = null,
    val manualLandscape: Boolean? = null,
) {
    fun toggled(currentRequest: Int, currentlyLandscape: Boolean): VinylOrientationPolicy =
        copy(
            originalOrientation = originalOrientation ?: currentRequest,
            // Use the pending target for rapid taps, even before Android finishes rotating.
            manualLandscape = !(manualLandscape ?: currentlyLandscape),
        )
}

private val VinylOrientationSaver = listSaver<VinylOrientationPolicy, Int>(
    save = {
        listOf(
            it.originalOrientation ?: Int.MIN_VALUE,
            when (it.manualLandscape) { null -> -1; false -> 0; true -> 1 },
        )
    },
    restore = {
        VinylOrientationPolicy(
            originalOrientation = it[0].takeUnless { value -> value == Int.MIN_VALUE },
            manualLandscape = when (it[1]) { 0 -> false; 1 -> true; else -> null },
        )
    },
)

internal class VinylOrientationState(
    /** UI-thread action; null when Vinyl is not visible or the context has no Activity (for example, a preview). */
    val toggle: (() -> Unit)?,
    private val onCleanup: () -> Unit,
) {
    /** Call before a collapse/navigation action if the host will remove the player immediately. */
    @MainThread
    fun cleanup() = onCleanup()
}

/**
 * Call unconditionally from FullPlayer, outside its layout branches. [enabled] must be false when the player is
 * hidden/collapsed, the thumbnail is hidden, or another layout is selected. This is temporary UI state, not a pref.
 * Saved state keeps the original request across Activity recreation; the old Activity must not undo that rotation.
 */
@Composable
internal fun rememberVinylOrientation(enabled: Boolean): VinylOrientationState {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var policy by rememberSaveable(stateSaver = VinylOrientationSaver) { mutableStateOf(VinylOrientationPolicy()) }

    val cleanup: () -> Unit = {
        val original = policy.originalOrientation
        // Clear before requesting restoration: that request can itself recreate the Activity.
        policy = VinylOrientationPolicy()
        if (original != null) activity?.requestVinylOrientation(original)
    }

    DisposableEffect(activity) {
        onDispose {
            // The new composition restores the saved target. Restoring here would cancel the user's toggle.
            if (activity?.isChangingConfigurations != true) cleanup()
        }
    }

    SideEffect {
        if (!enabled || activity == null) {
            cleanup()
        } else {
            // Reapply the target to the new Activity, without recapturing its already-forced request as the original.
            policy.manualLandscape?.let { target ->
                if (!activity.requestVinylOrientation(target.orientationRequest())) cleanup()
            }
        }
    }

    val toggle: (() -> Unit)? = if (enabled && activity != null) {
        {
            val before = policy
            val next = before.toggled(activity.requestedOrientation, landscape)
            // Persist before requesting rotation so Android saves both the target and the original request.
            policy = next
            if (!activity.requestVinylOrientation(next.manualLandscape!!.orientationRequest())) policy = before
        }
    } else {
        null
    }
    return VinylOrientationState(toggle, cleanup)
}

private fun Boolean.orientationRequest(): Int =
    if (this) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

@MainThread
private fun Activity.requestVinylOrientation(orientation: Int): Boolean {
    if (isFinishing || isDestroyed) return false
    return runCatching {
        if (requestedOrientation != orientation) requestedOrientation = orientation
    }.isSuccess
}
