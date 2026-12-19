package net.dexxicon.reader.shared.reader.xray

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #811 — a book file's text, how it's cut into chunks, and the book's own cast list. */
class XRayHtmlTest {
    @Test
    fun textDropsTagsAndDecodesEntities() {
        val html = "<html><head><title>T</title><style>p{}</style></head><body><p>Mara &amp; Tobin&#8217;s map&nbsp;!</p><script>x()</script></body></html>"
        assertEquals("Mara & Tobin’s map !", XRayHtml.text(html))
    }

    @Test
    fun blocksThatRunTogetherAreOnLinesOfTheirOwn() {
        val html = "<body><h1>1. The Harbour</h1><p>Mara had never seen the sea.</p><p>Tobin<br/>laughed.</p></body>"
        assertEquals("1. The Harbour\nMara had never seen the sea.\nTobin\nlaughed.", XRayHtml.text(html))
        val text = XRayHtml.text(html)
        XRayHtml.blocks(html).forEach { block -> assertTrue(text.startsWith(block.text, block.offset)) }
    }

    @Test
    fun blocksPointAtTheirTextInTheWholeText() {
        val html = "<body>\n  <h1>Cast of characters</h1>\n  <p>Mara — the guide's daughter.</p>\n  <p>Tobin: a caravan hand.</p>\n</body>"
        val text = XRayHtml.text(html)
        val blocks = XRayHtml.blocks(html)
        assertEquals(listOf("Cast of characters", "Mara — the guide's daughter.", "Tobin: a caravan hand."), blocks.map { it.text })
        blocks.forEach { block -> assertTrue(text.startsWith(block.text.take(4), block.offset)) }
    }

    @Test
    fun aDefinitionListJoinsTermAndMeaning() {
        val html = "<dl><dt>Saltway</dt><dd>The road across the flats.</dd></dl>"
        assertEquals(listOf("Saltway: The road across the flats."), XRayHtml.blocks(html).map { it.text })
    }
}

class XRayChunksTest {
    private val text = buildString {
        repeat(40) { append("Paragraph $it has a few words in it. And a second sentence.\n") }
    }

    @Test
    fun chunksCoverTheTextInOrderAndKeepToTheSize() {
        val ranges = XRayChunks.split(text, 500)
        assertTrue(ranges.size > 1)
        assertEquals(0, ranges.first().first)
        assertEquals(text.length - 1, ranges.last().last)
        ranges.zipWithNext { a, b -> assertEquals(a.last + 1, b.first) }
        ranges.forEach { assertTrue(it.last - it.first + 1 <= 500) }
    }

    @Test
    fun chunksEndAtTheEndOfAParagraph() {
        XRayChunks.split(text, 500).dropLast(1).forEach { assertEquals('\n', text[it.last]) }
    }

    @Test
    fun theChunkOfAnOffsetIsFound() {
        val ranges = XRayChunks.split(text, 500)
        assertEquals(0, XRayChunks.at(ranges, 0))
        assertEquals(1, XRayChunks.at(ranges, ranges[1].first))
        assertEquals(ranges.lastIndex, XRayChunks.at(ranges, text.length + 10))
    }

    @Test
    fun aShortTextIsOneChunkAndBlankTextNone() {
        assertEquals(listOf(0..4), XRayChunks.split("Hello", 500))
        assertTrue(XRayChunks.split("   \n ", 500).isEmpty())
    }
}

class XRayCastListTest {
    @Test
    fun castAndGlossaryTitlesAreKnown() {
        assertEquals(XRayKind.PERSON, XRayCastList.sectionKind("Cast of Characters"))
        assertEquals(XRayKind.PERSON, XRayCastList.sectionKind("Dramatis Personae"))
        assertEquals(XRayKind.PERSON, XRayCastList.sectionKind("Characters"))
        assertEquals(XRayKind.NAME, XRayCastList.sectionKind("Glossary"))
        assertNull(XRayCastList.sectionKind("Chapter 1: The Harbour"))
        assertNull(XRayCastList.sectionKind("The Characters of the Road Ahead and Their Many Troubles"))
    }

