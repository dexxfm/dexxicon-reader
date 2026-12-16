package net.dexxicon.reader.core.common.ebook

import org.w3c.dom.Element
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** issue #620 — MOBI 6, KF8 (AZW3) and combined files to EPUB, from made-up sample books. */
class MobiConverterTest {
    private fun convert(name: String): Epub = Epub(EbookConverter.convert(sample(name))).also { it.assertValid() }

    @Test
    fun `MOBI 6 - text, metadata, cover, pictures, pages and contents`() {
        val epub = convert("sample-mobi6.mobi")
        assertEquals(listOf("Lamp Room Fixture"), epub.metadata("title"))
        assertEquals(listOf("Ada Keeper"), epub.metadata("creator"))
        assertEquals(listOf("en"), epub.metadata("language"))
        assertTrue(epub.text("OEBPS/content.opf").contains("content=\"mobi 1\""))
        // A cover page first, then the three chapters the book's page breaks make (and its own contents page).
        assertEquals(EpubWriter.COVER_PAGE, epub.spine.first())
        assertTrue(epub.spine.size >= 4, "pages: ${epub.spine}")
        val cover = epub.manifest.values.single { it.third.contains("cover-image") }
        assertEquals("image/jpeg", cover.second)
        assertTrue(epub.allText.contains("Line 0 of the chapter one"))
        assertTrue(epub.allText.contains("Line 7 of the chapter three"))
        assertTrue(epub.allText.contains("an ampersand & a quote “like this”"))
        // The picture in chapter two.
        val chapterTwo = epub.spine.first { epub.xml("OEBPS/$it").documentElement.textContent.contains("chapter two") }
        val img = epub.xml("OEBPS/$chapterTwo").getElementsByTagNameNS("*", "img").item(0) as Element
        assertTrue(img.getAttribute("src").startsWith("image"), "picture src ${img.getAttribute("src")}")
        // Contents from the book's index.
        assertEquals(listOf("Chapter One", "Chapter Two", "Chapter Three"), epub.toc.map { it.second }.take(3))
        // A chapter that starts its page is linked as the page; a mark inside one keeps its anchor.
        assertTrue(epub.toc.take(3).none { it.third.contains('#') }, "contents: ${epub.toc}")
        assertTrue(epub.toc[3].third.contains('#'), "contents: ${epub.toc}")
    }

    @Test
    fun `MOBI 6 - filepos links become links to the right page and anchor`() {
        val epub = convert("sample-mobi6.mobi")
        val (page, link) = links(epub).first { it.second.textContent == "the third chapter mark" }
        val href = link.getAttribute("href")
        val target = href.substringBefore('#')
        val id = href.substringAfter('#')
        assertTrue(target.isNotEmpty() && target != page, "links to another page: $href")
        val doc = epub.xml("OEBPS/$target")
        assertTrue(doc.documentElement.textContent.contains("This is the third chapter mark"))
        assertTrue(elementsWithId(doc).contains(id), "$target has id $id")
    }

    @Test
    fun `KF8 - parts, styles, pictures, kindle pos links and contents`() {
        val epub = convert("sample-kf8.azw3")
        assertTrue(epub.text("OEBPS/content.opf").contains("content=\"kf8 1\""))
        assertEquals(listOf("Lamp Room Fixture"), epub.metadata("title"))
        assertTrue(epub.allText.contains("Line 9 of the chapter two"))
        // The publisher's style sheet is a file every page links to.
        val css = epub.entries.keys.filter { it.endsWith(".css") }
        assertTrue(css.isNotEmpty(), "style sheets: ${epub.entries.keys}")
        assertTrue(epub.text(css.first()).contains("text-indent") || epub.text(css.first()).isNotBlank())
        assertTrue(epub.entries.keys.any { it.endsWith(".png") }, "the PNG picture is kept")
        val (page, link) = links(epub).first { it.second.textContent == "the third chapter mark" }
        val href = link.getAttribute("href")
        assertTrue(!href.startsWith("kindle:"), "kindle: link rewritten: $href")
        val target = href.substringBefore('#').ifEmpty { page }
        val doc = epub.xml("OEBPS/$target")
        val id = href.substringAfter('#', "")
        assertTrue(id.isNotEmpty() && elementsWithId(doc).contains(id), "$target has id $id")
        assertEquals("This is the third chapter mark.", elementById(doc, id)?.textContent)
        val labels = epub.toc.map { it.second }
        assertEquals(listOf("Chapter One", "Chapter Two", "Chapter Three"), labels.filter { it.startsWith("Chapter") }, "contents: $labels")
        for ((_, _, tocHref) in epub.toc) assertTrue(tocHref.contains("#") || tocHref.endsWith(".xhtml"))
    }

    @Test
    fun `a combined file is read from its KF8 part`() {
        val epub = convert("sample-combined.mobi")
        assertTrue(epub.text("OEBPS/content.opf").contains("content=\"kf8 1\""))
        assertTrue(epub.allText.contains("Line 0 of the chapter one"))
    }

