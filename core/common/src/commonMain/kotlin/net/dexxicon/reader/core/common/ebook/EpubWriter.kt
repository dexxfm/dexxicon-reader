package net.dexxicon.reader.core.common.ebook

import net.dexxicon.reader.core.common.ebook.Xhtml.appendEscaped

/** issue #620 — a converted book, ready to be written as an EPUB by [EpubWriter]. */
internal class EpubBook(
    val identifier: String,
    val title: String,
    val authors: List<String>,
    val language: String,
    val publisher: String? = null,
    val description: String? = null,
    val date: String? = null,
    val subjects: List<String> = emptyList(),
    /** Pages in reading order; file names are relative to the EPUB's content folder. */
    val chapters: List<EpubChapter>,
    val resources: List<EpubResource>,
    val toc: List<TocEntry>,
    /** The cover image's file name, when the book has one. */
    val coverImage: String? = null,
    val fixedLayout: Boolean = false,
    val rightToLeft: Boolean = false,
    /** Where the source came from: `mobi`, `kf8` or `fb2`, written into the package for the record. */
    val source: String,
)

internal class EpubChapter(val fileName: String, val content: String, val title: String? = null)

internal class EpubResource(val fileName: String, val mediaType: String, val bytes: ByteArray)

internal class TocEntry(val title: String, val href: String, val children: List<TocEntry> = emptyList())

/** A destination for the EPUB's bytes, in order. */
fun interface ByteSink {
    fun write(bytes: ByteArray, offset: Int, length: Int)
}

/**
 * issue #620 — writes an [EpubBook] as an EPUB 3 (with an EPUB 2 table of contents too). Every
 * entry is stored uncompressed with a fixed date, so the same book always gives the same bytes;
 * `mimetype` comes first, as the format requires.
 */
internal object EpubWriter {
    private const val ROOT = "OEBPS/"

    fun write(book: EpubBook, sink: ByteSink) {
        val zip = ZipWriter(sink)
        zip.add("mimetype", "application/epub+zip".ascii())
        zip.add("META-INF/container.xml", CONTAINER.encodeToByteArray())
        zip.add(ROOT + "content.opf", opf(book).encodeToByteArray())
        zip.add(ROOT + "nav.xhtml", nav(book).encodeToByteArray())
        zip.add(ROOT + "toc.ncx", ncx(book).encodeToByteArray())
        for (chapter in book.chapters) zip.add(ROOT + chapter.fileName, chapter.content.encodeToByteArray())
        for (resource in book.resources) zip.add(ROOT + resource.fileName, resource.bytes)
        zip.finish()
    }

    private const val CONTAINER = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
        "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">\n" +
        "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles>\n" +
        "</container>\n"

    private fun itemId(fileName: String) = "i-" + fileName.map { if (it.isLetterOrDigit() || it == '-') it else '_' }.joinToString("")

