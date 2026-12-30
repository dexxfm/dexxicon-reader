package net.dexxicon.reader.core.common.profile

import kotlin.concurrent.Volatile

/**
 * issue #937 — which profile the app is running as, and where a profile's files are.
 *
 * Every store opens its files for the [active] profile: settings, the database, downloads,
 * sign-ins and cookies. The first profile ([FIRST]) keeps the places the app used before there
 * were profiles, so an existing install's data simply becomes the first profile's; every other
 * profile has a folder of its own.
 *
 * [active] is set once, before anything is opened (Android: `DexxiconApplication.onCreate`; iOS:
 * when the container is built). Switching never changes it under open stores: Android starts the
 * app again, iOS builds a new container.
 */
object ProfileSpace {
    /** The id of the profile the app's data belonged to before there were any others. */
    const val FIRST = ""

    @Volatile
    var active: String = FIRST

    /** [id]'s folder under the app's files, with a slash at the end; empty for the first profile. */
    fun folder(id: String = active): String = if (id == FIRST) "" else "profiles/$id/"

    /** [key] kept apart per profile, in a store all of them share; as it is for the first profile. */
    fun key(key: String, id: String = active): String = prefix(id) + key

    /** Whether [stored] is one of [id]'s keys, as made by [key]. */
    fun owns(stored: String, id: String = active): Boolean =
        if (id == FIRST) !stored.startsWith(MARK) else stored.startsWith(prefix(id))

    /** [stored] without its profile. */
    fun plain(stored: String, id: String = active): String = stored.removePrefix(prefix(id))

    private fun prefix(id: String) = if (id == FIRST) "" else "$MARK$id|"

    // Neither a host name nor a server's id starts with this.
    private const val MARK = "|profile:"
}
