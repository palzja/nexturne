package com.nocturne.music.core.feature

/** The artist-name aliases (artist id, channel id or original name -> display name), kept by the aliases page. */
interface AliasStore {
    suspend fun load(): Map<String, String>

    /** Replaces the whole map. */
    suspend fun save(aliases: Map<String, String>)
}

/**
 * The alias store handed over at app start, so a feature that runs before the pages (the "Pindahkan dari Auralys"
 * import) can read and write the same aliases. Null while no feature keeps any, which the import reads as "leave the
 * aliases alone" instead of "the phone has none".
 */
object AliasSeam {
    @Volatile
    var store: AliasStore? = null
}
