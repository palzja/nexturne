package com.nocturne.music.playback

import com.nocturne.engine.model.ArtistRef
import com.nocturne.engine.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Matching a song to its other cut (audio <-> music video) without YouTube Music's official pairing, which signed-out
 * accounts never get: the second hand reports of "Versi video tidak ditemukan" came from a four second length window.
 */
class VersionMatchTest {
    private fun song(
        id: String = "song",
        title: String = "22",
        artist: String = "Taylor Swift",
        artistId: String? = "UCqECaJ8Gagnn7YCbPEzWH6g",
        length: Int? = 232,
        video: Boolean = false,
    ) = Track(
        videoId = id,
        title = title,
        artists = listOf(ArtistRef(artist, artistId)),
        durationSec = length,
        isVideo = video,
    )

    @Test
    fun aMusicVideoAFewSecondsLongerIsTheSameSong() {
        // the official video of "22" runs 4:03 against the song's 3:52
        val diff = VersionMatch.lengthDiff(song(), song(id = "video", length = 243, video = true))
        assertEquals(11, diff)
        assertEquals(0L, VersionMatch.leadMs(diff!!))
    }

    @Test
    fun aLongerMusicVideoIsTakenWithItsIntro() {
        val diff = VersionMatch.lengthDiff(song(), song(id = "video", length = 256, video = true))
        assertEquals(24, diff)
        assertEquals(24_000L, VersionMatch.leadMs(diff!!))
    }

    @Test
    fun theWindowIsTheOneTheVideoFinderUses() {
        // 45 s longer is the limit, 46 s is not
        assertTrue(VersionMatch.lengthDiff(song(), song(length = 277, video = true)) == 45)
        assertNull(VersionMatch.lengthDiff(song(), song(length = 278, video = true)))
        // a video may not be much shorter than the song it pairs with
        assertTrue(VersionMatch.lengthDiff(song(), song(length = 217, video = true)) == -15)
        assertNull(VersionMatch.lengthDiff(song(), song(length = 216, video = true)))
    }

    @Test
    fun swappingBackFromAVideoUsesTheSameWindowMirrored() {
        // video 4:03 -> audio 3:52 is 11 s shorter and still the same song
        val diff = VersionMatch.lengthDiff(song(length = 243, video = true), song(length = 232))
        assertEquals(-11, diff)
        assertEquals(0L, VersionMatch.leadMs(diff!!))
        // video 4:12 -> audio 3:52: the audio cut is 20 s shorter, the video's intro is skipped
        assertEquals(-20_000L, VersionMatch.leadMs(VersionMatch.lengthDiff(song(length = 252, video = true), song())!!))
        // a much shorter candidate is refused in this direction too
        assertNull(VersionMatch.lengthDiff(song(length = 300, video = true), song(length = 232)))
    }

    @Test
    fun aCandidateWithoutALengthCannotBePlaced() {
        assertNull(VersionMatch.lengthDiff(song(), song(length = null, video = true)))
        assertNull(VersionMatch.lengthDiff(song(length = null), song(length = 243, video = true)))
    }

    @Test
    fun theSameRecordingIsStillRequired() {
        assertTrue(VersionMatch.sameRecording(song(), song(id = "video", length = 243, video = true)))
        // another song by the same artist
        assertFalse(VersionMatch.sameRecording(song(), song(id = "video", title = "Blank Space", length = 243, video = true)))
        // a live take is a different recording
        assertFalse(VersionMatch.sameRecording(song(), song(id = "video", title = "22 (Live)", length = 243, video = true)))
        // another artist covering it
        assertFalse(VersionMatch.sameRecording(song(), song(id = "video", artist = "Alex Goot", artistId = null, length = 243, video = true)))
    }
}
