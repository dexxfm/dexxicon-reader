package net.dexxicon.reader.core.data.sync

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.ContentFormat
import org.junit.Test

/** issue #329 — the positions the app writes for Calibre's web reader, and reads back. */
class CalibrePositionTest {

    private val chapters = listOf(100L, 300L, 100L)

    @Test
    fun anEpubPointsAtTheChapterItFallsIn() {
        assertThat(CalibrePosition.cfi(ContentFormat.EPUB, 0.0, null, chapters)).isEqualTo("epubcfi(/2/4)")
        assertThat(CalibrePosition.cfi(ContentFormat.EPUB, 0.19, null, chapters)).isEqualTo("epubcfi(/2/4)")
        assertThat(CalibrePosition.cfi(ContentFormat.EPUB, 0.2, null, chapters)).isEqualTo("epubcfi(/4/4)")
        assertThat(CalibrePosition.cfi(ContentFormat.EPUB, 0.9, null, chapters)).isEqualTo("epubcfi(/6/4)")
        assertThat(CalibrePosition.cfi(ContentFormat.EPUB, 1.0, null, chapters)).isEqualTo("epubcfi(/6/4)")
    }

    @Test
    fun aComicPointsAtItsPage() {
        val cfi = CalibrePosition.cfi(ContentFormat.COMIC, 0.5, 7)

        assertThat(cfi).isEqualTo("epubcfi(/2/4/14)")
        assertThat(CalibrePosition.page(ContentFormat.COMIC, cfi)).isEqualTo(7)
        // The web reader adds where on the page it was.
        assertThat(CalibrePosition.page(ContentFormat.COMIC, "epubcfi(/2/4/6@50:50)")).isEqualTo(3)
    }

    @Test
    fun aPdfCarriesItsPageAsALabel() {
        val cfi = CalibrePosition.cfi(ContentFormat.PDF, 0.5, 12)

        assertThat(cfi).isEqualTo("epubcfi(/2/4[page-12])")
        assertThat(CalibrePosition.page(ContentFormat.PDF, cfi)).isEqualTo(12)
    }

    @Test
    fun aPositionThatNamesNoPageGivesNone() {
        assertThat(CalibrePosition.page(ContentFormat.PDF, "epubcfi(/2/4/8/1:20)")).isNull()
        assertThat(CalibrePosition.page(ContentFormat.COMIC, "epubcfi(/2/4)")).isNull()
        assertThat(CalibrePosition.page(ContentFormat.EPUB, "epubcfi(/4/4/14)")).isNull()
        assertThat(CalibrePosition.page(ContentFormat.COMIC, null)).isNull()
    }
}
