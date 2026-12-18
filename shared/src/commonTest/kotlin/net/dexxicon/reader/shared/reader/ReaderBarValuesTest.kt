package net.dexxicon.reader.shared.reader

import kotlinx.datetime.LocalDateTime
import net.dexxicon.reader.core.datastore.ReaderBarItem
import net.dexxicon.reader.core.datastore.ReaderBarLocation
import net.dexxicon.reader.core.datastore.ReaderBarSelection
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.shared.reader.epub.EpubVisibleChapter
import net.dexxicon.reader.shared.reader.epub.epubChapterPositionStarts
import net.dexxicon.reader.shared.reader.epub.keptFor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReaderBarValuesTest {
    private val top = ReaderBarLocation.TOP_LEFT
    private val midnight = LocalDateTime(2026, 12, 7, 0, 5)

    @Test
    fun `selected items preserve order and skip unavailable values`() {
        val selections = listOf(
            ReaderBarSelection(ReaderBarItem.BOOK_TITLE, top),
            ReaderBarSelection(ReaderBarItem.BOOK_SERIES, top),
            ReaderBarSelection(ReaderBarItem.AUTHOR_NAMES, top),
            ReaderBarSelection(ReaderBarItem.BOOK_PAGE, ReaderBarLocation.BOTTOM_LEFT),
            ReaderBarSelection(ReaderBarItem.CHAPTER_PAGE, top),
            ReaderBarSelection(ReaderBarItem.BOOK_PROGRESS, top),
        )
        val values = ReaderBarValues(
            bookTitle = "A book",
            authors = listOf("One", "Two"),
            chapterPage = 2,
            chapterPages = 8,
            bookProgress = 0.255,
        )
        assertEquals("A book | One, Two | Ch: 2 / 8 | 26%", readerBarText(selections, top, values, midnight))
        assertEquals("", readerBarText(selections, ReaderBarLocation.BOTTOM_LEFT, values, midnight))
    }

    @Test
    fun `issue 687 - the default footer reads chapter number then chapter title then page and progress`() {
        val defaults = ReaderDisplayPreferences().barItems
        val values = ReaderBarValues(
            chapterNumber = 3,
            chapterTitle = "The Lighthouse",
            bookPage = 157,
            bookPages = 313,
            bookProgress = 0.5,
        )
        fun at(location: ReaderBarLocation) = readerBarText(defaults, location, values, midnight)
        assertEquals("3", at(ReaderBarLocation.BOTTOM_LEFT))
        assertEquals("The Lighthouse", at(ReaderBarLocation.BOTTOM_CENTER))
        assertEquals("Page: 157 / 313 | 50%", at(ReaderBarLocation.BOTTOM_RIGHT))
        // No header.
        listOf(ReaderBarLocation.TOP_LEFT, ReaderBarLocation.TOP_CENTER, ReaderBarLocation.TOP_RIGHT).forEach {
            assertEquals("", at(it))
        }
    }

    @Test
    fun `issue 621 - guided view's panel follows the book page`() {
        val defaults = ReaderDisplayPreferences().barItems
        val values = ReaderBarValues(bookPage = 5, bookPages = 24, bookProgress = 0.21, panel = 3, panels = 6)
        fun footer(values: ReaderBarValues) = readerBarText(defaults, ReaderBarLocation.BOTTOM_RIGHT, values, midnight)
        assertEquals("Page: 5 / 24 | Panel: 3 / 6 | 21%", footer(values))
        assertEquals("Page: 5 / 24 | 21%", footer(values.copy(panel = null)), "the whole page shows")
    }

    @Test
    fun `time formats use local twelve and twenty four hour time`() {
        val selections = listOf(
            ReaderBarSelection(ReaderBarItem.TIME_12_HOUR, top),
            ReaderBarSelection(ReaderBarItem.TIME_24_HOUR, top),
        )
        fun at(hour: Int, minute: Int) =
            readerBarText(selections, top, ReaderBarValues(), LocalDateTime(2026, 12, 7, hour, minute))
        assertEquals("12:05am | 00:05", readerBarText(selections, top, ReaderBarValues(), midnight))
        assertEquals("12:00am | 00:00", at(0, 0))
        assertEquals("3:05am | 03:05", at(3, 5))
        assertEquals("11:59am | 11:59", at(11, 59))
        assertEquals("12:00pm | 12:00", at(12, 0))
        assertEquals("12:30pm | 12:30", at(12, 30))
        assertEquals("1:07pm | 13:07", at(13, 7))
        assertEquals("3:05pm | 15:05", at(15, 5))
        assertEquals("11:59pm | 23:59", at(23, 59))
    }

    @Test
    fun `chapter page reads Ch and book page reads Page`() {
        val selections = listOf(
            ReaderBarSelection(ReaderBarItem.CHAPTER_PAGE, top),
            ReaderBarSelection(ReaderBarItem.BOOK_PAGE, top),
        )
        val values = ReaderBarValues(chapterPage = 2, chapterPages = 8, bookPage = 157, bookPages = 313)
        assertEquals("Ch: 2 / 8 | Page: 157 / 313", readerBarText(selections, top, values, midnight))
    }

    @Test
    fun `chapter and book values have the requested labels`() {
        val selections = listOf(
            ReaderBarItem.BOOK_SERIES,
            ReaderBarItem.CHAPTER_TITLE,
            ReaderBarItem.CHAPTER_NUMBER,
            ReaderBarItem.BOOK_PAGE,
            ReaderBarItem.CHAPTER_PROGRESS,
        ).map { ReaderBarSelection(it, top) }
        val values = ReaderBarValues(
            bookSeries = "Series",
            chapterTitle = "A chapter",
            chapterNumber = 3,
            bookPage = 7,
            bookPages = 90,
            chapterProgress = 0.5,
        )
        assertEquals(
            "Series | A chapter | 3 | Page: 7 / 90 | 50%",
            readerBarText(selections, top, values, midnight),
        )
    }

    @Test
    fun `invalid page counts and nonfinite progress are unavailable`() {
        val selections = listOf(
            ReaderBarSelection(ReaderBarItem.BOOK_PAGE, top),
            ReaderBarSelection(ReaderBarItem.CHAPTER_PROGRESS, top),
        )
        assertEquals(
            "",
            readerBarText(selections, top, ReaderBarValues(bookPage = 2, bookPages = 1, chapterProgress = Double.NaN), midnight),
        )
    }

    @Test
    fun `bar sections borrow unused width and split constrained space fairly`() {
        assertEquals(listOf(10, 70, 20), allocateBarWidths(listOf(10, 200, 20), 100))
        assertEquals(listOf(33, 33, 34), allocateBarWidths(listOf(100, 100, 100), 100))
        assertEquals(listOf(10, 0, 20), allocateBarWidths(listOf(10, 0, 20), 100))
    }

    @Test
    fun `a gap stays free between neighbouring bar texts`() {
        // issue #695 — a long title between two short texts, and beside one.
        assertEquals(listOf(10, 46, 20), allocateBarWidths(listOf(10, 200, 20), 100, gap = 12))
        assertEquals(listOf(0, 68, 20), allocateBarWidths(listOf(0, 200, 20), 100, gap = 12))
        assertEquals(listOf(44, 0, 44), allocateBarWidths(listOf(200, 0, 200), 100, gap = 12))
        // Alone, it has the whole width; no room at all is no crash.
        assertEquals(listOf(0, 100, 0), allocateBarWidths(listOf(0, 200, 0), 100, gap = 12))
        assertEquals(listOf(0, 0, 0), allocateBarWidths(listOf(5, 5, 5), 10, gap = 12))
    }

    @Test
    fun `the middle bar text is centred unless a neighbour is in the way`() {
        assertEquals(40, barCenterStart(listOf(10, 20, 10), 100, gap = 12))
        assertEquals(0, barCenterStart(listOf(0, 68, 20), 100, gap = 12))
        assertEquals(22, barCenterStart(listOf(10, 46, 20), 100, gap = 12))
        assertEquals(52, barCenterStart(listOf(40, 20, 0), 100, gap = 12))
    }

    @Test
    fun `chapter positions use the next entry and the end of the book`() {
        val starts = listOf(1, 4, 8)
        val first = ReaderBarValues().withChapterPositions(0, starts, 2, 10)
        assertEquals(2, first.chapterPage)
        assertEquals(3, first.chapterPages)
        assertEquals(2.0 / 3.0, first.chapterProgress)
        val last = ReaderBarValues().withChapterPositions(2, starts, 10, 10)
        assertEquals(3, last.chapterPage)
        assertEquals(3, last.chapterPages)
        assertEquals(1.0, last.chapterProgress)
    }

    @Test
    fun `unknown or overlapping chapter boundaries do not invent page counts`() {
        val values = ReaderBarValues(chapterTitle = "Section")
        assertEquals(values, values.withChapterPositions(0, listOf(1, null, 8), 3, 10))
        assertEquals(values, values.withChapterPositions(0, listOf(1, 1, 8), 1, 10))
        assertEquals(values, values.withChapterPositions(1, listOf(1, 5), 4, 10))
    }

    @Test
    fun `unknown boundaries only hide chapters whose range is uncertain`() {
        val starts = listOf(1, 4, null, 8, 10)
        assertEquals(0, chapterIndexAtPosition(starts, 2))
        assertNull(chapterIndexAtPosition(starts, 5))
        assertEquals(3, chapterIndexAtPosition(starts, 8))
        assertEquals(4, chapterIndexAtPosition(starts, 11))
        assertNull(chapterIndexAtPosition(starts, null))
        assertNull(chapterIndexAtPosition(starts, 0))
    }

    @Test
    fun `a visible chapter is kept within its resource while the next answer is pending`() {
        val answer = EpubVisibleChapter("OEBPS/b.xhtml", 3)
        assertEquals(answer, answer.keptFor("OEBPS/b.xhtml"))
        assertEquals(answer, answer.keptFor("OEBPS/b.xhtml#section"))
        val withFragment = EpubVisibleChapter("OEBPS/b.xhtml#start", 3)
        assertEquals(withFragment, withFragment.keptFor("OEBPS/b.xhtml"))
        val unknown = EpubVisibleChapter("OEBPS/b.xhtml", null)
        assertEquals(unknown, unknown.keptFor("OEBPS/b.xhtml"))
    }

    @Test
    fun `a visible chapter is dropped after moving to another resource`() {
        val answer = EpubVisibleChapter("OEBPS/b.xhtml", 3)
        assertNull(answer.keptFor("OEBPS/c.xhtml"))
        assertNull(answer.keptFor("OEBPS/b.xhtml.bak"))
        assertNull(answer.keptFor(null))
        assertNull((null as EpubVisibleChapter?).keptFor("OEBPS/b.xhtml"))
    }

    @Test
    fun `epub chapter starts follow resource positions and leave additional fragments unresolved`() {
        val starts = epubChapterPositionStarts(
            listOf("a.xhtml#start", "b.xhtml#chapter", "b.xhtml#section", "c.xhtml", "missing.xhtml#id"),
            listOf("a.xhtml", "b.xhtml", "c.xhtml"),
            listOf(1, 5, 12),
        )
        assertEquals(listOf(1, 5, null, 12, null), starts)
        val firstChapter = ReaderBarValues().withChapterPositions(0, starts, 1, 20)
        assertEquals(1, firstChapter.chapterPage)
        assertEquals(4, firstChapter.chapterPages)
        assertNull(ReaderBarValues().withChapterPositions(1, starts, 5, 20).chapterPages)
    }
}
