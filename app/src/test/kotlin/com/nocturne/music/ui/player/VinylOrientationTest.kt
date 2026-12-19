package com.nocturne.music.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Pure policy and source contracts; Android recreation and vendor rotation restrictions still need a device. */
class VinylOrientationTest {
    private fun source(): String {
        val relative = "src/main/kotlin/com/nocturne/music/ui/player/VinylOrientation.kt"
        return listOf(File(relative), File("app/$relative")).first { it.isFile }.readText()
    }

    @Test
    fun untouchedPlayerDoesNotOwnOrientation() {
        val policy = VinylOrientationPolicy()
        assertNull(policy.originalOrientation)
        assertNull(policy.manualLandscape)
    }

    @Test
    fun portraitTogglesToLandscapeAndBackWithoutReplacingTheOriginalRequest() {
        val landscape = VinylOrientationPolicy().toggled(currentRequest = -1, currentlyLandscape = false)
        assertEquals(-1, landscape.originalOrientation)
        assertEquals(true, landscape.manualLandscape)
        val portrait = landscape.toggled(currentRequest = 6, currentlyLandscape = true)
        assertEquals(-1, portrait.originalOrientation)
        assertEquals(false, portrait.manualLandscape)
    }

    @Test
    fun naturalLandscapeCanBeManuallyReturnedToPortrait() {
        val policy = VinylOrientationPolicy().toggled(currentRequest = 4, currentlyLandscape = true)
        assertEquals(4, policy.originalOrientation)
        assertEquals(false, policy.manualLandscape)
    }

    @Test
    fun rapidTapsToggleThePendingTargetInsteadOfTheOldConfiguration() {
        val once = VinylOrientationPolicy().toggled(currentRequest = -1, currentlyLandscape = false)
        val twice = once.toggled(currentRequest = 6, currentlyLandscape = false)
        val threeTimes = twice.toggled(currentRequest = 1, currentlyLandscape = false)
        assertEquals(false, twice.manualLandscape)
        assertEquals(true, threeTimes.manualLandscape)
        assertEquals(-1, threeTimes.originalOrientation)
    }

    @Test
    fun restoredSnapshotDoesNotCaptureTheForcedRequestAsTheOriginal() {
        val saved = VinylOrientationPolicy().toggled(currentRequest = 2, currentlyLandscape = false)
        val restored = VinylOrientationPolicy(saved.originalOrientation, saved.manualLandscape)
        val returned = restored.toggled(currentRequest = 6, currentlyLandscape = true)
        assertEquals(2, returned.originalOrientation)
        assertEquals(false, returned.manualLandscape)
    }

    @Test
    fun everyOriginalAndroidOrientationIncludingZeroIsPreservedUntilCleanup() {
        for (original in -1..14) {
            var policy = VinylOrientationPolicy()
            repeat(6) { tap ->
                policy = policy.toggled(currentRequest = if (tap == 0) original else 6, currentlyLandscape = false)
                assertEquals("original request $original at tap $tap", original, policy.originalOrientation)
            }
            // Returning to portrait still owns the temporary request; only cleanup releases ownership.
            assertEquals(false, policy.manualLandscape)
        }
    }

    @Test
    fun bothOriginalAndTargetAreSaveableAcrossActivityRecreation() {
        val text = source()
        assertTrue(text.contains("rememberSaveable(stateSaver = VinylOrientationSaver)"))
        val saver = text.substringAfter("private val VinylOrientationSaver").substringBefore("internal class")
        assertTrue(saver.contains("it.originalOrientation"))
        assertTrue(saver.contains("it.manualLandscape"))
        assertTrue(saver.contains("originalOrientation = it[0]"))
        assertTrue(saver.contains("manualLandscape = when (it[1])"))
        val effect = text.substringAfter("DisposableEffect(activity)").substringBefore("SideEffect")
        assertTrue(effect.contains("if (activity?.isChangingConfigurations != true) cleanup()"))
    }

    @Test
    fun closingOrSwitchingLayoutsRestoresThePreviousRequestBeforeTheNextRecreation() {
        val text = source()
        val cleanup = text.substringAfter("val cleanup: () -> Unit = {").substringBefore("DisposableEffect")
        assertTrue(cleanup.contains("val original = policy.originalOrientation"))
        assertTrue(cleanup.indexOf("policy = VinylOrientationPolicy()") < cleanup.indexOf("requestVinylOrientation(original)"))
        assertTrue(cleanup.contains("if (original != null)"))
        assertTrue(text.contains("if (!enabled || activity == null) {\n            cleanup()"))
        assertTrue(text.contains("fun cleanup() = onCleanup()"))
    }

    @Test
    fun toggleIsUnavailableWithoutAnActivityAndRequestsTheSpecifiedAndroidModesOnUiThread() {
        val text = source()
        assertTrue(text.contains("if (enabled && activity != null)"))
        assertTrue(text.contains("SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT"))
        assertTrue(text.contains("if (isFinishing || isDestroyed) return false"))
        assertTrue(text.contains("if (requestedOrientation != orientation) requestedOrientation = orientation"))
        assertFalse(text.contains("Dispatchers"))
        assertFalse(text.contains("launch("))
    }

    @Test
    fun aFailedRequestRollsBackAndSavingTheTargetPrecedesRequestingRotation() {
        val toggle = source().substringAfter("val toggle: (() -> Unit)? = if").substringBefore("return VinylOrientationState")
        assertTrue(toggle.indexOf("policy = next") < toggle.indexOf("activity.requestVinylOrientation"))
        assertTrue(toggle.contains("if (!activity.requestVinylOrientation(next.manualLandscape!!.orientationRequest())) policy = before"))
        assertTrue(source().contains("return runCatching {"))
    }
}
