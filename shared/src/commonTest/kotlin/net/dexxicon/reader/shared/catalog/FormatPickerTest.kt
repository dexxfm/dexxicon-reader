package net.dexxicon.reader.shared.catalog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.dexxicon.reader.core.model.Acquisition
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookFormatFile
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.inFormat
import net.dexxicon.reader.shared.library.bookOverlays
import net.dexxicon.reader.shared.library.latestFormats

/** issue #932 — the Format list, and lists that show a book once whatever its format. */
class FormatPickerTest {

    private fun file(format: ContentFormat, size: Long?, main: Boolean = false, ext: String? = null) =
        BookFormatFile(Acquisition("u", format.name, format, AcquisitionRelation.ACQUIRE, size), ext, main)

    private val pdfId = FormatCopy.idOf("1", ContentFormat.PDF)
    private val book = BookDetail(
        BookSummary("1", "s", "Fall", format = ContentFormat.EPUB),
        formats = listOf(
            file(ContentFormat.EPUB, 2_400_000, main = true),
            file(ContentFormat.PDF, 18_000_000),
            file(ContentFormat.COMIC, null, ext = "cbz"),
        ),
    )

    @Test
    fun eachFormatSaysItsSizeAndPlace() {
        val options = formatOptions(book, mapOf("1" to 0.25))
        assertEquals(listOf("EPUB", "PDF", "CBZ"), options.map { it.name })
        assertEquals("${formatFileSize(2_400_000)}, 25% read", options[0].line)
        assertEquals("${formatFileSize(18_000_000)}, not started", options[1].line)
        assertEquals("Not started", options[2].line)
        assertEquals(listOf(true, false, false), options.map { it.selected })
    }

    @Test
    fun thePickedFormatIsMarkedAndKeepsItsOwnPlace() {
        val options = formatOptions(book.inFormat(ContentFormat.PDF)!!, mapOf("1" to 0.25, pdfId to 0.5))
        assertEquals(ContentFormat.PDF, options.single { it.selected }.format)
        assertTrue(options[1].line.endsWith("50% read"))
        assertTrue(formatOptions(book.copy(formats = emptyList()), emptyMap()).isEmpty())
    }

    @Test
    fun aBookShowsOnceInTheFormatLastRead() {
        val rows = listOf(
            ReadingProgress("s", "1", percent = 0.9, updatedAt = 1),
            ReadingProgress("s", pdfId, percent = 0.2, updatedAt = 2),
            ReadingProgress("s", FormatCopy.idOf("1", ContentFormat.COMIC), percent = null, updatedAt = 3),
            ReadingProgress("s", "2", percent = 0.4, updatedAt = 0),
        )
        assertEquals(listOf(pdfId, "2"), rows.latestFormats().map { it.bookId })
        val overlays = bookOverlays(rows.associateBy { it.key }, listOf(Download("s", pdfId, "Fall", status = DownloadStatus.DONE)))
        assertEquals(mapOf("s::1" to 0.2f, "s::2" to 0.4f), overlays.progress)
        assertEquals(setOf("s::1"), overlays.downloaded)
    }
}
