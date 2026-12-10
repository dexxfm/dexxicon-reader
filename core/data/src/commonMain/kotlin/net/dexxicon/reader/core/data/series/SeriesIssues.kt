package net.dexxicon.reader.core.data.series

import kotlinx.coroutines.withTimeoutOrNull
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.DownloadStatus

/**
 * issue #612 — a comic or manga series on your servers, in each server's series order (merged
 * the way a series page merges it), and the issue after one of them.
 */
class SeriesIssues(
    private val catalog: CatalogRepository,
    private val downloads: DownloadRepository,
    private val timeoutMillis: Long = 15_000,
) {
    /** The issue after [book], with the copy to open; null when the series has none (or no answer). */
    suspend fun nextAfter(book: BookSummary): NextIssue? {
        val name = book.series?.takeIf { it.isNotBlank() } ?: return null
        val issues = withTimeoutOrNull(timeoutMillis) { issuesOf(name) } ?: return null
        val issue = SeriesStreamRules.nextIssue(issues, book.serverId, book.id, book.seriesIndex) ?: return null
        val own = book.seriesIndex ?: issues.firstOrNull { it.isCopy(book.serverId, book.id) }?.index
        val withDownloads = issue.copy(copies = issue.copies.map { it.copy(downloaded = isDownloaded(it.serverId, it.bookId)) })
        return SeriesStreamRules.next(withDownloads, book.serverId, own)
    }

    suspend fun isDownloaded(serverId: String, bookId: String): Boolean =
        downloads.get(serverId, bookId)?.status == DownloadStatus.DONE

    /** Every comic issue of the series called [name] on your servers, in series order. */
    private suspend fun issuesOf(name: String): List<SeriesIssue> {
        val groups = catalog.seriesNamed(name)
        if (groups.isEmpty()) return emptyList()
        val page = (catalog.groupBooks(groups, null, BookSort.SERIES, 0, SERIES_PAGE) as? Outcome.Success)?.value ?: return emptyList()
        return page.books.filter { it.opensGroup == null && it.format == ContentFormat.COMIC }.map { it.toIssue() }
    }

    private fun AggregatedBook.toIssue() = SeriesIssue(
        title = title,
        index = seriesIndex,
        coverUrl = coverUrl,
        copies = copies.map { IssueCopy(it.serverId, it.serverName, it.bookId) },
    )

    private companion object {
        /** Enough for a long run; the same page a series opens with is merged across servers. */
        const val SERIES_PAGE = 200
    }
}