    private fun opf(book: EpubBook): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"bookid\"")
        if (book.fixedLayout) sb.append(" prefix=\"rendition: http://www.idpf.org/vocab/rendition/#\"")
        sb.append(">\n<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:opf=\"http://www.idpf.org/2007/opf\">\n")
        sb.append("<dc:identifier id=\"bookid\">").appendEscaped(book.identifier, false).append("</dc:identifier>\n")
        sb.append("<dc:title>").appendEscaped(book.title, false).append("</dc:title>\n")
        book.authors.forEachIndexed { i, author ->
            sb.append("<dc:creator id=\"creator").append(i + 1).append("\">").appendEscaped(author, false).append("</dc:creator>\n")
        }
        sb.append("<dc:language>").appendEscaped(book.language, false).append("</dc:language>\n")
        book.publisher?.let { sb.append("<dc:publisher>").appendEscaped(it, false).append("</dc:publisher>\n") }
        book.description?.let { sb.append("<dc:description>").appendEscaped(it, false).append("</dc:description>\n") }
        book.date?.let { sb.append("<dc:date>").appendEscaped(it, false).append("</dc:date>\n") }
        book.subjects.forEach { sb.append("<dc:subject>").appendEscaped(it, false).append("</dc:subject>\n") }
        sb.append("<meta property=\"dcterms:modified\">2000-01-01T00:00:00Z</meta>\n")
        sb.append("<meta name=\"dexxicon-converter\" content=\"").append(book.source).append(' ').append(EbookConverter.VERSION).append("\"/>\n")
        book.coverImage?.let { sb.append("<meta name=\"cover\" content=\"").append(itemId(it)).append("\"/>\n") }
        if (book.fixedLayout) {
            sb.append("<meta property=\"rendition:layout\">pre-paginated</meta>\n")
            sb.append("<meta property=\"rendition:spread\">none</meta>\n")
        }
        sb.append("</metadata>\n<manifest>\n")
        sb.append("<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n")
        sb.append("<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n")
        for (chapter in book.chapters) {
            sb.append("<item id=\"").append(itemId(chapter.fileName)).append("\" href=\"").appendEscaped(chapter.fileName, true)
                .append("\" media-type=\"application/xhtml+xml\"")
            if (chapter.content.contains("<svg")) sb.append(" properties=\"svg\"")
            sb.append("/>\n")
        }
        for (resource in book.resources) {
            sb.append("<item id=\"").append(itemId(resource.fileName)).append("\" href=\"").appendEscaped(resource.fileName, true)
                .append("\" media-type=\"").append(resource.mediaType).append('"')
            if (resource.fileName == book.coverImage) sb.append(" properties=\"cover-image\"")
            sb.append("/>\n")
        }
        sb.append("</manifest>\n<spine toc=\"ncx\"")
        if (book.rightToLeft) sb.append(" page-progression-direction=\"rtl\"")
        sb.append(">\n")
        for (chapter in book.chapters) sb.append("<itemref idref=\"").append(itemId(chapter.fileName)).append("\"/>\n")
        sb.append("</spine>\n</package>\n")
        return sb.toString()
    }

    private fun nav(book: EpubBook): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!DOCTYPE html>\n")
        sb.append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">\n")
        sb.append("<head><title>").appendEscaped(book.title, false).append("</title></head>\n<body>\n")
        sb.append("<nav epub:type=\"toc\" id=\"toc\"><h1>Contents</h1>\n")
        appendNavList(sb, tocOf(book))
        sb.append("</nav>\n")
        val cover = book.chapters.firstOrNull()?.takeIf { it.fileName == COVER_PAGE }
        val text = book.chapters.firstOrNull { it.fileName != COVER_PAGE }
        sb.append("<nav epub:type=\"landmarks\" hidden=\"hidden\"><ol>\n")
        cover?.let { sb.append("<li><a epub:type=\"cover\" href=\"").append(it.fileName).append("\">Cover</a></li>\n") }
        text?.let { sb.append("<li><a epub:type=\"bodymatter\" href=\"").appendEscaped(it.fileName, true).append("\">Start</a></li>\n") }
        sb.append("</ol></nav>\n</body>\n</html>\n")
        return sb.toString()
    }

    /** The book's contents; one entry for the start of the text when it has none. */
    private fun tocOf(book: EpubBook): List<TocEntry> {
        if (book.toc.isEmpty()) {
            val first = book.chapters.firstOrNull { it.fileName != COVER_PAGE } ?: book.chapters.first()
            return listOf(TocEntry(book.title, first.fileName))
        }
        val pages = book.chapters.associateBy { it.fileName }
        fun simplified(entries: List<TocEntry>): List<TocEntry> = entries.map { e ->
            TocEntry(e.title, pageStartHref(e.href, pages), simplified(e.children))
        }
        return simplified(book.toc)
    }

    /**
     * A contents link to a mark before any of its page's text goes to the page itself, as an
     * ordinary EPUB's would: readers find a page's start more reliably than an empty mark there.
     */
    private fun pageStartHref(href: String, pages: Map<String, EpubChapter>): String {
        val file = href.substringBefore('#')
        val id = href.substringAfter('#', "").ifEmpty { return href }
        val content = pages[file]?.content ?: return href
        val body = content.indexOf("<body").takeIf { it >= 0 } ?: return href
        val at = content.indexOf("id=\"$id\"", body).takeIf { it >= 0 } ?: return href
        val before = content.substring(content.indexOf('>', body) + 1, at)
        val text = before.replace(TAG, "").trim()
        return if (text.isEmpty() && "<img" !in before && "<svg" !in before) file else href
    }

    private val TAG = Regex("<[^>]*>|<[^>]*$")

    private fun appendNavList(sb: StringBuilder, entries: List<TocEntry>) {
        sb.append("<ol>\n")
        for (entry in entries) {
            sb.append("<li><a href=\"").appendEscaped(entry.href, true).append("\">").appendEscaped(entry.title.ifBlank { "…" }, false).append("</a>")
            if (entry.children.isNotEmpty()) appendNavList(sb, entry.children)
            sb.append("</li>\n")
        }
        sb.append("</ol>\n")
    }

    private fun ncx(book: EpubBook): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">\n<head>\n")
        sb.append("<meta name=\"dtb:uid\" content=\"").appendEscaped(book.identifier, true).append("\"/>\n")
        sb.append("</head>\n<docTitle><text>").appendEscaped(book.title, false).append("</text></docTitle>\n<navMap>\n")
        var order = 0
        fun points(entries: List<TocEntry>) {
            for (entry in entries) {
                order++
                sb.append("<navPoint id=\"np").append(order).append("\" playOrder=\"").append(order).append("\">")
                sb.append("<navLabel><text>").appendEscaped(entry.title.ifBlank { "…" }, false).append("</text></navLabel>")
                sb.append("<content src=\"").appendEscaped(entry.href, true).append("\"/>\n")
                points(entry.children)
                sb.append("</navPoint>\n")
            }
        }
        points(tocOf(book))
        sb.append("</navMap>\n</ncx>\n")
        return sb.toString()
    }

    const val COVER_PAGE = "cover.xhtml"

    /** The page that shows [image] alone, put first in the book. */
    fun coverPage(image: String, title: String, language: String?): EpubChapter {
        val head = "<style>body{margin:0;padding:0;text-align:center}img{max-width:100%;max-height:96vh;height:auto}</style>\n"
        val img = MElement("img", linkedMapOf("src" to image, "alt" to title))
        val body = MElement("div", linkedMapOf("class" to "cover"), mutableListOf(img))
        return EpubChapter(
            COVER_PAGE,
            Xhtml.document(title, language, head, linkedMapOf("epub:type" to "cover"), listOf(body)),
        )
    }
}

