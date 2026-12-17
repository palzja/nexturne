package com.nocturne.music.feature.you

import com.nocturne.music.feature.profile.AvatarLetters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeIdentityTest {
    @Test
    fun avatarInitialUsesFirstLetterOrDigitAndHandlesUnicode() {
        assertEquals("A", AvatarLetters.initial("  @alice"))
        assertEquals("7", AvatarLetters.initial("...7 lives"))
        assertEquals("É", AvatarLetters.initial("élan"))
        assertEquals("?", AvatarLetters.initial(" @... "))
    }

    @Test
    fun avatarPaletteAndRequestSizesAreStableAndBounded() {
        assertEquals(0, AvatarLetters.colorIndex("name", 0))
        assertTrue(AvatarLetters.colorIndex("name", 5) in 0 until 5)
        assertEquals(("name".hashCode() and 0x7fffffff) % 5, AvatarLetters.colorIndex("name", 5))
        assertEquals(96, AvatarLetters.requestPx(48))
        assertEquals(192, AvatarLetters.requestPx(97))
        assertEquals(192, AvatarLetters.requestPx(192))
        assertEquals(320, AvatarLetters.requestPx(250))
        assertEquals(512, AvatarLetters.requestPx(640))
    }

    @Test
    fun recapIdentityUsesYouTubeNameAndSecurePhotoOnly() {
        val absent = RecapIdentity.of(null)
        assertNull(absent.name)
        assertNull(absent.photo)

        val identity = RecapIdentity.of(com.nocturne.music.feature.account.YtSession.Data(cookie = "SAPISID=x", name = "  Listener ", avatarUrl = "https://img.example/avatar"))
        assertEquals("Listener", identity.name)
        assertEquals("https://img.example/avatar", identity.photo)

        val insecure = RecapIdentity.of(com.nocturne.music.feature.account.YtSession.Data(cookie = "SAPISID=x", name = "Listener", avatarUrl = "http://img.example/avatar"))
        assertNull(insecure.photo)
    }
}
