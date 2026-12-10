package net.dexxicon.reader.core.data.webdav

import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** issue #616 — a book's details, read from inside the file a byte range at a time. */
class WebDavBookFileTest {

    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3, 4)

    private fun zip(vararg files: Pair<String, ByteArray>, stored: Set<String> = emptySet()): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            files.forEach { (name, bytes) ->
                val entry = ZipEntry(name)
                if (name in stored) {
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.crc = CRC32().apply { update(bytes) }.value
                }
                z.putNextEntry(entry)
                z.write(bytes)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** Serves [file] by range, counting what was asked for. */
    private class Ranges(val file: ByteArray) : RangeReader {
        var requests = 0
        var bytesRead = 0L
        override suspend fun read(offset: Long, length: Int): ByteArray {
            requests++
            val end = minOf(file.size.toLong(), offset + length).toInt()
            return file.copyOfRange(offset.toInt(), end).also { bytesRead += it.size }
        }
    }

    private val container = """<?xml version="1.0"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""

    private val opf = """<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:opf="http://www.idpf.org/2007/opf">
    <dc:title>The Lighthouse Keeper</dc:title>
    <dc:creator id="a1">Mara Quill</dc:creator>
    <meta refines="#a1" property="role" scheme="marc:relators">aut</meta>
    <dc:creator id="i1">Ivo Penn</dc:creator>
    <meta refines="#i1" property="role" scheme="marc:relators">ill</meta>
    <dc:language>en</dc:language>
    <dc:publisher>Harbour Press</dc:publisher>
    <dc:description>A keeper and a storm.</dc:description>
    <meta name="calibre:series" content="Coastlines"/>
    <meta name="calibre:series_index" content="2"/>
  </metadata>
  <manifest>
    <item id="cover" href="images/cover%20art.png" media-type="image/png" properties="cover-image"/>
    <item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
  </manifest>
</package>"""

    @Test
    fun readsAnEpubsDetailsAndCover() = runTest {
        val file = zip(
            "mimetype" to "application/epub+zip".encodeToByteArray(),
            "META-INF/container.xml" to container.encodeToByteArray(),
            "OEBPS/content.opf" to opf.encodeToByteArray(),
            "OEBPS/text/ch1.xhtml" to java.util.Random(7).let { r -> ByteArray(300_000).also(r::nextBytes) },
            "OEBPS/images/cover art.png" to png,
            stored = setOf("mimetype", "OEBPS/text/ch1.xhtml", "OEBPS/images/cover art.png"),
        )
        val ranges = Ranges(file)
        val details = assertNotNull(BookFileReader.read(ranges, file.size.toLong(), "Lighthouse.epub"))

        assertEquals("The Lighthouse Keeper", details.info.title)
        assertEquals(listOf("Mara Quill"), details.info.authors, "an illustrator isn't an author")
        assertEquals("Coastlines", details.info.series)
        assertEquals(2.0, details.info.seriesIndex)
        assertEquals("en", details.info.language)
        assertEquals("Harbour Press", details.info.publisher)
        assertEquals("A keeper and a storm.", details.info.description)
        assertContentEquals(png, details.cover)
        assertEquals("png", details.coverExtension)
        assert(ranges.bytesRead < file.size / 2) { "only parts of the file are read (${ranges.bytesRead} of ${file.size})" }
    }

    @Test
    fun readsAComicsInfoAndFirstPage() = runTest {
        val comicInfo = """<?xml version="1.0"?><ComicInfo><Title>Night Shift</Title><Series>Harbour Lights</Series><Number>3</Number><Writer>Ana Brook, Leo Vance</Writer><LanguageISO>en</LanguageISO></ComicInfo>"""
        val file = zip(
            "page10.png" to byteArrayOf(10),
            "page2.png" to byteArrayOf(2),
            "ComicInfo.xml" to comicInfo.encodeToByteArray(),
            "page1.png" to png,
        )
        val details = assertNotNull(BookFileReader.read(Ranges(file), file.size.toLong(), "Night Shift 03.cbz"))
        assertEquals("Night Shift", details.info.title)
        assertEquals("Harbour Lights", details.info.series)
        assertEquals(3.0, details.info.seriesIndex)
        assertEquals(listOf("Ana Brook", "Leo Vance"), details.info.authors)
        assertContentEquals(png, details.cover, "the first page in natural order")
    }

    @Test
    fun pdfAndCbrHaveNothingToRead() = runTest {
        val ranges = Ranges(ByteArray(10))
        assertNull(BookFileReader.read(ranges, 10, "Manual.pdf"))
        assertNull(BookFileReader.read(ranges, 10, "Old.cbr"))
        assertEquals(0, ranges.requests)
    }

    @Test
    fun aBrokenFileReadsAsNothing() = runTest {
        val junk = ByteArray(5000) { it.toByte() }
        assertNull(BookFileReader.read(Ranges(junk), junk.size.toLong(), "Broken.epub"))
    }

    @Test
    fun remoteZipListsAndInflates() = runTest {
        val text = "hello ".repeat(1000).encodeToByteArray()
        val file = zip("a/b.txt" to text, "c.bin" to byteArrayOf(1, 2, 3), stored = setOf("c.bin"))
        val remote = assertNotNull(RemoteZip.open(Ranges(file), file.size.toLong()))
        assertEquals(listOf("a/b.txt", "c.bin"), remote.entries.map { it.name })
        assertContentEquals(text, remote.read(remote.entry("a/b.txt")!!))
        assertContentEquals(byteArrayOf(1, 2, 3), remote.read(remote.entry("c.bin")!!))
        assertNull(remote.read(remote.entry("a/b.txt")!!, maxBytes = 100), "too big to read")
    }

    @Test
    fun firstPageIsInNaturalOrderAndSkipsOtherFiles() {
        assertEquals(
            "001/p2.jpg",
            BookFileReader.firstPage(listOf("001/p10.jpg", "ComicInfo.xml", "001/p2.jpg", "__MACOSX/._p1.jpg", "002/p1.jpg")),
        )
    }
}
