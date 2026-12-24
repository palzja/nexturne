package com.nocturne.music.playback.jiosaavn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JioSaavnTest {
    private fun song(
        id: String,
        title: String,
        artist: String,
        duration: String,
        explicit: Boolean = false,
    ) = RawSong(
        id = id,
        title = title,
        explicitContent = if (explicit) "1" else "0",
        moreInfo = RawMoreInfo(duration = duration, artistMap = RawArtistMap(listOf(RawArtist(artist)))),
    )

    @Test
    fun the320RenditionIsOnlyClaimedWhenTheCatalogueHasIt() {
        val url = "https://aac.saavncdn.com/123/abc_96.mp4?x=1"
        assertEquals("https://aac.saavncdn.com/123/abc_320.mp4?x=1" to 320, JioSaavn.selectBestStream(url, supports320 = true))
        // no 320 rendition: the URL is left alone and reports what it really is
        assertEquals(url to 96, JioSaavn.selectBestStream(url, supports320 = false))
        // an unrecognised URL is not relabelled
        assertEquals("https://example.com/abc.mp4" to null, JioSaavn.selectBestStream("https://example.com/abc.mp4", supports320 = true))
        assertNull(JioSaavn.selectBestStream("", supports320 = true))
    }

    @Test
    fun theClosestUncensoredRowWins() {
        val rows =
            listOf(
                song("a", "Ghost", "Justin Bieber", "154"),
                song("b", "Ghost (Live)", "Justin Bieber", "160"),
                song("c", "Ghost", "Justin Bieber", "153", explicit = true),
                song("d", "Ghost", "Someone Else", "153"),
            )
        // the live take is out on its version word, the other artist out on the artist check
        assertEquals("c", JioSaavn.bestMatch(rows, "Ghost", listOf("Justin Bieber"), 153)?.id)
    }

    @Test
    fun aSongWithNothingCloseIsNotMatched() {
        val rows = listOf(song("a", "Ghost", "Justin Bieber", "240"))
        assertNull(JioSaavn.bestMatch(rows, "Ghost", listOf("Justin Bieber"), 153))
        assertNull(JioSaavn.bestMatch(rows, "Ghost", listOf("Someone Else"), 240))
    }
}
