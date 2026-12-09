package net.dexxicon.reader.shared.reader

import kotlinx.datetime.LocalDateTime
import net.dexxicon.reader.core.datastore.ReaderBarItem
import net.dexxicon.reader.core.datastore.ReaderBarLocation
import net.dexxicon.reader.core.datastore.ReaderBarSelection
import net.dexxicon.reader.shared.reader.epub.epubChapterPositionStarts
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
        assertEquals("A book | One, Two | Chapter: 2 / 8 | 26%", readerBarText(selections, top, values, midnight))
        assertEquals("", readerBarText(selections, ReaderBarLocation.BOTTOM_LEFT, values, midnight))
    }

    @Test
    fun `time formats use local twelve and twenty four hour time`() {
        val selections = listOf(
            ReaderBarSelection(ReaderBarItem.TIME_12_HOUR, top),
            ReaderBarSelection(ReaderBarItem.TIME_24_HOUR, top),
        )
        assertEquals("12:05 am | 00:05", readerBarText(selections, top, ReaderBarValues(), midnight))
        assertEquals(
            "01:07 pm | 13:07",
            readerBarText(selections, top, ReaderBarValues(), LocalDateTime(2026, 12, 7, 13, 7)),
        )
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
