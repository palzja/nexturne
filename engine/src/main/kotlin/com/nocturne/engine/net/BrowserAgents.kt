package com.nocturne.engine.net

/**
 * The browser-like user agents the engine sends (YouTube's web clients, Spotify and Apple Music pages, the lyrics
 * services that refuse unknown clients).
 *
 * These are ordinary web browser strings: they say nothing about this app and nothing about the user, so they are kept
 * here as plain constants.
 */
object BrowserAgents {
    /** What is sent when a caller asks for a name this object does not know. */
    const val GENERIC = "Mozilla/5.0"

    /** Desktop Chrome 140 on Windows (YouTube's web clients, the lyrics services). */
    const val CHROME_140 = "ua.chrome140"

    /** Desktop Chrome 142 on Windows (the Spotify and Apple Music pages). */
    const val CHROME_142 = "ua.chrome142"

    /** The names the engine asks for. */
    val NAMES: List<String> = listOf(CHROME_140, CHROME_142)

    private val desktopChrome140 =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    private val desktopChrome142 =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36"

    /** Looks a name up; null = not available. */
    fun of(name: String): String? = when (name) {
        CHROME_140 -> desktopChrome140
        CHROME_142 -> desktopChrome142
        else -> null
    }

    val chrome140: String get() = of(CHROME_140) ?: GENERIC

    val chrome142: String get() = of(CHROME_142) ?: GENERIC
}
