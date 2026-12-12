package net.dexxicon.reader.core.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.withTimeoutOrNull
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.trace.OpenBookTrace
import net.dexxicon.reader.core.model.BookDetail
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * issue #707 — the server's answer about the book being opened, handed to its reader so it isn't
 * asked for a second time. Process-wide and taken once, like [PendingReaderJump], for the same
 * reason. Only the last book opened is kept, and only for a moment: a reader that opens the book
 * later asks the server afresh.
 */
object PendingBookDetail {
    /** What's known when a reader opens: [detail] is null when the server was asked and didn't answer. */
    class Handed(val detail: BookDetail?)

    private class Entry(val key: String, val handed: Handed, val at: TimeMark)

    private val keepFor = 30.seconds
    private val pending = MutableStateFlow<Entry?>(null)

    /** The app's own clock, replaced in tests. */
    internal var clock: TimeSource = TimeSource.Monotonic

    /**
     * [detail] as it's about to be read as [serverId]'s [bookId]. Another copy's detail (the same
     * title on a second server) isn't this book's, and is left out.
     */
    fun set(serverId: String, bookId: String, detail: BookDetail) {
        val own = detail.summary.serverId == serverId && detail.summary.id == bookId
        pending.value = if (own) {
            Entry(key(serverId, bookId), Handed(detail.takeUnless { it.savedCopy }), clock.markNow())
        } else {
            null
        }
    }

    /** What was handed over for this book, if anything; it's gone once taken. */
    fun take(serverId: String, bookId: String): Handed? =
        pending.getAndUpdate { it?.takeUnless { entry -> entry.key == key(serverId, bookId) } }
            ?.takeIf { it.key == key(serverId, bookId) && it.at.elapsedNow() < keepFor }
            ?.handed

    private fun key(serverId: String, bookId: String) = "$serverId::$bookId"
}

/**
 * issue #707 — the book's detail for the reader that's opening it: what was handed over, else the
 * server's answer. With the book [downloaded], the server only gets a few seconds: there's a copy
 * to open without it.
 */
suspend fun CatalogRepository.detailForReader(serverId: String, bookId: String, downloaded: Boolean): BookDetail? {
    PendingBookDetail.take(serverId, bookId)?.let { return it.detail }
    return OpenBookTrace.step(OpenBookTrace.DETAIL) {
        val answer = if (downloaded) {
            withTimeoutOrNull(OPEN_SYNC_TIMEOUT_MS) { detail(serverId, bookId) }
        } else {
            detail(serverId, bookId)
        }
        (answer as? Outcome.Success)?.value
    }
}
