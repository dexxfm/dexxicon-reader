package net.dexxicon.reader.core.data.profile

import kotlinx.serialization.Serializable
import net.dexxicon.reader.core.common.profile.ProfileSpace

/** issue #937 — one person's use of the app: their own servers, settings and downloads. */
@Serializable
data class Profile(
    /** Names its folder; empty for the first profile, whose files are where they always were. */
    val id: String,
    val name: String,
    /** Which of the profile colours, counted from 0. */
    val color: Int = 0,
    val pin: ProfilePin? = null,
) {
    val isFirst: Boolean get() = id == ProfileSpace.FIRST

    val locked: Boolean get() = pin != null
}

/** issue #937 — a PIN as it's kept: never the digits themselves, and how the last tries went. */
@Serializable
data class ProfilePin(
    val salt: String,
    val hash: String,
    /** Wrong tries since the last right one, or the last wait. */
    val wrong: Int = 0,
    /** No tries before this moment (epoch milliseconds). */
    val waitUntil: Long = 0L,
)

/** issue #937 — the device's profiles, as the small file beside the app's data keeps them. */
@Serializable
data class ProfileList(
    val profiles: List<Profile> = listOf(Profile(ProfileSpace.FIRST, DEFAULT_NAME)),
    /** The profile the app runs as. */
    val activeId: String = ProfileSpace.FIRST,
    /** "Ask who's reading at start". */
    val askAtStart: Boolean = false,
    /** When a profile was last switched to, so the start that follows doesn't ask again. */
    val switchedAt: Long = 0L,
) {
    val active: Profile get() = profiles.firstOrNull { it.id == activeId } ?: profiles.first()

    val several: Boolean get() = profiles.size > 1

    fun find(id: String): Profile? = profiles.firstOrNull { it.id == id }

    /** Whether opening the app at [now] starts with "Who's reading?". */
    fun asksAt(now: Long): Boolean = askAtStart && several && now - switchedAt !in 0 until JUST_SWITCHED_MS

    internal fun with(profile: Profile): ProfileList =
        copy(profiles = profiles.map { if (it.id == profile.id) profile else it })

    companion object {
        /** What the first profile is called until someone names it. */
        const val DEFAULT_NAME = "My profile"

        /** Long enough for the app to start again after a switch on a slow tablet. */
        const val JUST_SWITCHED_MS = 30_000L

        const val MAX_NAME = 24
    }
}
