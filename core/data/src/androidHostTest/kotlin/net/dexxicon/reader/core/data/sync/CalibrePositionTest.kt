package net.dexxicon.reader.core.data.sync

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.ContentFormat
import org.junit.Test

/** issue #329 — the positions the app writes for Calibre's web reader, and reads back. */
class CalibrePositionTest {

    private val chapters = listOf(100L, 300L, 100L)

    @Test
    fun anEpubPointsAtTheChapterItFallsIn() {
        assertThat(CalibrePosition.cfi(ContentFormat.EPUB, 0.0, null, chapters)).isEqualTo("epubcfi(/2/2/4)")
        assertThat(CalibrePosition.cfi(ContentFormat.EPUB, 0.19, null, chapters)).isEqualTo("epubcfi(/2/2/4)")
        assertThat(CalibrePosition.cfi(ContentFormat.EPUB, 0.2, null, chapters)).isEqualTo("epubcfi(/4/2/4)")
        assertThat(CalibrePosition.cfi(ContentFormat.EPUB, 0.9, null, chapters)).isEqualTo("epubcfi(/6/2/4)")
        assertThat(CalibrePosition.cfi(ContentFormat.EPUB, 1.0, null, chapters)).isEqualTo("epubcfi(/6/2/4)")
    }

    @Test
    fun aComicPointsAtItsPage() {
        val cfi = CalibrePosition.cfi(ContentFormat.COMIC, 0.5, 7)

        assertThat(cfi).isEqualTo("epubcfi(/2/2/4/14[page_7])")
        assertThat(CalibrePosition.page(ContentFormat.COMIC, cfi)).isEqualTo(7)
        // As calibre 9.19's web reader saves it, and without the page's name.
        assertThat(CalibrePosition.page(ContentFormat.COMIC, "epubcfi(/2/2/4/10[page_5]@50:50)")).isEqualTo(5)
        assertThat(CalibrePosition.page(ContentFormat.COMIC, "epubcfi(/2/2/4/6@50:50)")).isEqualTo(3)
    }

    @Test
    fun aPdfPageIsFoundByItsName() {
        val cfi = CalibrePosition.cfi(ContentFormat.PDF, 0.5, 12)

        assertThat(cfi).isEqualTo("epubcfi(/2/2/4/2[page_12])")
        assertThat(CalibrePosition.page(ContentFormat.PDF, cfi)).isEqualTo(12)
        assertThat(CalibrePosition.page(ContentFormat.PDF, "epubcfi(/2/2/4/2[page_1]/2@95.67:77.33)")).isEqualTo(1)
    }

    @Test
    fun aPositionThatNamesNoPageGivesNone() {
        // The web reader part-way down a PDF page, on a paragraph without a page's name.
        assertThat(CalibrePosition.page(ContentFormat.PDF, "epubcfi(/2/2/4/200/1:463)")).isNull()
        assertThat(CalibrePosition.page(ContentFormat.COMIC, "epubcfi(/2/2/4)")).isNull()
        assertThat(CalibrePosition.page(ContentFormat.EPUB, "epubcfi(/4/2/4/14)")).isNull()
        assertThat(CalibrePosition.page(ContentFormat.COMIC, null)).isNull()
    }
}
