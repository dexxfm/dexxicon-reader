package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import org.junit.Test

/** issue #656 — reaching a comic's last page finishes it; old 100% places are corrected once. */
class ComicLastPageTest {

    private fun pageLocator(page: Int, percent: Double) =
        """{"href":"sync","type":"image/jpeg","locations":{"position":$page,"totalProgression":$percent}}"""

    @Test
    fun `the last page counts once the reader has moved there`() {
        assertThat(reachesLastPage(lastShown = 3, pageCount = 3, moved = true)).isTrue()
        // In a two-page spread the last page shows beside the one before.
        assertThat(reachesLastPage(lastShown = 24, pageCount = 24, moved = true)).isTrue()
        assertThat(reachesLastPage(lastShown = 2, pageCount = 3, moved = true)).isFalse()
    }

    @Test
    fun `opening a comic at its last page doesn't finish it`() {
        assertThat(reachesLastPage(lastShown = 3, pageCount = 3, moved = false)).isFalse()
        assertThat(reachesLastPage(lastShown = 1, pageCount = 0, moved = true)).isFalse()
    }

    @Test
    fun `an old 100 percent comic goes back to the start of its last page`() {
        // iPhone saved page 3 of 3 as 100% before the change.
        assertThat(correctedComicEnd(ContentFormat.COMIC, 1.0, pageLocator(3, 1.0), null)).isEqualTo(2.0 / 3)
        // The book's own page count wins over the saved page.
        assertThat(correctedComicEnd(ContentFormat.COMIC, 1.0, pageLocator(3, 1.0), 24)).isEqualTo(23.0 / 24)
        assertThat(correctedComicEnd(ContentFormat.COMIC, 1.0, null, 24)).isEqualTo(23.0 / 24)
    }

    @Test
    fun `other places and other books are left alone`() {
        assertThat(correctedComicEnd(ContentFormat.COMIC, 2.0 / 3, pageLocator(3, 2.0 / 3), 3)).isNull()
        assertThat(correctedComicEnd(ContentFormat.COMIC, null, null, 3)).isNull()
        assertThat(correctedComicEnd(ContentFormat.EPUB, 1.0, null, 300)).isNull()
        assertThat(correctedComicEnd(ContentFormat.PDF, 1.0, pageLocator(10, 1.0), 10)).isNull()
        assertThat(correctedComicEnd(null, 1.0, pageLocator(3, 1.0), 3)).isNull()
        // Nothing to count pages by.
        assertThat(correctedComicEnd(ContentFormat.COMIC, 1.0, null, null)).isNull()
    }

    @Test
    fun `the last page mark is handed over once`() = runTest {
        val finishes = LastPageFinishes(backgroundScope)
        finishes.start("s::b") { FinishedBefore(ReadingStatus.READING, 2.0 / 3) }

        assertThat(finishes.take("s::b")).isEqualTo(FinishedBefore(ReadingStatus.READING, 2.0 / 3))
        assertThat(finishes.take("s::b")).isNull()
        assertThat(finishes.take("s::other")).isNull()
    }

    @Test
    fun `a page that follows at once waits for the mark`() = runTest {
        val finishes = LastPageFinishes(backgroundScope)
        val pushed = CompletableDeferred<Unit>()
        finishes.start("s::b") {
            pushed.await()
            FinishedBefore(null, 0.5)
        }
        pushed.complete(Unit)
        assertThat(finishes.take("s::b")).isEqualTo(FinishedBefore(null, 0.5))
    }

    @Test
    fun `a comic Read already leaves nothing to take, and can be finished again later`() = runTest {
        val finishes = LastPageFinishes(backgroundScope)
        finishes.start("s::b") { null }
        assertThat(finishes.take("s::b")).isNull()
        finishes.start("s::b") { FinishedBefore(ReadingStatus.UNREAD, 0.75) }
        assertThat(finishes.take("s::b")).isEqualTo(FinishedBefore(ReadingStatus.UNREAD, 0.75))
    }
}
