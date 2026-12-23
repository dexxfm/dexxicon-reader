package net.dexxicon.reader.core.serverapi.epub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #529 — an EPUB's own narration (Media Overlays), as Storyteller's read-along books carry it. */
class MediaOverlaysTest {

    private val container = """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""

    private val opf = """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:title>The Keeper of the Light</dc:title>
    <meta property="media:duration">0:00:53.950</meta>
    <meta property="media:duration" refines="#ch1_overlay">0:00:27.572</meta>
  </metadata>
  <manifest>
    <item id="title" href="text/title.xhtml" media-type="application/xhtml+xml"/>
    <item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml" media-overlay="ch1_overlay"/>
    <item id="ch2" href="text/Chapter%202.xhtml" media-type="application/xhtml+xml" media-overlay="ch2_overlay"/>
    <item id="ch1_overlay" href="text/ch1.smil" media-type="application/smil+xml"/>
    <item id="ch2_overlay" href="smil/ch2.smil" media-type="application/smil+xml"/>
  </manifest>
  <spine><itemref idref="title"/><itemref idref="ch1"/><itemref idref="ch2"/></spine>
</package>"""

    private val ch1 = """<?xml version="1.0" encoding="UTF-8"?>
<smil xmlns="http://www.w3.org/ns/SMIL" xmlns:epub="http://www.idpf.org/2007/ops" version="3.0">
  <body>
  <seq id="ch1-seq" epub:textref="ch1.xhtml" epub:type="chapter">
    <par id="p1"><text src="ch1.xhtml#c1s1"/><audio src="../audio/ch1.wav" clipBegin="0.000s" clipEnd="4.079s"/></par>
    <par id="p2"><text src="ch1.xhtml#c1s2"/><audio src="../audio/ch1.wav" clipBegin="4.079s" clipEnd="9.402s"/></par>
    <seq><par id="p3"><text src="ch1.xhtml#c1s3"/><audio src="../audio/ch1.wav" clipBegin="0:00:11.5"/></par></seq>
  </seq>
  </body>
</smil>"""

    private val ch2 = """<smil xmlns="http://www.w3.org/ns/SMIL" version="3.0"><body>
    <par><text src="../text/Chapter%202.xhtml#c2s1"/><audio src="../audio/ch2.m4a" clipBegin="00:01.5" clipEnd="2500ms"/></par>
    <par><text src="../text/Chapter%202.xhtml#c2s2"/></par>
    </body></smil>"""

    private val files = mapOf(
        "META-INF/container.xml" to container,
        "OEBPS/content.opf" to opf,
        "OEBPS/text/ch1.smil" to ch1,
        "OEBPS/smil/ch2.smil" to ch2,
    )

    @Test
    fun everySentenceInReadingOrderWithPathsFromTheRoot() = runTest {
        val playlist = MediaOverlays.playlist(
            read = { files[it] },
            labels = mapOf("OEBPS/text/ch1.xhtml" to "Chapter One"),
        )!!
        val clips = playlist.clips
        assertEquals(listOf("c1s1", "c1s2", "c1s3", "c2s1"), clips.map { it.fragment })
        assertEquals("OEBPS/text/ch1.xhtml", clips[0].textHref)
        assertEquals("OEBPS/audio/ch1.wav", clips[0].audioHref)
        assertEquals(4.079, clips[1].begin)
        assertEquals(9.402, clips[1].end)
        // An open clip ends where the next one in its file begins, or the file's end.
        assertEquals(11.5, clips[2].begin)
        assertNull(clips[2].end)
        // Escapes decoded, `..` worked out; reading-order index counts the title page too.
        assertEquals("OEBPS/text/Chapter 2.xhtml", clips[3].textHref)
        assertEquals("OEBPS/audio/ch2.m4a", clips[3].audioHref)
        assertEquals(listOf(1, 1, 1, 2), clips.map { it.sectionIndex })
        assertEquals(1.5, clips[3].begin)
        assertEquals(2.5, clips[3].end)
        // The package's total, not a single document's.
        assertEquals(53.95, playlist.durationSeconds, 0.0001)
        assertEquals("Chapter One", playlist.sectionLabel(0))
        assertEquals(listOf("OEBPS/audio/ch1.wav", "OEBPS/audio/ch2.m4a"), playlist.audioHrefs)
    }

    @Test
    fun aBookWithoutNarrationHasNone() = runTest {
        val plain = opf.replace(Regex(""" media-overlay="[^"]+""""), "")
        assertNull(MediaOverlays.playlist({ if (it == "OEBPS/content.opf") plain else files[it] }))
        assertNull(MediaOverlays.playlist({ null }))
    }

    /** issue #890 — a book marked word by word: the clips share their files' names. */
    @Test
    fun aChapterOfSingleWordsSharesItsAddresses() = runTest {
        val words = (0 until 20_000).joinToString("") { i ->
            """<par><text src="../text/Chapter%202.xhtml#w$i"/><audio src="../audio/ch2.m4a" clipBegin="${i}s" clipEnd="${i + 1}s"/></par>"""
        }
        val smil = """<smil xmlns="http://www.w3.org/ns/SMIL" version="3.0"><body>$words</body></smil>"""
        val playlist = MediaOverlays.playlist({ if (it == "OEBPS/smil/ch2.smil") smil else files[it] })!!
        val clips = playlist.clips.drop(3)
        assertEquals((0 until 20_000).map { "w$it" }, clips.map { it.fragment })
        assertEquals("OEBPS/text/Chapter 2.xhtml", clips[0].textHref)
        assertTrue(clips.all { it.textHref === clips[0].textHref && it.audioHref === clips[0].audioHref })
    }

    /** issue #890 — the book still opens: it's read without its narration. */
    @Test
    fun narrationThatCantBeReadIsNoNarration() = runTest {
        assertNull(MediaOverlays.playlist({ if (it == "OEBPS/smil/ch2.smil") "<smil><body><par></smil>" else files[it] }))
        assertNull(MediaOverlays.playlist({ if (it == "OEBPS/smil/ch2.smil") throw Error("out of memory") else files[it] }))
        assertFailsWith<CancellationException> { MediaOverlays.playlist({ throw CancellationException("closed") }) }
    }

    @Test
    fun clockValues() {
        assertEquals(3723.5, MediaOverlays.clockValue("1:02:03.5"))
        assertEquals(123.5, MediaOverlays.clockValue("02:03.5"))
        assertEquals(3.5, MediaOverlays.clockValue("3.5s"))
        assertEquals(1.5, MediaOverlays.clockValue("1500ms"))
        assertEquals(120.0, MediaOverlays.clockValue("2min"))
        assertEquals(3600.0, MediaOverlays.clockValue("1h"))
        assertEquals(7.25, MediaOverlays.clockValue(" 7.25 "))
        assertNull(MediaOverlays.clockValue("soon"))
        assertNull(MediaOverlays.clockValue(""))
    }

    @Test
    fun pathsResolveAgainstTheirFile() {
        assertEquals("OEBPS/audio/a.mp3", MediaOverlays.resolve("OEBPS/text", "../audio/a.mp3"))
        assertEquals("audio/a.mp3", MediaOverlays.resolve("OEBPS/text", "/audio/a.mp3"))
        assertEquals("OEBPS/text/ch 1.xhtml", MediaOverlays.resolve("OEBPS/text", "./ch%201.xhtml#x"))
        assertEquals("a.xhtml", MediaOverlays.resolve("", "a.xhtml"))
    }

    @Test
    fun theContentsNameEachDocumentFromTheNcxWhenThereIsNoNav() = runTest {
        // issue #617 — an EPUB 2 book: its NCX names the chapters.
        val files = mapOf(
            "META-INF/container.xml" to container,
            "OEBPS/content.opf" to """<package xmlns="http://www.idpf.org/2007/opf" version="2.0"><manifest>
  <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
</manifest><spine toc="ncx"/></package>""",
            "OEBPS/toc.ncx" to """<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><navMap>
  <navPoint id="p1"><navLabel><text>Part One</text></navLabel><content src="text/part1.xhtml"/>
    <navPoint id="p1c1"><navLabel><text> The  Lamp </text></navLabel><content src="text/ch1.xhtml#start"/></navPoint>
  </navPoint>
  <navPoint id="p2"><navLabel><text>Again</text></navLabel><content src="text/ch1.xhtml#later"/></navPoint>
</navMap></ncx>""",
        )
        val labels = MediaOverlays.contentsLabels { files[it] }
        assertEquals(mapOf("OEBPS/text/part1.xhtml" to "Part One", "OEBPS/text/ch1.xhtml" to "The Lamp"), labels)
        // A book with no contents at all names nothing.
        assertEquals(emptyMap(), MediaOverlays.contentsLabels { null })
    }
}
