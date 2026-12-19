package net.dexxicon.reader.shared.reader

import net.dexxicon.reader.shared.reader.ReaderNavTab.BOOKMARKS
import net.dexxicon.reader.shared.reader.ReaderNavTab.CHAPTERS
import net.dexxicon.reader.shared.reader.ReaderNavTab.HIGHLIGHTS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #828 — the one sheet for Chapters, Bookmarks and Highlights, and the top bar's room. */
class ReaderNavTest {
    @Test
    fun `an EPUB has all three tabs and a PDF has no highlights`() {
        assertEquals(listOf(CHAPTERS, BOOKMARKS, HIGHLIGHTS), ReaderNav.EPUB_TABS)
        assertEquals(listOf(CHAPTERS, BOOKMARKS), ReaderNav.PDF_TABS)
    }

    @Test
    fun `counts show in parentheses and Chapters has none`() {
        assertEquals("Chapters", ReaderNav.label(CHAPTERS, bookmarks = 3, highlights = 12))
        assertEquals("Bookmarks (3)", ReaderNav.label(BOOKMARKS, bookmarks = 3, highlights = 12))
        assertEquals("Highlights (12)", ReaderNav.label(HIGHLIGHTS, bookmarks = 3, highlights = 12))
        assertEquals("Bookmarks (0)", ReaderNav.label(BOOKMARKS, bookmarks = 0, highlights = 0))
    }

    @Test
    fun `the first time a book opens the sheet it is on Chapters`() {
        assertEquals(CHAPTERS, ReaderNav.opening(ReaderNav.EPUB_TABS, last = null, hasChapters = true))
        assertEquals(CHAPTERS, ReaderNav.opening(ReaderNav.PDF_TABS, last = null, hasChapters = true))
    }

    @Test
    fun `the sheet opens on the tab last used`() {
        assertEquals(HIGHLIGHTS, ReaderNav.opening(ReaderNav.EPUB_TABS, last = HIGHLIGHTS, hasChapters = true))
        assertEquals(BOOKMARKS, ReaderNav.opening(ReaderNav.EPUB_TABS, last = BOOKMARKS, hasChapters = true))
        assertEquals(BOOKMARKS, ReaderNav.opening(ReaderNav.PDF_TABS, last = BOOKMARKS, hasChapters = true))
    }

    @Test
    fun `a PDF with no chapter list opens on Bookmarks`() {
        assertEquals(BOOKMARKS, ReaderNav.opening(ReaderNav.PDF_TABS, last = null, hasChapters = false))
        assertEquals(BOOKMARKS, ReaderNav.opening(ReaderNav.PDF_TABS, last = CHAPTERS, hasChapters = false))
    }

    @Test
    fun `a tab the sheet does not have falls back to Chapters`() {
        assertEquals(CHAPTERS, ReaderNav.opening(ReaderNav.PDF_TABS, last = HIGHLIGHTS, hasChapters = true))
        assertEquals(BOOKMARKS, ReaderNav.opening(ReaderNav.PDF_TABS, last = HIGHLIGHTS, hasChapters = false))
    }

    @Test
    fun `each book remembers its own tab`() {
        val memory = ReaderNavMemory()
        assertNull(memory.last("server/one"))
        memory.used("server/one", HIGHLIGHTS)
        memory.used("server/two", BOOKMARKS)
        assertEquals(HIGHLIGHTS, memory.last("server/one"))
        assertEquals(BOOKMARKS, memory.last("server/two"))
        memory.used("server/one", CHAPTERS)
        assertEquals(CHAPTERS, memory.last("server/one"))
    }

    @Test
    fun `the old six tool bar keeps its narrow screen rules`() {
        assertTrue(ReaderToolFit.compactBack(tools = 6, widthDp = 399f))
        assertFalse(ReaderToolFit.compactBack(tools = 6, widthDp = 400f))
        assertTrue(ReaderToolFit.smallTools(tools = 6, widthDp = 359f))
        assertFalse(ReaderToolFit.smallTools(tools = 6, widthDp = 360f))
    }

    @Test
    fun `four or five tools keep the full BACK pill on a 360dp phone`() {
        for (tools in 3..5) {
            assertFalse(ReaderToolFit.compactBack(tools, widthDp = 360f), "$tools tools")
            assertFalse(ReaderToolFit.smallTools(tools, widthDp = 360f), "$tools tools")
        }
    }

    @Test
    fun `five tools still fall back on a very narrow screen`() {
        assertTrue(ReaderToolFit.compactBack(tools = 5, widthDp = 320f))
        assertTrue(ReaderToolFit.smallTools(tools = 5, widthDp = 300f))
    }
}
