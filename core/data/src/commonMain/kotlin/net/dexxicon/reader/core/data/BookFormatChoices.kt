package net.dexxicon.reader.core.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.inFormat

/**
 * issue #932 — which format a book opens in, when its server has it in several: the one picked on
 * its page, else the one last read here, else a downloaded one, else its EPUB, else the file its
 * own id has always opened. Picks are kept as the picked format's id ("serverId::bookId", see
 * [FormatCopy]).
 */
class BookFormatChoices(
    private val chosen: Flow<Set<String>>,
    private val store: suspend (key: String, sameBook: (String) -> Boolean) -> Unit,
    private val progress: Flow<Map<String, ReadingProgress>>,
    private val downloads: Flow<List<Download>>,
) {
    /** Remembers [id] (a book's own id, or a format's) as the one to open [id]'s book in. */
    suspend fun choose(serverId: String, id: String) {
        val book = "$serverId::${FormatCopy.wholeId(id)}"
        store("$serverId::$id") { FormatCopy.wholeId(it) == book }
    }

    /** The id [bookId]'s book opens under, as far as this device knows; null for one new to it. */
    suspend fun knownId(serverId: String, bookId: String): String? {
        val book = "$serverId::${FormatCopy.wholeId(bookId)}"
        val key = chosen.first().firstOrNull { FormatCopy.wholeId(it) == book }
            ?: progress.first().values
                .filter { FormatCopy.wholeId(it.key) == book && (it.percent ?: 0.0) > 0.0 }
                .maxByOrNull { it.updatedAt }?.key
            ?: downloaded(serverId, bookId)?.key
        return key?.removePrefix("$serverId::")
    }

    /** A finished download of [bookId]'s book, in whichever format. */
    suspend fun downloaded(serverId: String, bookId: String): Download? {
        val book = "$serverId::${FormatCopy.wholeId(bookId)}"
        val kept = downloads.first().filter { it.status == DownloadStatus.DONE && FormatCopy.wholeId(it.key) == book }
        return kept.firstOrNull { it.bookId == bookId } ?: kept.minByOrNull { it.format.priority }
    }

    /** Every format of [bookId]'s book that is downloaded, or on its way. */
    suspend fun downloadIds(serverId: String, bookId: String): List<String> {
        val book = "$serverId::${FormatCopy.wholeId(bookId)}"
        return downloads.first().filter { FormatCopy.wholeId(it.key) == book }.map { it.bookId }
    }

    /** [detail] (as its server gives it, under the book's own id) in the format it opens in. */
    suspend fun open(detail: BookDetail): BookDetail {
        if (detail.formats.isEmpty() || FormatCopy.isCopy(detail.summary.id)) return detail
        val known = knownId(detail.summary.serverId, detail.summary.id)
        // A known plain id is the main file; a format the server no longer has gives way to the rule.
        if (known != null && !FormatCopy.isCopy(known)) return detail
        return known?.let { FormatCopy.formatOf(it) }?.let(detail::inFormat)
            ?: detail.inFormat(ContentFormat.EPUB)
            ?: detail
    }
}
