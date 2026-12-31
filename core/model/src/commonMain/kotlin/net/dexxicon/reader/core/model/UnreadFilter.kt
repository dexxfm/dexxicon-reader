package net.dexxicon.reader.core.model

/**
 * issue #832 — the Library's "Unread only": the books you haven't finished. The server's status
 * decides where it gives one ([ReadingStatus.countsAsFinished]); a book with no status counts as
 * unread unless it was read to the end on this device ([finishedHere], keys as
 * [ReadingProgress.key]). That is also all a catalog without statuses (OPDS, Calibre, WebDAV) has.
 */
data class UnreadFilter(val finishedHere: Set<String> = emptySet()) {

    fun keeps(book: BookSummary): Boolean =
        book.readingStatus?.let { !it.countsAsFinished } ?: ("${book.serverId}::${book.id}" !in finishedHere)

    /** A merged book keeps no status, so only this device's progress can drop it. */
    fun keeps(book: AggregatedBook): Boolean =
        book.copies.none { "${it.serverId}::${it.bookId}" in finishedHere }

    companion object {
        /** Read this far, a book is finished — as [ReadingProgress.isInProgress] stops there. */
        const val FINISHED_PROGRESS = 0.985

        /** The books [progress] has read to the end on this device. */
        fun finishedKeys(progress: Map<String, ReadingProgress>): Set<String> =
            progress.filterValues { (it.percent ?: 0.0) >= FINISHED_PROGRESS }
                // issue #932 — a book read in any of its formats is finished; lists know its own id.
                .keys.flatMapTo(HashSet()) { listOf(it, FormatCopy.wholeId(it)) }
    }
}
