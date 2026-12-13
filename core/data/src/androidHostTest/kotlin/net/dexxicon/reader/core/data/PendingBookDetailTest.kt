package net.dexxicon.reader.core.data

import net.dexxicon.reader.core.data.sync.NativeProgress
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

/** issue #707 — a reader is handed what the app already knows about the book it opens. */
class PendingBookDetailTest {

    private fun detail(server: String, book: String, savedCopy: Boolean = false) = BookDetail(
        summary = BookSummary(id = book, serverId = server, title = "T", format = ContentFormat.EPUB),
        savedCopy = savedCopy,
    )

    @After
    fun reset() {
        PendingBookDetail.clock = TimeSource.Monotonic
        PendingBookDetail.take("s", "1")
    }

    @Test
    fun takenOnceByItsOwnBook() {
        val detail = detail("s", "1")
        PendingBookDetail.set("s", "1", detail)
        assertNull(PendingBookDetail.take("s", "2"))
        assertNull(PendingBookDetail.take("other", "1"))
        assertSame(detail, PendingBookDetail.take("s", "1")?.detail)
        assertNull(PendingBookDetail.take("s", "1"))
    }

    @Test
    fun anotherCopysDetailIsNotThisBooks() {
        PendingBookDetail.set("s", "1", detail("s", "1"))
        PendingBookDetail.set("s", "1", detail("other", "9"))
        assertNull(PendingBookDetail.take("s", "1"))
    }

    @Test
    fun aSavedCopysDetailSaysTheServerDidNotAnswer() {
        PendingBookDetail.set("s", "1", detail("s", "1", savedCopy = true))
        val handed = PendingBookDetail.take("s", "1")
        assertNotNull(handed)
        assertNull(handed?.detail)
    }

    @Test
    fun anOldOneIsNotUsed() {
        val time = TestTimeSource()
        PendingBookDetail.clock = time
        PendingBookDetail.set("s", "1", detail("s", "1"))
        time += 2.minutes
        assertNull(PendingBookDetail.take("s", "1"))
    }

    @Test
    fun theServersPlaceCountsOnlyWhenItIsFurtherOn() {
        val at40 = NativeProgress(percent = 0.4)
        assertSame(at40, at40.aheadOf(0.2))
        assertSame(at40, at40.aheadOf(null))
        assertNull(at40.aheadOf(0.395))
        assertNull(at40.aheadOf(0.9))
        assertNull(NativeProgress(percent = 1.5).aheadOf(0.2))
        assertEquals(null, NativeProgress(percent = 0.005).aheadOf(null))
    }
}
