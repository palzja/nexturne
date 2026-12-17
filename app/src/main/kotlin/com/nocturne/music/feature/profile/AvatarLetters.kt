package com.nocturne.music.feature.profile

/** The letter and the colour of a person without a photo (pure, tested). */
internal object AvatarLetters {
    /** The first letter or digit of [name], upper case; "?" when it has none. */
    fun initial(name: String): String {
        val t = name.trim().removePrefix("@")
        var i = 0
        while (i < t.length) {
            val cp = t.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) return String(Character.toChars(cp)).uppercase(java.util.Locale.ROOT)
            i += Character.charCount(cp)
        }
        return "?"
    }

    /** The palette index of [seed] among [count] colours: the same person gets the same colour everywhere. */
    fun colorIndex(seed: String, count: Int): Int = if (count <= 0) 0 else (seed.hashCode() and 0x7fffffff) % count

    /** Request sizes in px, so the same photo at nearby sizes shares one decoded copy. */
    fun requestPx(px: Int): Int =
        when {
            px <= 96 -> 96
            px <= 192 -> 192
            px <= 320 -> 320
            else -> 512
        }
}
