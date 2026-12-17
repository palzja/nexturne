package com.nocturne.music.feature.you

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.nocturne.music.feature.account.YtSession
import com.nocturne.music.feature.profile.AvatarLetters

/**
 * Whose recap it is (b57, owner: "show the user's profile: name and photo, like 'Recap kamu (name)'"): the [name] and a
 * loadable [photo] link, both optional. Without a name the recap says "Recap kamu"; with a name but no photo it shows
 * the first letter in a circle.
 */
internal class RecapIdentity(val name: String?, val photo: String?) {
    /** The letter of the circle without a photo (null without a name). */
    val initial: String? get() = name?.let { AvatarLetters.initial(it) }

    companion object {
        val NONE = RecapIdentity(null, null)

        /**
         * The identity from the signed-in YouTube Music account: its name and picture; [NONE] when nobody is signed in.
         */
        fun of(yt: YtSession.Data?): RecapIdentity {
            val ytName = yt?.name?.trim()?.ifEmpty { null } ?: return NONE
            return RecapIdentity(ytName, yt?.avatarUrl?.takeIf { it.startsWith("https://") })
        }
    }
}

/** Developer samples only: the identity to show instead of the accounts' (null everywhere else). */
internal val LocalRecapIdentity: ProvidableCompositionLocal<RecapIdentity?> = staticCompositionLocalOf { null }

/** The recap's identity, kept up to date with the account. */
@Composable
internal fun rememberRecapIdentity(): RecapIdentity {
    LocalRecapIdentity.current?.let { return it }
    val yt by YtSession.state.collectAsState()
    return remember(yt) { RecapIdentity.of(yt) }
}

/** Developer samples only: the recap to show for a period (rankings, figures, genres) instead of the history's (null everywhere else). */
internal val LocalRecapSample: ProvidableCompositionLocal<((RecapPeriod) -> Triple<Rankings, RecapExtra, RecapGenreResult>)?> = staticCompositionLocalOf { null }

/** Developer samples only: smooth motion on or off whatever "Mode performa" says (null everywhere else). */
internal val LocalRecapMotion: ProvidableCompositionLocal<Boolean?> = staticCompositionLocalOf { null }

/** Developer samples only: the story's first page and whether its clock is held (screenshots of one page; null everywhere else). */
internal val LocalRecapStoryStart: ProvidableCompositionLocal<Pair<Int, Boolean>?> = staticCompositionLocalOf { null }