    @Test
    fun `conversion is deterministic`() {
        for (name in listOf("sample-mobi6.mobi", "sample-kf8.azw3", "sample-combined.mobi", "sample.fb2")) {
            assertContentEquals(EbookConverter.convert(sample(name)), EbookConverter.convert(sample(name)), name)
        }
    }

    @Test
    fun `copy-protected files are refused`() {
        // An encryption type in the PalmDOC header.
        val encrypted = sample("sample-mobi6.mobi").withU16(recordStart(sample("sample-mobi6.mobi"), 0) + 12, 2)
        assertFailsWith<EbookException.CopyProtected> { EbookConverter.convert(encrypted) }
        // The KF8 part of a combined file protected on its own.
        val combined = sample("sample-combined.mobi")
        val boundary = (0 until u16(combined, 76)).first { String(combined, recordStart(combined, it), 8, Charsets.ISO_8859_1) == "BOUNDARY" }
        val kf8Protected = combined.withU16(recordStart(combined, boundary + 1) + 12, 1)
        assertFailsWith<EbookException.CopyProtected> { EbookConverter.convert(kf8Protected) }
        // DRM records named in the MOBI header.
        assertFailsWith<EbookException.CopyProtected> {
            EbookConverter.convert(MobiBuilder.palmDoc("<html><body><p>x</p></body></html>", drmCount = 1))
        }
        assertEquals("This book is copy-protected, so the app can't open it.", EbookException.CopyProtected().userMessage)
    }

    @Test
    fun `other Kindle formats and junk are refused plainly`() {
        assertFailsWith<EbookException.Unsupported> { EbookConverter.convert("êDRMIONî and more".toByteArray(Charsets.ISO_8859_1)) }
        assertFailsWith<EbookException.Unsupported> { EbookConverter.convert(ByteArray(200) { 7 }) }
        val truncated = sample("sample-kf8.azw3").copyOf(4000)
        assertFailsWith<EbookException> { EbookConverter.convert(truncated) }
    }

    @Test
    fun `a built MOBI 6 - pagebreaks, messy HTML and links across pages`() {
        val html = "<html><head><guide><reference type=\"toc\" title=\"Contents\" filepos=0000000000 /></guide></head><body>" +
            "<p width=\"2em\">First <a filepos=\"0000000XXX\">to the end</a> <b>bold<i>both</b> unclosed" +
            "<p>Second &amp; &eacute;t&eacute; &#x201C;q&#8221; <font size=3>big" +
            "<mbp:pagebreak/><h2>Later</h2><p id=end>The end.</p><img recindex=00009></body></html>"
        val target = html.indexOf("<h2>Later")
        val fixed = html.replace("0000000XXX", target.toString().padStart(10, '0'))
        val epub = Epub(EbookConverter.convert(MobiBuilder.palmDoc(fixed))).also { it.assertValid() }
        assertEquals(2, epub.spine.size)
        assertTrue(epub.allText.contains("Second & été “q” big"))
        val (_, link) = links(epub).first { it.second.textContent == "to the end" }
        assertTrue(link.getAttribute("href").startsWith(epub.spine[1] + "#filepos$target"), link.getAttribute("href"))
        // A picture that isn't in the file is left out rather than left broken.
        assertEquals(0, epub.xml("OEBPS/${epub.spine[1]}").getElementsByTagNameNS("*", "img").length)
        val first = epub.xml("OEBPS/${epub.spine[0]}")
        val p = first.getElementsByTagNameNS("*", "p").item(0) as Element
        assertEquals("text-indent: 2em", p.getAttribute("style"))
    }

    private fun links(epub: Epub): List<Pair<String, Element>> = epub.spine.flatMap { page ->
        val nodes = epub.xml("OEBPS/$page").getElementsByTagNameNS("*", "a")
        (0 until nodes.length).map { page to nodes.item(it) as Element }
    }

    private fun elementsWithId(doc: org.w3c.dom.Document): Set<String> {
        val all = doc.getElementsByTagNameNS("*", "*")
        return (0 until all.length).mapNotNull { (all.item(it) as Element).getAttribute("id").takeIf { id -> id.isNotEmpty() } }.toSet()
    }

    private fun elementById(doc: org.w3c.dom.Document, id: String): Element? {
        val all = doc.getElementsByTagNameNS("*", "*")
        return (0 until all.length).map { all.item(it) as Element }.firstOrNull { it.getAttribute("id") == id }
    }

    private fun u16(b: ByteArray, at: Int) = ((b[at].toInt() and 0xFF) shl 8) or (b[at + 1].toInt() and 0xFF)

    private fun recordStart(b: ByteArray, index: Int): Int {
        val at = 78 + 8 * index
        return ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)
    }

    private fun ByteArray.withU16(at: Int, value: Int): ByteArray = copyOf().also {
        it[at] = (value shr 8).toByte()
        it[at + 1] = value.toByte()
    }
}
