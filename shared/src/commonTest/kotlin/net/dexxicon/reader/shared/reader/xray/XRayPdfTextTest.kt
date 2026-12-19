package net.dexxicon.reader.shared.reader.xray

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem

/** issue #811, part 4 — a PDF's pages as X-Ray reads them: grouped, cleaned, and exact to the page. */
class XRayPdfTextTest {
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "xray-pdf-test-${Random.nextLong().toULong()}"

    @AfterTest
    fun cleanUp() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    // A 31-page PDF: a cast list on page 1, then three chapters of ten pages. Every page but the
    // first of a chapter has the book's title on top; every page has its number at the bottom.
    private val outline = listOf("Cast of characters" to 1, "One" to 2, "Two" to 12, "Three" to 22)

    private fun page(n: Int): String = when {
        n == 1 -> "Cast of characters\nMara — the guide's daughter.\nTobin — a caravan hand.\nCaptain Orrin — leads the caravan.\n1"
        else -> {
            val header = if (n in listOf(2, 12, 22)) "Chapter ${(n - 2) / 10 + 1}" else "THE SALT ROAD"
            val body = (1..4).joinToString("\n") { "On page $n Mara walked with Tobin toward Kesh by the ${word(n, it)}, and later Mara rested." }
            "$header\r\n$body\r\n$n"
        }
    }

    /** A word of its own for each line of each page, so no two lines are alike. */
    private fun word(page: Int, line: Int): String = "w" + ('a' + page / 26) + ('a' + page % 26) + ('a' + line)

    private val reads = mutableListOf<Int>()
    private val pdf = XRayPdfText(31, outline) { n -> reads += n; page(n) }

    @Test
    fun pagesAreGroupedByChapterAndLongOnesCut() {
        assertEquals(listOf(1..1, 2..11, 12..21, 22..31), XRayPdfPages.groups(31, listOf(1, 2, 12, 22)))
        // No contents: parts of twenty pages.
        assertEquals(listOf(1..20, 21..40, 41..45), XRayPdfPages.groups(45, emptyList()))
        // A chapter of 45 pages is read in parts; an entry past the end, or twice, is ignored.
        assertEquals(listOf(1..4, 5..24, 25..44, 45..49, 50..50), XRayPdfPages.groups(50, listOf(5, 50, 5, 99)))
        assertEquals(emptyList(), XRayPdfPages.groups(0, listOf(1)))
        assertEquals("Pages 21–40", XRayPdfPages.label(21..40))
        assertEquals("Page 7", XRayPdfPages.label(7..7))
    }

    @Test
    fun linesAreTidiedAndCutWordsJoined() {
        assertEquals(
            listOf("Mara met Margaret at the well.", "Her song."),
            XRayPdfPages.lines("Mara  met Mar-\r\ngaret at the well.\r\n\r\n  Her song.  "),
        )
        // PDFium's mark for a hyphen that ends a line.
        assertEquals(listOf("Captain Orrin"), XRayPdfPages.lines("Captain Or\u0002\nrin"))
        // A dash before a capital stays a line of its own.
        assertEquals(listOf("North-", "East"), XRayPdfPages.lines("North-\nEast"))
    }

    @Test
    fun theTitleAndPageNumbersAlongTheEdgesAreLeftOut() {
        val pages = (2..11).map { XRayPdfPages.lines(page(it)) }
        val running = XRayPdfPages.runningLines(pages)
        assertEquals(setOf("the salt road"), running)
        val cleaned = XRayPdfPages.withoutRunning(pages[1], running)
        assertEquals(4, cleaned.size)
        assertTrue(cleaned.all { it.startsWith("On page 3") })
        // Too few pages to tell: only the page number goes.
        assertEquals(emptySet(), XRayPdfPages.runningLines(pages.take(2)))
        assertEquals(listOf("A line", "Another"), XRayPdfPages.withoutRunning(listOf("A line", "Another", "- 12 -"), emptySet()))
        assertEquals(listOf("Text"), XRayPdfPages.withoutRunning(listOf("xii", "Text", "Page 3 of 40"), emptySet()))
    }

    @Test
    fun pagesJoinWithWhereEachStarts() {
        val joined = XRayPdfPages.join(listOf(listOf("a", "b"), emptyList(), listOf("c")))
        assertEquals("a\nb\nc", joined.text)
        // The empty page starts where the next one does.
        assertEquals(listOf(0, 4, 4), joined.starts)
        assertEquals(listOf(0, 0, 1), XRayPdfPages.join(listOf(emptyList(), listOf("a"), emptyList())).starts)
    }

    @Test
    fun theHtmlGivesTheSameTextBack() {
        val text = "Mara & Tobin <then> Kesh\nCaptain Orrin — leads"
        assertEquals(text, XRayHtml.text(XRayPdfPages.html(text)))
        assertEquals(listOf("Mara & Tobin <then> Kesh", "Captain Orrin — leads"), XRayHtml.blocks(XRayPdfPages.html(text)).map { it.text })
    }

    @Test
    fun aScannedPdfHasNoTextToRead() = runTest {
        assertTrue(pdf.hasText())
        assertFalse(XRayPdfText(300, emptyList()) { "" }.hasText())
        assertFalse(XRayPdfText(300, emptyList()) { null }.hasText())
        // A typed title page alone doesn't count; text on most pages does.
        assertFalse(XRayPdfText(300, emptyList()) { if (it == 1) "A long title page with plenty of letters on it, and more." else "" }.hasText())
        assertEquals(12, XRayPdfPages.samplePages(300).size)
        assertEquals(listOf(1, 2, 3), XRayPdfPages.samplePages(3))
        assertEquals(1, XRayPdfPages.samplePages(300).first())
        assertEquals(300, XRayPdfPages.samplePages(300).last())
    }

