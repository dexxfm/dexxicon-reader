package net.dexxicon.reader.shared.library

import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.common.alphabeticallyNullsLast
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookCopy
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.HomeSection
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.UnreadFilter
import net.dexxicon.reader.shared.home.HomeUiState

internal fun homeShelfBooks(
    section: HomeSection,
    home: HomeUiState,
    servers: List<Server>,
    state: LibraryUiState,
    /** issue #832 — the books read to the end on this device, for "Unread only". */
    finishedHere: Set<String> = emptySet(),
): List<AggregatedBook> {
    val books = when (section) {
        HomeSection.CONTINUE_READING, HomeSection.CONTINUE_LISTENING ->
            (if (section == HomeSection.CONTINUE_READING) home.continueReading else home.continueListening)
                .map { shelfBook(servers, it.serverId, it.bookId, it.title, listOfNotNull(it.author), it.coverUrl, it.format, seriesIndex = it.seriesIndex) }
        HomeSection.ON_DECK -> home.onDeck.map {
            shelfBook(servers, it.serverId, it.bookId, it.title, listOfNotNull(it.author), it.coverUrl, it.format,
                seriesIndex = it.seriesIndex, coverAspect = it.coverAspect)
        }
        HomeSection.DOWNLOADED -> home.downloads.map { it.toLibraryBook(servers) }
    }
    return books.shownFor(state, finishedHere)
}

/**
 * issue #448 — the books on this device, for the Library's Books tab while no server can be
 * reached: finished downloads only, narrowed and ordered by the tab's own search, type and sort.
 * issue #832 — with "Unread only", books read to the end on this device ([finishedHere]) are left
 * out: no server is there to say what is finished.
 */
internal fun downloadedLibraryBooks(
    downloads: List<Download>,
    servers: List<Server>,
    state: LibraryUiState,
    finishedHere: Set<String> = emptySet(),
): List<AggregatedBook> =
    downloads.filter { it.status == DownloadStatus.DONE }.map { it.toLibraryBook(servers) }.shownFor(state, finishedHere)

private fun Download.toLibraryBook(servers: List<Server>) =
    shelfBook(servers, serverId, bookId, title, authors, coverUrl, format, series, seriesIndex)

private fun shelfBook(
    servers: List<Server>,
    serverId: String, bookId: String, title: String, authors: List<String>,
    coverUrl: String?, format: ContentFormat, series: String? = null, seriesIndex: Double? = null,
    coverAspect: Float? = null,
): AggregatedBook {
    val server = servers.firstOrNull { it.id == serverId }
    return AggregatedBook(
        title, authors, series, seriesIndex, coverUrl, format,
        coverAspect = coverAspect,
        copies = listOf(BookCopy(
            serverId, server?.displayName ?: serverId, bookId,
            isCatalog = server?.type?.supportsNativeApi == false,
            hasRating = server?.type?.hasRatings ?: true,
            statuses = server?.type?.readingStatuses ?: ReadingStatus.entries,
        )),
    )
}

/** The Library's search, type filter, "Unread only" (issue #832) and sort, applied on the device. */
private fun List<AggregatedBook>.shownFor(state: LibraryUiState, finishedHere: Set<String>): List<AggregatedBook> {
    val unread = UnreadFilter(finishedHere)
    val books = filter { book ->
        (state.filter.formats?.contains(book.format) != false) &&
            (!state.unreadOnly || unread.keeps(book)) &&
            (state.query.isBlank() || book.title.contains(state.query, ignoreCase = true) ||
                book.authorLine.contains(state.query, ignoreCase = true))
    }
    return when (state.sort) {
        BookSort.RECENT -> books
        BookSort.TITLE -> books.sortedWith(alphabetically { it.title })
        BookSort.SERIES -> books.sortedWith(alphabeticallyNullsLast<AggregatedBook> { it.series }.thenBy { it.seriesIndex ?: Double.MAX_VALUE })
    }
}
