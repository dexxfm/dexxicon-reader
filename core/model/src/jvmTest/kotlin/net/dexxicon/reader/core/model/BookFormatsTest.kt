package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #932 — a book its server has in several formats. */
class BookFormatsTest {

    private fun file(format: ContentFormat, main: Boolean = false, size: Long? = 10) = BookFormatFile(
        Acquisition("https://s.test/${format.name}", format.name, format, AcquisitionRelation.ACQUIRE, size),
        fileExtension = format.name.lowercase(),
        main = main,
    )

    private fun detail(vararg files: BookFormatFile): BookDetail {
        val main = files.first { it.main }
        return BookDetail(
            BookSummary("42", "s", "Fall", format = main.format),
            acquisitions = listOf(main.acquisition),
            fileExtension = main.fileExtension,
            formats = pickableFormats(files.toList()),
            rating = 4,
        )
    }

    @Test
    fun `a format's id names its book and format, and any other id stays itself`() {
        val pdf = FormatCopy.idOf("42", ContentFormat.PDF)
        assertThat(FormatCopy.wholeId(pdf)).isEqualTo("42")
        assertThat(FormatCopy.formatOf(pdf)).isEqualTo(ContentFormat.PDF)
        assertThat(FormatCopy.idOf(pdf, ContentFormat.EPUB)).isEqualTo(FormatCopy.idOf("42", ContentFormat.EPUB))
        assertThat(FormatCopy.wholeId("s::$pdf")).isEqualTo("s::42")
        for (id in listOf("42", "42~audiobook", "a~format-nothing", "~format-pdf")) {
            assertThat(FormatCopy.isCopy(id)).isFalse()
            assertThat(FormatCopy.wholeId(id)).isEqualTo(id)
        }
    }

    @Test
    fun `formats are listed once each, EPUB first, and not at all when there is one`() {
        val listed = pickableFormats(
            listOf(file(ContentFormat.PDF), file(ContentFormat.PDF, main = true, size = 99), file(ContentFormat.EPUB)),
        )
        assertThat(listed.map { it.format }).containsExactly(ContentFormat.EPUB, ContentFormat.PDF).inOrder()
        assertThat(listed.last().main).isTrue()
        assertThat(pickableFormats(listOf(file(ContentFormat.PDF, main = true), file(ContentFormat.PDF)))).isEmpty()
    }

    @Test
    fun `another format has its own id and file, and changes back to the book's own`() {
        val pdf = detail(file(ContentFormat.PDF, main = true), file(ContentFormat.EPUB, size = 7))
        val epub = pdf.inFormat(ContentFormat.EPUB)!!
        assertThat(epub.summary.id).isEqualTo(FormatCopy.idOf("42", ContentFormat.EPUB))
        assertThat(epub.summary.format).isEqualTo(ContentFormat.EPUB)
        assertThat(epub.primaryAcquisition!!.href).isEqualTo("https://s.test/EPUB")
        assertThat(epub.fileExtension).isEqualTo("epub")
        assertThat(epub.fileSizeBytes).isEqualTo(7)
        assertThat(epub.rating).isEqualTo(4)
        assertThat(epub.inFormat(ContentFormat.PDF)!!.summary.id).isEqualTo("42")
        assertThat(pdf.inFormat(ContentFormat.COMIC)).isNull()
    }

    @Test
    fun `a book finished in one format counts as finished under its own id`() {
        val id = FormatCopy.idOf("42", ContentFormat.PDF)
        val row = ReadingProgress("s", id, percent = 1.0)
        assertThat(UnreadFilter.finishedKeys(mapOf(row.key to row))).containsExactly("s::42", "s::$id")
    }
}
