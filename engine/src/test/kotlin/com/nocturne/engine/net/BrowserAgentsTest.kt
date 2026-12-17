package com.nocturne.engine.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Browser profiles work without app startup, signing keys or a private backend. */
class BrowserAgentsTest {
    @Test
    fun `browser profiles are available without initialization`() {
        assertTrue(BrowserAgents.chrome140.startsWith("Mozilla/5.0"))
        assertTrue(BrowserAgents.chrome140.contains("Chrome/140.0.0.0"))
        assertTrue(BrowserAgents.chrome142.contains("Chrome/142.0.0.0"))
        assertEquals(BrowserAgents.chrome140, Clients.WEB_MUSIC.userAgent)
        assertEquals(BrowserAgents.chrome140, Clients.WEB.userAgent)
    }

    @Test
    fun `unknown profile names are unavailable`() {
        assertNull(BrowserAgents.of("unknown"))
        assertEquals("Mozilla/5.0", BrowserAgents.GENERIC)
    }

    @Test
    fun `native clients retain their own agents`() {
        assertTrue(Clients.IOS_PRODUCER.userAgent.startsWith("com.google.ios.youtubeproducer/"))
        assertTrue(Clients.VISION_OS.userAgent.contains("Macintosh"))
    }
}
