package net.dexxicon.reader.core.common.ebook

import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** The made-up sample books in src/androidHostTest/resources/ebook (written for issue #620 with calibre). */
internal fun sample(name: String): ByteArray =
    Epub::class.java.getResourceAsStream("/ebook/$name")?.use { it.readBytes() }
        ?: File("src/androidHostTest/resources/ebook/$name").readBytes()

/** Reads a converted EPUB back with java.util.zip and checks what a reader needs from it. */
internal class Epub(bytes: ByteArray) {
    val entries = LinkedHashMap<String, ByteArray>()
    val methods = LinkedHashMap<String, Int>()

    init {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry: ZipEntry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
                methods[entry.name] = entry.method
            }
        }
    }

    fun text(name: String): String = String(entries[name] ?: fail("no $name in the EPUB"), Charsets.UTF_8)

    fun xml(name: String): Document = parseXml(entries[name] ?: fail("no $name in the EPUB"), name)

    val opf: Document by lazy { xml("OEBPS/content.opf") }

    /** Manifest items as id to (href, media type, properties). */
    val manifest: Map<String, Triple<String, String, String>> by lazy {
        val items = opf.getElementsByTagNameNS("*", "item")
        (0 until items.length).associate { i ->
            val e = items.item(i) as Element
            e.getAttribute("id") to Triple(e.getAttribute("href"), e.getAttribute("media-type"), e.getAttribute("properties"))
        }
    }

    /** Spine pages, in order, as file names. */
    val spine: List<String> by lazy {
        val refs = opf.getElementsByTagNameNS("*", "itemref")
        (0 until refs.length).map { i -> manifest.getValue((refs.item(i) as Element).getAttribute("idref")).first }
    }

    fun metadata(name: String): List<String> {
        val nodes = opf.getElementsByTagNameNS("http://purl.org/dc/elements/1.1/", name)
        return (0 until nodes.length).map { nodes.item(it).textContent }
    }

    /** The nav document's contents: (depth, label, href). */
    val toc: List<Triple<Int, String, String>> by lazy {
        val nav = xml("OEBPS/nav.xhtml")
        val out = ArrayList<Triple<Int, String, String>>()
        val navs = nav.getElementsByTagNameNS("*", "nav")
        val toc = (0 until navs.length).map { navs.item(it) as Element }.first { it.getAttribute("epub:type") == "toc" || it.getAttribute("id") == "toc" }
        fun walk(ol: Element, depth: Int) {
            var li = ol.firstChild
            while (li != null) {
                if (li is Element && li.localName == "li") {
                    var c = li.firstChild
                    while (c != null) {
                        if (c is Element && c.localName == "a") out += Triple(depth, c.textContent, c.getAttribute("href"))
                        if (c is Element && c.localName == "ol") walk(c, depth + 1)
                        c = c.nextSibling
                    }
                }
                li = li.nextSibling
            }
        }
        var c = toc.firstChild
        while (c != null) {
            if (c is Element && c.localName == "ol") walk(c, 0)
            c = c.nextSibling
        }
        out
    }

    /** All of the book's page text, in reading order. */
    val allText: String by lazy { spine.joinToString("\n") { xml("OEBPS/$it").documentElement.textContent } }

    /** The EPUB checks every converted book must pass. */
    fun assertValid() {
        val names = entries.keys.toList()
        assertEquals("mimetype", names.first(), "mimetype comes first")
        assertEquals(ZipEntry.STORED, methods["mimetype"], "mimetype is stored")
        assertEquals("application/epub+zip", text("mimetype"))
        assertTrue(text("META-INF/container.xml").contains("full-path=\"OEBPS/content.opf\""))
        assertTrue(manifest.values.any { it.third.contains("nav") }, "a nav document")
        for ((_, item) in manifest) {
            assertTrue("OEBPS/${item.first}" in entries, "manifest item ${item.first} is in the EPUB")
        }
        assertTrue(spine.isNotEmpty())
        for (name in names.filter { it.endsWith(".xhtml") || it.endsWith(".opf") || it.endsWith(".ncx") || it.endsWith(".xml") }) {
            xml(name) // well-formed
        }
        for (page in spine) {
            val doc = xml("OEBPS/$page")
            assertEquals("http://www.w3.org/1999/xhtml", doc.documentElement.namespaceURI, "$page is XHTML")
            // Every local link and picture points at a file in the book.
            for (tag in listOf("a", "img", "link")) {
                val nodes = doc.getElementsByTagNameNS("*", tag)
                for (i in 0 until nodes.length) {
                    val e = nodes.item(i) as Element
                    val ref = e.getAttribute(if (tag == "img") "src" else "href")
                    if (ref.isEmpty() || ref.startsWith("#") || ref.contains(":")) continue
                    assertTrue("OEBPS/${ref.substringBefore('#')}" in entries, "$page links to $ref, which is in the book")
                }
            }
        }
        for ((_, _, href) in toc) assertTrue("OEBPS/${href.substringBefore('#')}" in entries, "contents link $href")
    }

    companion object {
        fun parseXml(bytes: ByteArray, name: String = "xml"): Document {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            return try {
                factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
            } catch (e: Exception) {
                fail("$name isn't well-formed: ${e.message}\n" + String(bytes, Charsets.UTF_8).take(2000))
            }
        }
    }
}
