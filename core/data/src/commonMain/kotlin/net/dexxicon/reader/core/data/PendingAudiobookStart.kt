package net.dexxicon.reader.core.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * issue #617 — a one-shot "start this audiobook here" from its paired book: the place carried
 * over from the book. Process-global for the same reason as [PendingReaderJump]: Android's player
 * lives in its own Activity and iOS's in Swift. The player starts there, without asking about
 * the server's position, and saves it (so the server has it at once).
 */
object PendingAudiobookStart {
    private val pending = MutableStateFlow<Map<String, Long>>(emptyMap())

    fun set(serverId: String, bookId: String, positionMs: Long) {
        pending.update { it + (key(serverId, bookId) to positionMs) }
    }

    /** The start for this audiobook, if any — removed as it's read, so it applies to one open only. */
    fun take(serverId: String, bookId: String): Long? {
        var taken: Long? = null
        pending.update { current ->
            taken = current[key(serverId, bookId)]
            current - key(serverId, bookId)
        }
        return taken
    }

    private fun key(serverId: String, bookId: String) = "$serverId::$bookId"
}
