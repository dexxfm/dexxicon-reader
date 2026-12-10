package net.dexxicon.reader.core.data.download

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #679 — what a download is saved as. */
class DownloadNamesTest {

    @Test
    fun plainIdsKeepTheirNames() {
        assertThat(downloadFileStem("42")).isEqualTo("42")
        assertThat(downloadFileStem("li_8f3a-c.2")).isEqualTo("li_8f3a-c.2")
    }

    @Test
    fun aPathBecomesOneFileName() {
        val stem = downloadFileStem("Audio/Paper Moons.m4b")
        assertThat(stem).doesNotContain("/")
        assertThat(stem).startsWith("Audio_Paper_Moons.m4b_")
        assertThat(stem).matches("[A-Za-z0-9._-]+")
        // The same id always gets the same name.
        assertThat(downloadFileStem("Audio/Paper Moons.m4b")).isEqualTo(stem)
    }

    @Test
    fun idsThatCleanUpAlikeStayApart() {
        assertThat(downloadFileStem("a/b")).isNotEqualTo(downloadFileStem("a_b"))
        assertThat(downloadFileStem("a/b")).isNotEqualTo(downloadFileStem("a:b"))
        assertThat(downloadFileStem("..")).isNotEqualTo("..")
        assertThat(downloadFileStem("")).isNotEmpty()
    }

    @Test
    fun aVeryLongPathStaysShort() {
        val stem = downloadFileStem("Audio/" + "x".repeat(500) + "/book.epub")
        assertThat(stem.length).isAtMost(90)
        // The end of the path, where the file's own name is, is what's kept.
        assertThat(stem).matches(".*_book\\.epub_[0-9a-f]{8}")
    }
}
