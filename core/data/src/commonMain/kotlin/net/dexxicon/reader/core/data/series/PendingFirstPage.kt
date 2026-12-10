package net.dexxicon.reader.core.data.series

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * issue #636 — the series stream continues into the next issue (from the page between issues,
 * or with Continue directly): its reader opens at page 1, wherever the issue was left before
 * (owner, 2026-12-10). Taken once by the comic reader that opens next for the book, like
 * [net.dexxicon.reader.core.data.PendingReaderJump]; process-wide for the same reason.
 */
object PendingFirstPage {
    private val pending = MutableStateFlow<Set<String>>(emptySet())

    fun set(serverId: String, bookId: String) {
        pending.update { it + key(serverId, bookId) }
    }

    /** Whether this book's reader should open at page 1; the request goes with the answer. */
    fun take(serverId: String, bookId: String): Boolean {
        var taken = false
        pending.update { current ->
            taken = key(serverId, bookId) in current
            current - key(serverId, bookId)
        }
        return taken
    }

    /** The page a comic opens at: page 1 when the stream [continued] into it, else [resumed] (null: the first page). */
    fun openingPage(continued: Boolean, resumed: Int?): Int? = if (continued) 1 else resumed

    private fun key(serverId: String, bookId: String) = "$serverId::$bookId"
}
