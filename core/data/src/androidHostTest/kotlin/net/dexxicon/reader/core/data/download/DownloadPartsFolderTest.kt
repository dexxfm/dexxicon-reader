package net.dexxicon.reader.core.data.download

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.DownloadPart
import org.junit.Test

/** issue #674 — where a download of several files goes, and how far along it is. */
class DownloadPartsFolderTest {

    @Test
    fun `the folder is named from the book's id, path or not`() {
        assertThat(downloadPartsFolderName("42")).isEqualTo("42.parts")
        val folder = downloadPartsFolderName("Audio/The Quiet Lighthouse")
        assertThat(folder).doesNotContain("/")
        assertThat(folder).endsWith(".parts")
        assertThat(folder).isEqualTo(downloadPartsFolderName("Audio/The Quiet Lighthouse"))
    }

    private val parts = listOf(
        DownloadPart("a", 100_000, "mp3", null),
        DownloadPart("b", 100_000, "mp3", null),
        DownloadPart("c", 200_000, "mp3", null),
    )

    @Test
    fun `a retry starts from the files already saved`() {
        val progress = PartsProgress(parts, mapOf(0 to 1_000L))
        assertThat(progress.isSaved(0)).isTrue()
        assertThat(progress.isSaved(1)).isFalse()
        assertThat(progress.savedBytes).isEqualTo(1_000)
        // 1,000 bytes for the first 100 s of 400 s.
        assertThat(progress.totalBytes()).isEqualTo(4_000)
    }

    @Test
    fun `progress grows as files are saved and never shows less than is on the way`() {
        val progress = PartsProgress(parts, emptyMap())
        assertThat(progress.totalBytes()).isNull()
        assertThat(progress.totalBytes(inFlight = 500)).isNull()

        progress.saved(0, 1_000)
        progress.saved(1, 3_000)
        assertThat(progress.savedBytes).isEqualTo(4_000)
        assertThat(progress.totalBytes()).isEqualTo(8_000)
        // The last file is bigger than its length suggested: the total grows with it.
        assertThat(progress.totalBytes(inFlight = 6_000)).isEqualTo(10_000)
    }
}
