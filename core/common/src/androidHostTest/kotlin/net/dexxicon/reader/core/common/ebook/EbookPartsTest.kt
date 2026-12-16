package net.dexxicon.reader.core.common.ebook

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #620 — the converter's parts: inflate, ZIP, text encodings, markup and the EPUB writer. */
class EbookPartsTest {
    private fun deflate(data: ByteArray, level: Int, zlib: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, Deflater(level, !zlib)).use { it.write(data) }
        return out.toByteArray()
    }

    @Test
    fun `inflate matches java util zip at every level`() {
        val text = ("Line of the lamp keeper's ledger, ship number 1000. ".repeat(400)).toByteArray()
        val random = Random(620).nextBytes(50_000)
        for (data in listOf(text, random, ByteArray(0), byteArrayOf(1))) {
            for (level in listOf(0, 1, 6, 9)) {
                assertContentEquals(data, Inflate.raw(deflate(data, level, zlib = false)), "raw level $level")
                assertContentEquals(data, Inflate.zlib(deflate(data, level, zlib = true)), "zlib level $level")
            }
        }
    }

    @Test
    fun `ZIP entries are found and read`() {
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("a/readme.txt"))
                z.write("hello".toByteArray())
                z.closeEntry()
                z.putNextEntry(ZipEntry("book.fb2"))
                z.write("<FictionBook/>".repeat(100).toByteArray())
                z.closeEntry()
            }
        }.toByteArray()
        val entries = ZipReader.entries(zip)
        assertEquals(listOf("a/readme.txt", "book.fb2"), entries.map { it.name })
        assertEquals("<FictionBook/>".repeat(100), ZipReader.read(zip, entries[1]).decodeToString())
    }

    @Test
    fun `an embedded KF8 font is unobfuscated and decompressed`() {
        val font = "OTTO".toByteArray() + Random(1).nextBytes(3000)
        val packed = deflate(font, 9, zlib = true)
        val key = Random(2).nextBytes(16)
        val obfuscated = packed.copyOf().also { p -> for (i in 0 until minOf(1024, p.size)) p[i] = (p[i].toInt() xor key[i % 16].toInt()).toByte() }
        val header = 24
        val record = ByteArray(header) + key + obfuscated
        fun put(at: Int, v: Int) = MobiBuilder.be32(v.toLong()).copyInto(record, at)
        "FONT".toByteArray().copyInto(record, 0)
        put(4, font.size)
        put(8, 3) // compressed + obfuscated
        put(12, header + 16)
        put(16, 16)
        put(20, header)
        assertContentEquals(font, MobiFont.decode(record))
        assertEquals("otf" to "font/otf", MediaSniffer.font(MobiFont.decode(record)))
    }

    @Test
    fun `code pages decode as Java does`() {
        val all = ByteArray(256) { it.toByte() }
        for (name in listOf("windows-1251", "windows-1252", "windows-1250", "KOI8-R", "ISO-8859-5", "IBM866", "ISO-8859-1")) {
            val expected = String(all, Charset.forName(name))
            val ours = TextCodecs.decode(all, name)
            for (i in 0 until 256) {
                if (expected[i] == '�' || ours[i] == '�') continue
                assertEquals(expected[i], ours[i], "$name byte $i")
            }
        }
        assertEquals("Привет", TextCodecs.decode("Привет".toByteArray(Charset.forName("windows-1251")), "cp1251"))
        assertEquals("Привет", TextCodecs.decode("Привет".toByteArray(Charsets.UTF_16LE), "UTF-16LE"))
        assertTrue(TextCodecs.isKnown("Windows-1251") && TextCodecs.isKnown("koi8r") && !TextCodecs.isKnown("x-made-up"))
    }

    @Test
    fun `loose HTML becomes well-formed XHTML`() {
        val html = "<P ALIGN=center>One<br><b>two<i>three</b> &amp; &copy; &bogus; 5 < 6 <img src=x.png alt=\"a \"quoted\"\">" +
            "<script>alert(1)</script><o:p>office</o:p><svg viewBox=\"0 0 10 10\"><linearGradient id=g/></svg>" +
            "<table><tr><td>a<td>b</table><ul><li>one<li>two</ul><p>para<div>block</div>\u0001￿</p>"
        val doc = Markup.parse(html, html = true)
        val xhtml = Xhtml.document("T & t", "en", "", emptyMap(), doc.children)
        val parsed = Epub.parseXml(xhtml.toByteArray(), "page")
        val text = parsed.documentElement.textContent
        assertTrue(text.contains("One"))
        assertTrue(text.contains("three & © &bogus; 5 < 6"), text)
        assertTrue(text.contains("office"))
        assertTrue(!text.contains("alert"))
        assertTrue(xhtml.contains("viewBox=\"0 0 10 10\""), "SVG keeps its case")
        assertTrue(xhtml.contains("<linearGradient"), "SVG keeps its case")
        assertEquals(2, parsed.getElementsByTagNameNS("*", "td").length)
        assertEquals(2, parsed.getElementsByTagNameNS("*", "li").length)
    }

    @Test
    fun `entities and odd characters`() {
        assertEquals("a & b “é” 😀 &nope; &", Markup.decodeEntities("a &amp; b &#8220;&eacute;&#x201D; &#128512; &nope; &"))
        assertEquals("�", Markup.decodeEntities("&#0;"))
        assertEquals("x&lt;y&amp;&quot;", Xhtml.escape("x<y&\"\u0007", attribute = true))
    }

    @Test
    fun `sniffing tells the formats apart`() {
        assertEquals(EbookConverter.Kind.MOBI, EbookConverter.sniff(sample("sample-kf8.azw3")))
        assertEquals(EbookConverter.Kind.FB2, EbookConverter.sniff(sample("sample.fb2")))
        assertEquals(
            EbookConverter.Kind.FB2,
            EbookConverter.sniff("<?xml version=\"1.0\" encoding=\"windows-1251\"?>\n<FictionBook>".toByteArray(Charset.forName("windows-1251"))),
        )
        assertNull(EbookConverter.sniff("PK\u0003\u0004 not really".toByteArray()))
        assertNull(EbookConverter.sniff("plain text".toByteArray()))
    }

    @Test
    fun `long text is cut into pages at block boundaries, reopening what was open`() {
        val paragraphs = (1..50).map { MElement("p", linkedMapOf("id" to "p$it"), mutableListOf(MText("x".repeat(100)))) }
        val wrapper = MElement("div", linkedMapOf("id" to "outer", "class" to "c"), paragraphs.toMutableList())
        val pages = Pages.split(listOf(wrapper), isBreak = { false }, maxChars = 1000)
        assertTrue(pages.size >= 4, "pages: ${pages.size}")
        val second = pages[1].single() as MElement
        assertEquals("div", second.name)
        assertEquals("c", second["class"])
        assertNull(second["id"], "only the first copy keeps the id")
        val ids = Pages.idsByPage(pages)
        assertEquals(0, ids["outer"])
        assertEquals(pages.size - 1, ids["p50"])
    }
}
