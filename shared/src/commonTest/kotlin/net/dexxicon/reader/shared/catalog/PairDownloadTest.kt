package net.dexxicon.reader.shared.catalog

import net.dexxicon.reader.core.datastore.PairDownload
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ReadAlongInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** issue #931 — "Make available offline" on either half of a paired book and audiobook. */
class PairDownloadTest {
    @Test
    fun aPairAsksUntilAnAnswerIsKept() {
        assertEquals(PairDownloadStep.ASK, pairDownloadStep(paired = true, PairDownload.ASK))
        assertEquals(PairDownloadStep.BOTH, pairDownloadStep(paired = true, PairDownload.BOTH))
        assertEquals(PairDownloadStep.THIS_ONE, pairDownloadStep(paired = true, PairDownload.ONE_ONLY))
    }

    @Test
    fun withNoOtherHalfThereIsNothingToAsk() {
        PairDownload.entries.forEach { assertEquals(PairDownloadStep.THIS_ONE, pairDownloadStep(paired = false, it)) }
    }

    @Test
    fun anAnswerKeptBeforeStillReads() {
        assertEquals(PairDownload.ONE_ONLY, PairDownload.fromKey("book"))
    }

    @Test
    fun theBookBesideItsAudiobookIsKeptWithoutItsNarration() {
        val plain = BookDetail(BookSummary(id = "7", serverId = "s", title = "Fall"))
        assertSame(plain, plain.withoutNarration())

        val info = ReadAlongInfo(1, null, href = "https://st.example/full", sizeBytes = 900, textOnlyHref = "https://st.example/text", embedded = true, textOnlyBytes = 20)
        val text = plain.copy(readAlong = info).withoutNarration()
        assertEquals("https://st.example/text", text.acquisitions.single().href)
        assertEquals(20L, text.fileSizeBytes)

        // Only the narrated file exists: that's the one to keep.
        val narratedOnly = plain.copy(readAlong = info.copy(textOnlyHref = info.href))
        assertSame(narratedOnly, narratedOnly.withoutNarration())
    }
}
