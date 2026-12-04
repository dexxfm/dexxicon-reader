package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #502 — which saved PDF locators came from Readium's PDFium navigator before 3.4.0. */
class PdfiumLocatorsTest {

    private fun pdf(position: Int, href: String = "/book.pdf", stamped: Boolean = false, type: String = "application/pdf") =
        """{"href":"$href","type":"$type","locations":{"fragments":["page=$position"],"position":$position,""" +
            """"totalProgression":${(position - 1) / 10.0}${if (stamped) ",\"$PDFIUM_FIXED_STAMP\":true" else ""}}}"""

    @Test
    fun `a reader's PDF locator without the stamp is an old one`() {
        assertThat(isLegacyPdfiumLocator(pdf(3))).isTrue()
    }

    @Test
    fun `stamped, built from a server's page, or not a PDF, it's left alone`() {
        assertThat(isLegacyPdfiumLocator(pdf(3, stamped = true))).isFalse()
        assertThat(isLegacyPdfiumLocator(pdf(3, href = "sync"))).isFalse()
        assertThat(isLegacyPdfiumLocator(pdf(3, type = "image/jpeg"))).isFalse()
        assertThat(isLegacyPdfiumLocator(pdf(3, type = "application/xhtml+xml"))).isFalse()
    }

    @Test
    fun `position 1 was right, and nonsense isn't touched`() {
        assertThat(isLegacyPdfiumLocator(pdf(1))).isFalse()
        assertThat(isLegacyPdfiumLocator("{}")).isFalse()
        assertThat(isLegacyPdfiumLocator("not json")).isFalse()
    }

    @Test
    fun `the row's percent follows the locator only while they agreed`() {
        assertThat(correctedRowPercent(0.2, 0.2, 0.1)).isEqualTo(0.1)
        // Marked unread: the row's 0 is newer than its locator.
        assertThat(correctedRowPercent(0.0, 0.2, 0.1)).isEqualTo(0.0)
        assertThat(correctedRowPercent(null, 0.2, 0.1)).isEqualTo(0.1)
    }

    @Test
    fun `a page title follows its page, a named bookmark keeps its name`() {
        assertThat(correctedBookmarkTitle("Page 4", 4, 3)).isEqualTo("Page 3")
        assertThat(correctedBookmarkTitle("The map", 4, 3)).isEqualTo("The map")
        assertThat(correctedBookmarkTitle("Page 9", 4, 3)).isEqualTo("Page 9")
    }
}
