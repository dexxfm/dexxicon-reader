package net.dexxicon.reader.shared.reader.xray

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #811 — what the card and the lists show: only from the pages up to the reader's. */
class XRayIndexTest {
    private val book = XRayBook(
        files = listOf(
            XRayFile("cast.xhtml", "application/xhtml+xml", firstPage = 1, pages = 2),
            XRayFile("ch1.xhtml", "application/xhtml+xml", firstPage = 3, pages = 50),
            XRayFile("ch2.xhtml", "application/xhtml+xml", firstPage = 53, pages = 50),
        ),
        contents = listOf(
            XRayContentsEntry("Cast of characters", "cast.xhtml"),
            XRayContentsEntry("The Harbour", "ch1.xhtml"),
            XRayContentsEntry("The First Well", "ch2.xhtml"),
        ),
    )

    private val names = listOf(
        XRayName("Mara", XRayKind.PERSON),
        XRayName("Tobin", XRayKind.PERSON),
        XRayName("Kesh", XRayKind.PLACE),
        XRayName("Hessa", XRayKind.PERSON),
    )

    private fun m(name: Int, chapter: Int, offset: Int, page: Int) =
        XRayMention(name, chapter, chunk = 0, offset = offset, page = page, sentence = "${names[name].name} at $page.")

    private val saved = XRaySaved(
        book = book.signature,
        lengths = mapOf(1 to 10_000, 2 to 10_000),
        names = names,
        mentions = listOf(
            m(0, 1, 100, 4), m(1, 1, 150, 4), m(0, 1, 2000, 12), m(1, 1, 2100, 12),
            m(0, 2, 50, 54), m(2, 2, 60, 54), m(0, 2, 5000, 80),
            // Hessa only comes up later in the book.
            m(3, 2, 9000, 99),
        ),
        fromBook = listOf(
            XRayBookEntry("Mara", "The guide's daughter.", "Cast of characters", chapter = 0, offset = 10, page = 1),
        ),
        yourNotes = mapOf("Tobin" to "Talks a lot"),
    )

    private val index = XRayIndex(saved, book)

    @Test
    fun theCardCountsOnlyMentionsUpToThePage() {
        val card = assertNotNull(index.card(0, page = 12))
        assertEquals(2, card.mentions)
        assertEquals("The Harbour, page 4", card.firstSeen?.place)
        assertEquals("Mara at 4.", card.firstSeen?.sentence)
        assertEquals("The guide's daughter.", card.fromBook?.text)
        assertEquals("Cast of characters, page 1", card.fromBook?.source)
    }

    @Test
    fun theNextPageCountsAsOnScreen() {
        assertEquals(1, index.card(0, page = 3)?.mentions)
        assertEquals(0, index.card(0, page = 2)?.mentions)
    }

    @Test
    fun aNameNotYetMetHasNoFirstSeen() {
        val card = assertNotNull(index.card(3, page = 20))
        assertNull(card.firstSeen)
        assertEquals(0, card.mentions)
    }

    @Test
    fun oftenWithListsNamesNearbyMostFirst() {
        assertEquals(listOf("Tobin", "Kesh"), index.oftenWith(0, page = 60))
        assertEquals(listOf("Tobin"), index.oftenWith(0, page = 20))
    }

    @Test
    fun theReadersNoteIsOnTheCard() {
        assertEquals("Talks a lot", index.card(1, page = 20)?.yourNote)
    }

    @Test
    fun mentionsAreNewestFirstByChapter() {
        val groups = index.mentionGroups(0, page = 100)
        assertEquals(listOf("Chapter 3 · The First Well", "Chapter 2 · The Harbour"), groups.map { it.heading })
        assertEquals(listOf(80, 54), groups.first().rows.map { it.page })
        assertEquals(listOf(12, 4), groups.last().rows.map { it.page })
    }

    @Test
    fun allNamesAreByKindMostMentionedFirstAndOnlyThoseMet() {
        val groups = index.allNames(page = 60)
        assertEquals(listOf(XRayKind.PERSON, XRayKind.PLACE), groups.map { it.kind })
        assertEquals(listOf("Mara", "Tobin"), groups.first().rows.map { it.name })
        assertEquals(listOf(3, 2), groups.first().rows.map { it.mentions })
        // The cast list says what Mara is; Tobin gets where he was first seen.
        assertEquals("The guide's daughter.", groups.first().rows.first().line)
        assertEquals("First seen The Harbour, page 4", groups.first().rows[1].line)
        assertEquals(3, index.count(page = 60))
    }

    @Test
    fun aSelectionIsMatchedToAName() {
        assertEquals(0, index.nameOf("Mara"))
        assertEquals(0, index.nameOf("mara,"))
        assertEquals(0, index.nameOf("Mara’s"))
        assertNull(index.nameOf("Marab"))
    }

    @Test
    fun theUnderlinesAreThoseOfTheFileOnScreen() {
        val marks = index.marks(2)
        assertEquals(4, marks.size)
        assertEquals(0, XRayIndex.nameOfMark(marks.first().id))
        assertTrue("\"href\":\"ch2.xhtml\"" in marks.first().locatorJson)
    }

    @Test
    fun notesForASummaryAreOnlyFromPagesBeforeTheReaders() {
        val notes = listOf(XRayNote(0, 10, "a"), XRayNote(0, 40, "b"), XRayNote(1, 5, "c"), XRayNote(0, 3, "d"))
        assertEquals(listOf("d", "a"), XRaySpoilers.notesBefore(notes, 0, page = 20).map { it.text })
    }
}

class XRayTextTest {
    @Test
    fun chapterHeadingsReadNaturally() {
        assertEquals("Chapter 3 · The Second Well", XRayText.chapterHeading(3, "The Second Well"))
        assertEquals("Chapter 3: The Well", XRayText.chapterHeading(3, "Chapter 3: The Well"))
        assertEquals("3  The Second Well", XRayText.chapterHeading(4, "3  The Second Well"))
        assertEquals("Chapter 3", XRayText.chapterHeading(3, null))
    }

    @Test
    fun countsAreWords() {
        assertEquals("once", XRayText.times(1))
        assertEquals("twice", XRayText.times(2))
        assertEquals("48 times", XRayText.times(48))
        assertEquals("1 mention".substringAfter(' '), XRayText.mentionCount(1))
        assertEquals("mentions", XRayText.mentionCount(4))
    }

    @Test
    fun labelsMatchTheMockups() {
        assertEquals("People (9)", XRayText.tab(XRayKind.PERSON, 9))
        assertEquals("Back to Chapter 3, page 112", XRayText.backTo(3, 112))
        assertEquals("Back to 1. The Harbour, page 2", XRayText.backTo(2, 2, "1. The Harbour"))
        assertEquals("First seen The Harbour, page 2", XRayText.firstSeen(2, 2, "The Harbour"))
        assertEquals("Page 4", XRayText.place(null, 4, " "))
        assertEquals("48 before your page · newest first", XRayText.mentionsSubtitle(48))
        assertEquals("X-Ray is reading the book · 34%", XRayText.reading(pageReady = true, percent = 34))
        assertEquals("X-Ray is reading your page", XRayText.reading(pageReady = false, percent = 0))
        assertEquals("The Salt Road · names before your page", XRayText.allNamesSubtitle("The Salt Road"))
        assertEquals("Most mentioned first.", XRayText.allNamesFooter(sortedByAi = false))
    }
}