    @Test
    fun aGroupsTextIsExactToThePage() = runTest {
        val files = pdf.files()
        assertEquals(4, files.size)
        assertEquals(XRayFile("pdf-pages:2-11", "application/pdf", 2, 10, "Pages 2–11"), files[1])
        assertEquals(listOf("Cast of characters", "One", "Two", "Three"), pdf.contents().map { it.title })
        assertEquals(files.map { it.href }, pdf.contents().map { it.href })
        val pages = assertNotNull(pdf.pages(files[1].href))
        assertEquals(10, pages.starts.size)
        val third = pages.text.substring(pages.starts[1], pages.starts[2])
        assertTrue(third.startsWith("On page 3 Mara"))
        assertFalse("SALT ROAD" in pages.text)
        assertFalse(Regex("(?m)^\\d+$").containsMatchIn(pages.text))
        // The pages either side were looked at too, for the lines along the edges.
        assertTrue(reads.containsAll(listOf(12, 13, 14)))
    }

    @Test
    fun aPdfIsReadWithMentionsOnTheirOwnPages() = runTest {
        val brain = PlainForTest()
        val engine = XRayEngine(brain, pdf, XRayStore(dir.toString(), Dispatchers.Unconfined), "s", "b", work = Dispatchers.Unconfined, now = { 0L })
        // The reader is on page 15: that page's piece is read first.
        val place = XRayPlace(XRayBook.pageHref(15), 0.0, 15, null)
        engine.run({ place }, MutableStateFlow(true))
        val first = brain.chunks.first()
        assertTrue(15 in first.firstPage..first.lastPage)
        val saved = assertNotNull(engine.saved.value)
        assertTrue(saved.finished)
        val book = assertNotNull(engine.book.value)
        val mara = saved.names.indexOfFirst { it.name == "Mara" }
        assertTrue(mara >= 0)
        // Eight Maras a page, each on its own page; the cast list's entry is from page 1.
        val byPage = saved.mentions.filter { it.name == mara }.groupBy { it.page }
        assertEquals((2..31).toList(), byPage.keys.sorted())
        assertTrue(byPage.all { (page, list) -> list.size == 8 && list.all { "page $page " in it.sentence } })
        assertEquals("the guide's daughter.", saved.fromBook.first { it.name == "Mara" }.text)
        assertEquals(1, saved.fromBook.first { it.name == "Mara" }.page)
        // No name from the running title.
        assertFalse(saved.names.any { "Salt" in it.name || "SALT" in it.name })

        val index = XRayIndex(saved, book)
        // Mentions by chapter, as the contents has them, and a jump goes to the page.
        val groups = index.mentionGroups(mara, 31)
        assertEquals(listOf("Chapter 4 · Three", "Chapter 3 · Two", "Chapter 2 · One"), groups.map { it.heading })
        val row = groups.last().rows.last()
        assertEquals(2, row.page)
        val position = Json.parseToJsonElement(assertNotNull(row.locatorJson)).jsonObject["locations"]!!.jsonObject["position"]!!.jsonPrimitive.int
        assertEquals(2, position)
        // A PDF's pages are exact: on page 5, nothing from page 6 on (an EPUB allows one page more).
        assertTrue(book.exactPages)
        assertEquals((2..5).toList(), index.mentionsUpTo(mara, 5).map { it.page }.distinct())
    }

    @Test
    fun thePageAReaderIsOnFindsItsGroup() {
        val book = XRayBook(
            listOf(XRayFile("pdf-pages:1-10", "application/pdf", 1, 10, "Pages 1–10"), XRayFile("pdf-pages:11-20", "application/pdf", 11, 10, "Pages 11–20")),
            emptyList(),
        )
        assertEquals(0, book.fileOf(XRayBook.pageHref(10)))
        assertEquals(1, book.fileOf(XRayBook.pageHref(11)))
        assertEquals(null, book.fileOf(XRayBook.pageHref(21)))
        // No contents: the group's own label heads its mentions.
        assertEquals("Pages 11–20", book.heading(1))
        // Proportional until the text is read; then exact.
        assertEquals(16, book.pageAt(1, 500, 1000))
        book.setPageStarts(1, listOf(0, 10, 20, 30, 40, 50, 60, 70, 80, 90))
        assertEquals(12, book.pageAt(1, 15, 100))
        assertEquals(20, book.pageAt(1, 95, 100))
        assertEquals(30, book.offsetOfPage(1, 14))
        assertEquals(null, book.offsetOfPage(0, 3))
    }

    @Test
    fun aPlaceWithNoChapterIsSaidPlainly() {
        assertEquals("First seen on page 12", XRayText.firstSeen(null, 12))
        assertEquals("Back to page 12", XRayText.backTo(null, 12))
        assertEquals("Back to The Harbour, page 12", XRayText.backTo(null, 12, "The Harbour"))
    }

    private class PlainForTest : XRayBrain {
        val chunks = mutableListOf<XRayChunk>()
        override val id = "test"
        override val chunkChars = 1_000
        override val summaries = false
        override suspend fun read(chunk: XRayChunk, known: List<XRayKnown>): XRayRead {
            chunks += chunk
            return XRayRead(XRayNameFinder.find(chunk.text))
        }
        override suspend fun summary(name: String, kind: XRayKind, notes: List<XRayNote>): XRaySummary? = null
    }
}
