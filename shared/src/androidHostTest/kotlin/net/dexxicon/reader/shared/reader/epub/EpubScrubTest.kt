package net.dexxicon.reader.shared.reader.epub

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #615 — the EPUB reader's scrub bar: when it shows, its label, and where a drag lands. */
class EpubScrubTest {

    @Test
    fun `shows once the position and a count of more than one page are known`() {
        assertThat(EpubScrub.shown(position = 3, count = 240)).isTrue()
        assertThat(EpubScrub.shown(position = null, count = 240)).isFalse()
        assertThat(EpubScrub.shown(position = 1, count = 0)).isFalse()
        assertThat(EpubScrub.shown(position = 1, count = 1)).isFalse()
    }

    @Test
    fun `label reads like the PDF and comic readers`() {
        assertThat(EpubScrub.label(12, 240)).isEqualTo("Page 12 of 240")
        // A reflowed last page can report a position past the count's last page; keep it in range.
        assertThat(EpubScrub.label(241, 240)).isEqualTo("Page 240 of 240")
        assertThat(EpubScrub.label(0, 240)).isEqualTo("Page 1 of 240")
    }

    @Test
    fun `a drag lands on the nearest page in the book`() {
        assertThat(EpubScrub.positionAt(12.4f, 240)).isEqualTo(12)
        assertThat(EpubScrub.positionAt(12.6f, 240)).isEqualTo(13)
        assertThat(EpubScrub.positionAt(0f, 240)).isEqualTo(1)
        assertThat(EpubScrub.positionAt(400f, 240)).isEqualTo(240)
    }

    @Test
    fun `the position comes from a serialised Readium locator`() {
        val json = """{"href":"/OEBPS/ch03.xhtml","type":"application/xhtml+xml",""" +
            """"locations":{"position":57,"progression":0.4,"totalProgression":0.23}}"""
        assertThat(EpubScrub.positionOf(json)).isEqualTo(57)
        assertThat(EpubScrub.positionOf("""{"href":"a","locations":{"progression":0.4}}""")).isNull()
        assertThat(EpubScrub.positionOf("not json")).isNull()
        assertThat(EpubScrub.positionOf(null)).isNull()
    }

    @Test
    fun `the label is light on a dark page and dark on a light one`() {
        assertThat(EpubScrub.textOn(Color.Black).luminance()).isGreaterThan(0.5f)
        assertThat(EpubScrub.textOn(Color(0xFF1E1E1E)).luminance()).isGreaterThan(0.5f)
        assertThat(EpubScrub.textOn(Color.White).luminance()).isLessThan(0.5f)
        assertThat(EpubScrub.textOn(Color(0xFFF4ECD8)).luminance()).isLessThan(0.5f) // sepia
    }

    // A small invented book: a cover, two chapters (the second with a section inside it), an
    // afterword. Positions are the file each Readium position falls in, in reading order.
    private val toc = listOf(
        TocEntry(0, "Cover", "0"),
        TocEntry(0, "One", "1"),
        TocEntry(0, "Two", "2"),
        TocEntry(1, "Two, part b", "3"),
        TocEntry(0, "Afterword", "4"),
        TocEntry(0, "Missing", "5"),
    )
    private val tocHrefs = listOf("cover.xhtml", "ch1.xhtml", "ch2.xhtml", "ch2b.xhtml", "after.xhtml#start", "gone.xhtml")
    private val positionHrefs = listOf("cover.xhtml") + List(4) { "ch1.xhtml" } + List(3) { "ch2.xhtml" } +
        List(2) { "ch2b.xhtml" } + listOf("after.xhtml")

    @Test
    fun `each contents entry starts at the first page of its file`() {
        val marks = EpubScrub.chapterMarks(toc, tocHrefs, positionHrefs)
        assertThat(marks).containsExactly(
            EpubChapterMark("Cover", 1, 0),
            EpubChapterMark("One", 2, 0),
            EpubChapterMark("Two", 6, 0),
            EpubChapterMark("Two, part b", 9, 1),
            EpubChapterMark("Afterword", 11, 0),
        ).inOrder()
    }

    @Test
    fun `entries sharing a file keep the first one's name`() {
        val sameFile = listOf(TocEntry(0, "Part I", "0"), TocEntry(1, "Chapter 1", "1"))
        val marks = EpubScrub.chapterMarks(sameFile, listOf("p1.xhtml", "p1.xhtml#c1"), listOf("p1.xhtml", "p1.xhtml"))
        assertThat(marks).containsExactly(EpubChapterMark("Part I", 1, 0))
    }

    @Test
    fun `the label names the chapter a page is in`() {
        val marks = EpubScrub.chapterMarks(toc, tocHrefs, positionHrefs)
        assertThat(EpubScrub.chapterAt(marks, 1)?.title).isEqualTo("Cover")
        assertThat(EpubScrub.chapterAt(marks, 5)?.title).isEqualTo("One")
        assertThat(EpubScrub.chapterAt(marks, 9)?.title).isEqualTo("Two, part b")
        assertThat(EpubScrub.chapterAt(marks, 11)?.title).isEqualTo("Afterword")
        assertThat(EpubScrub.chapterAt(emptyList(), 3)).isNull()
    }

    @Test
    fun `the track marks top-level chapters after the first page`() {
        val marks = EpubScrub.chapterMarks(toc, tocHrefs, positionHrefs)
        // 11 pages: page 2 is a tenth of the way, page 6 half, page 11 the end; the section isn't marked.
        assertThat(EpubScrub.tickFractions(marks, 11)).containsExactly(0.1f, 0.5f, 1f).inOrder()
        assertThat(EpubScrub.fraction(1, 11)).isEqualTo(0f)
        assertThat(EpubScrub.fraction(1, 1)).isEqualTo(0f)
    }
}