/**
 * A ZIP written front to back, every entry stored, all dated 1980-01-01. Also writes the iPhone's
 * Report a problem log zip (issue #874, `ProblemReport.zip`).
 */
class ZipWriter(private val sink: ByteSink) {
    private class Written(val name: ByteArray, val crc: Long, val size: Int, val offset: Long)

    private val entries = ArrayList<Written>()
    private var offset = 0L

    private fun out(bytes: ByteArray) {
        sink.write(bytes, 0, bytes.size)
        offset += bytes.size
    }

    fun add(name: String, data: ByteArray) {
        val nameBytes = name.encodeToByteArray()
        val crc = Crc32.of(data)
        val header = LeBuilder()
        header.u32(0x04034B50)
        header.u16(10) // version needed
        header.u16(0x0800) // UTF-8 names
        header.u16(0) // stored
        header.u16(0) // time
        header.u16(0x21) // date: 1980-01-01
        header.u32(crc)
        header.u32(data.size.toLong())
        header.u32(data.size.toLong())
        header.u16(nameBytes.size)
        header.u16(0)
        entries += Written(nameBytes, crc, data.size, offset)
        out(header.bytes())
        out(nameBytes)
        if (data.isNotEmpty()) {
            sink.write(data, 0, data.size)
            offset += data.size
        }
    }

    fun finish() {
        val start = offset
        for (e in entries) {
            val h = LeBuilder()
            h.u32(0x02014B50)
            h.u16(20)
            h.u16(10)
            h.u16(0x0800)
            h.u16(0)
            h.u16(0)
            h.u16(0x21)
            h.u32(e.crc)
            h.u32(e.size.toLong())
            h.u32(e.size.toLong())
            h.u16(e.name.size)
            h.u16(0)
            h.u16(0)
            h.u16(0)
            h.u16(0)
            h.u32(0)
            h.u32(e.offset)
            out(h.bytes())
            out(e.name)
        }
        val end = LeBuilder()
        end.u32(0x06054B50)
        end.u16(0)
        end.u16(0)
        end.u16(entries.size)
        end.u16(entries.size)
        end.u32(offset - start)
        end.u32(start)
        end.u16(0)
        out(end.bytes())
    }

    private class LeBuilder {
        private val b = ByteBuilder(64)
        fun u16(v: Int) {
            b.add(v)
            b.add(v shr 8)
        }
        fun u32(v: Long) {
            u16(v.toInt() and 0xFFFF)
            u16((v shr 16).toInt() and 0xFFFF)
        }
        fun bytes() = b.toByteArray()
    }
}

/** The type of an image or font from its first bytes: (file extension, media type). */
internal object MediaSniffer {
    fun image(bytes: ByteArray): Pair<String, String>? = when {
        bytes.u8(0) == 0xFF && bytes.u8(1) == 0xD8 -> "jpg" to "image/jpeg"
        bytes.u8(0) == 0x89 && bytes.u8(1) == 0x50 && bytes.u8(2) == 0x4E && bytes.u8(3) == 0x47 -> "png" to "image/png"
        bytes.u8(0) == 0x47 && bytes.u8(1) == 0x49 && bytes.u8(2) == 0x46 -> "gif" to "image/gif"
        bytes.u8(0) == 0x42 && bytes.u8(1) == 0x4D -> "bmp" to "image/bmp"
        bytes.size > 12 && bytes.latin1(0, 4) == "RIFF" && bytes.latin1(8, 12) == "WEBP" -> "webp" to "image/webp"
        else -> null
    }

    fun font(bytes: ByteArray): Pair<String, String> = when {
        bytes.size >= 4 && bytes.latin1(0, 4) == "OTTO" -> "otf" to "font/otf"
        bytes.size >= 4 && bytes.latin1(0, 4) == "wOFF" -> "woff" to "font/woff"
        bytes.size >= 4 && bytes.latin1(0, 4) == "wOF2" -> "woff2" to "font/woff2"
        else -> "ttf" to "font/ttf"
    }

    fun imageForMime(mime: String?): Pair<String, String>? = when (mime?.lowercase()?.substringBefore(';')?.trim()) {
        "image/jpeg", "image/jpg" -> "jpg" to "image/jpeg"
        "image/png" -> "png" to "image/png"
        "image/gif" -> "gif" to "image/gif"
        "image/bmp" -> "bmp" to "image/bmp"
        "image/webp" -> "webp" to "image/webp"
        "image/svg+xml" -> "svg" to "image/svg+xml"
        else -> null
    }
}
