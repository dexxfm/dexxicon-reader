package net.dexxicon.reader.core.common.ebook

import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** issue #620 — FictionBook 2 to EPUB. */
class Fb2ConverterTest {
    private val png = Base64.getEncoder().encodeToString(
        // A 1x1 PNG.
        Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="),
    ).chunked(20).joinToString("\n")

    /** A made-up Russian FictionBook with nested sections, a poem, a note and pictures. */
    private fun book(encoding: String) = """<?xml version="1.0" encoding="$encoding"?>
<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
<description>
  <title-info>
    <genre>sf</genre>
    <author><first-name>Анна</first-name><last-name>Смотрителева</last-name></author>
    <book-title>Маяк у гавани</book-title>
    <annotation><p>Короткая <emphasis>выдуманная</emphasis> книга.</p></annotation>
    <coverpage><image l:href="#cover.png"/></coverpage>
    <lang>ru</lang>
  </title-info>
  <document-info><id>lamp-620</id></document-info>
</description>
<body>
  <title><p>Маяк у гавани</p></title>
  <epigraph><p>Свет для кораблей.</p><text-author>Смотритель</text-author></epigraph>
  <section id="part1">
    <title><p>Часть первая</p></title>
    <section>
      <title><p>Глава 1</p></title>
      <p>Смотритель считал корабли<a l:href="#n1" type="note">[1]</a>.</p>
      <empty-line/>
      <image l:href="#pic.png"/>
      <poem><stanza><v>Огонь горит,</v><v>волна шумит.</v></stanza></poem>
      <p>Ссылка на <a l:href="#ch2">вторую главу</a>.</p>
    </section>
    <section id="ch2">
      <title><p>Глава 2</p></title>
      <p>Вторая глава &amp; конец.</p>
      <table><tr><th>Корабль</th><td colspan="2">1000</td></tr></table>
    </section>
  </section>
</body>
<body name="notes">
  <title><p>Примечания</p></title>
  <section id="n1"><title><p>1</p></title><p>Тысяча кораблей.</p></section>
</body>
<binary id="cover.png" content-type="image/png">$png</binary>
<binary id="pic.png" content-type="image/png">$png</binary>
</FictionBook>
"""

    private fun convert(bytes: ByteArray) = Epub(EbookConverter.convert(bytes)).also { it.assertValid() }

    private fun checkRussianBook(epub: Epub) {
        assertEquals(listOf("Маяк у гавани"), epub.metadata("title"))
        assertEquals(listOf("Анна Смотрителева"), epub.metadata("creator"))
        assertEquals(listOf("ru"), epub.metadata("language"))
        assertEquals(listOf("urn:fb2:lamp-620"), epub.metadata("identifier"))
        assertTrue(epub.allText.contains("Смотритель считал корабли"))
        assertTrue(epub.allText.contains("Вторая глава & конец."))
        assertEquals(EpubWriter.COVER_PAGE, epub.spine.first())
        assertEquals("notes.xhtml", epub.spine.last())
        // Contents nest as the sections do, and the notes come last.
        assertEquals(
            listOf(0 to "Часть первая", 1 to "Глава 1", 1 to "Глава 2", 0 to "Примечания"),
            epub.toc.map { it.first to it.second },
        )
        // The note link points at an aside on the notes page and says it's a note.
        val notePage = epub.spine.first { epub.xml("OEBPS/$it").documentElement.textContent.contains("считал корабли") }
        val doc = epub.xml("OEBPS/$notePage")
        val links = doc.getElementsByTagNameNS("*", "a")
        val note = (0 until links.length).map { links.item(it) as Element }.first { it.textContent == "[1]" }
        assertEquals("notes.xhtml#n1", note.getAttribute("href"))
        assertEquals("noteref", note.getAttributeNS("http://www.idpf.org/2007/ops", "type"))
        val notes = epub.xml("OEBPS/notes.xhtml")
        val aside = notes.getElementsByTagNameNS("*", "aside").item(0) as Element
        assertEquals("n1", aside.getAttribute("id"))
        assertEquals("footnote", aside.getAttributeNS("http://www.idpf.org/2007/ops", "type"))
        // The link to chapter two, and the picture.
        val toChapter2 = (0 until links.length).map { links.item(it) as Element }.first { it.textContent == "вторую главу" }
        assertTrue(toChapter2.getAttribute("href").endsWith("#ch2"))
        val img = doc.getElementsByTagNameNS("*", "img").item(0) as Element
        assertTrue(epub.entries.containsKey("OEBPS/" + img.getAttribute("src")))
    }

    @Test
    fun `UTF-8 FictionBook`() = checkRussianBook(convert(book("utf-8").toByteArray(Charsets.UTF_8)))

    @Test
    fun `windows-1251 FictionBook`() = checkRussianBook(convert(book("windows-1251").toByteArray(Charset.forName("windows-1251"))))

    @Test
    fun `KOI8-R FictionBook`() = checkRussianBook(convert(book("koi8-r").toByteArray(Charset.forName("KOI8-R"))))

    @Test
    fun `UTF-16 FictionBook with a byte-order mark`() = checkRussianBook(convert(book("utf-16").toByteArray(Charsets.UTF_16)))

    @Test
    fun `a zipped FictionBook`() {
        val zipped = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("lamp.fb2"))
                zip.write(book("windows-1251").toByteArray(Charset.forName("windows-1251")))
                zip.closeEntry()
            }
        }.toByteArray()
        assertEquals(EbookConverter.Kind.FB2, EbookConverter.sniff(zipped))
        checkRussianBook(convert(zipped))
    }

    @Test
    fun `calibre's FictionBook sample`() {
        val epub = convert(sample("sample.fb2"))
        assertEquals(listOf("Lamp Room Fixture"), epub.metadata("title"))
        assertTrue(epub.allText.contains("Line 3 of the chapter three"))
        assertEquals(EpubWriter.COVER_PAGE, epub.spine.first())
        assertTrue(epub.entries.keys.any { it.endsWith(".png") } && epub.entries.keys.any { it.endsWith(".jpg") })
    }

    @Test
    fun `the same FictionBook always gives the same EPUB`() {
        val bytes = book("utf-8").toByteArray(Charsets.UTF_8)
        assertContentEquals(EbookConverter.convert(bytes), EbookConverter.convert(bytes))
    }
}
