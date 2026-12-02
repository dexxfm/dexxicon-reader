package net.dexxicon.reader.core.media

/**
 * issue #443 — decides when playback should move to an output that has just connected.
 *
 * Android reports every output that's already connected the moment a device callback is
 * registered, as if each had just been added. Those mustn't be followed: opening the app with
 * headphones on isn't the user connecting them, and with several connected the first listed may
 * not be the one in use. Only outputs that connect afterwards count.
 */
internal class OutputFollower(connectedAtStart: Iterable<Int>) {
    private val atStart = connectedAtStart.toHashSet()

    /** The output (`AudioDeviceInfo.id`) to move to, of those [added], or null for none. */
    fun toFollow(added: List<Int>, followable: (Int) -> Boolean): Int? =
        added.firstOrNull { it !in atStart && followable(it) }

    /** Outputs that went away: should one come back, it has connected anew. */
    fun removed(ids: Iterable<Int>) {
        atStart.removeAll(ids.toSet())
    }
}