    @Test
    fun anEntryIsANameThenWhatItIs() {
        assertEquals("Mara" to "the guide's daughter.", XRayCastList.parse("Mara — the guide's daughter.", XRayKind.PERSON))
        assertEquals("Captain Orrin" to "leads the caravan", XRayCastList.parse("Captain Orrin: leads the caravan", XRayKind.PERSON))
        assertEquals("Mr. Venn" to "a trader", XRayCastList.parse("Mr. Venn - a trader", XRayKind.PERSON))
        assertEquals("Captain Orrin" to "leads the caravan.", XRayCastList.parse("Captain Orrin — leads the caravan.", XRayKind.PERSON))
        assertEquals("Ilse" to "a trader, from Kesh.", XRayCastList.parse("Ilse — a trader, from Kesh.", XRayKind.PERSON))
    }

    @Test
    fun aLineThatIsNotAnEntryIsLeftOut() {
        assertNull(XRayCastList.parse("In order of appearance", XRayKind.PERSON))
        assertNull(XRayCastList.parse("Cast of characters", XRayKind.PERSON))
        assertNull(XRayCastList.parse("the ones who walk — and the ones who ride", XRayKind.PERSON))
    }

    @Test
    fun aGlossaryTermMayBeLowerCase() {
        assertEquals("salt guild" to "the merchants who run the road", XRayCastList.parse("salt guild: the merchants who run the road", XRayKind.NAME))
    }

    @Test
    fun theEntryForANameIsFoundByWholeWord() {
        val entries = listOf(
            entry("Captain Orrin", "Leads the caravan."),
            entry("Mara", "The guide's daughter."),
        )
        assertEquals("The guide's daughter.", XRayCastList.entryFor("Mara", entries)?.text)
        assertEquals("Leads the caravan.", XRayCastList.entryFor("Orrin", entries)?.text)
        assertNull(XRayCastList.entryFor("Ma", entries))
    }

    private fun entry(name: String, text: String) =
        XRayBookEntry(name = name, text = text, section = "Cast of characters", chapter = 0, offset = 0, page = 1)
}

class XRayMentionsTest {
    private val book = XRayBook(listOf(XRayFile("ch1.xhtml", "application/xhtml+xml", firstPage = 1, pages = 10)), emptyList())

    @Test
    fun aLongerNameWinsAndANameIsAWholeWord() {
        val text = "Mara Venn met Mara. Maradon was a town."
        val names = listOf(XRayName("Mara", XRayKind.PERSON), XRayName("Mara Venn", XRayKind.PERSON))
        val mentions = XRayMentions.find(text, text.indices, names, book, 0, 0)
        assertEquals(listOf(1, 0), mentions.map { it.name })
        assertEquals(listOf(0, 14), mentions.map { it.offset })
    }

    @Test
    fun aCaselessNameMatchesAnyCaseAndKeepsHowItWasWritten() {
        val text = "The Salt Guild sent a letter. The salt guild paid."
        val mentions = XRayMentions.find(text, text.indices, listOf(XRayName("salt guild", XRayKind.NAME, caseless = true)), book, 0, 0)
        assertEquals(2, mentions.size)
        assertEquals("Salt Guild", mentions.first().text)
        assertNull(mentions.last().text)
    }

    @Test
    fun aMentionKeepsItsPageAndSentence() {
        val text = "First line here. Then Mara came. " + "x ".repeat(400)
        val mention = XRayMentions.find(text, text.indices, listOf(XRayName("Mara", XRayKind.PERSON)), book, 0, 0).single()
        assertEquals(1, mention.page)
        assertTrue("Then Mara came." in mention.sentence)
        assertNotNull(mention.before)
    }
}
