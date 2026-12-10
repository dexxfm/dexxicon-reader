package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #674 — an audiobook downloaded as several files. */
class DownloadPartsTest {

    private val parts = listOf(
        DownloadPart("https://host/a/01.mp3", 90_000, "mp3", 900),
        DownloadPart("https://host/a/02.mp3", 75_000, "mp3", 750),
        DownloadPart("https://host/a/03.m4a", 80_000, "m4a", 800),
    )

    @Test
    fun `files are numbered in play order and keep their own type`() {
        assertThat(parts.mapIndexed { i, p -> p.fileName(i) }).containsExactly("001.mp3", "002.mp3", "003.m4a").inOrder()
        assertThat(DownloadPart("u", 1, null).fileName(11)).isEqualTo("012.audio")
        // An odd extension from the server never makes an odd file name.
        assertThat(DownloadPart("u", 1, "../x").fileName(0)).isEqualTo("001.audio")
    }

    @Test
    fun `only a book of several files is downloaded in parts`() {
        val one = AudiobookInfo(durationMs = 1_000, tracks = listOf(AudioTrack("u", 0, 1_000)))
        assertThat(one.downloadParts()).isEmpty()
        assertThat(AudiobookInfo(durationMs = 1_000).downloadParts()).isEmpty()

        val several = AudiobookInfo(
            durationMs = 3_000,
            tracks = listOf(AudioTrack("a", 0, 1_000, "mp3", 10), AudioTrack("b", 1_000, 2_000, "mp3")),
        )
        assertThat(several.downloadParts()).containsExactly(
            DownloadPart("a", 1_000, "mp3", 10),
            DownloadPart("b", 2_000, "mp3", null),
        ).inOrder()
    }

    @Test
    fun `local tracks play the saved files end to end`() {
        val tracks = parts.localTracks("/data/library/s1/Book.parts/")
        assertThat(tracks.map { it.url }).containsExactly(
            "file:///data/library/s1/Book.parts/001.mp3",
            "file:///data/library/s1/Book.parts/002.mp3",
            "file:///data/library/s1/Book.parts/003.m4a",
        ).inOrder()
        assertThat(tracks.map { it.startMs }).containsExactly(0L, 90_000L, 165_000L).inOrder()
        assertThat(tracks.map { it.durationMs }).containsExactly(90_000L, 75_000L, 80_000L).inOrder()
        assertThat(tracks.last().fileExtension).isEqualTo("m4a")
    }

    @Test
    fun `the book's size is the server's sizes when it gave them all`() {
        assertThat(parts.estimatedTotalBytes(emptyMap())).isEqualTo(2_450)
        // A file's real size replaces the server's once it's saved.
        assertThat(parts.estimatedTotalBytes(mapOf(0 to 1_000L))).isEqualTo(2_550)
    }

    @Test
    fun `without every size, the book's size is worked out from what is known`() {
        val unsized = parts.map { it.copy(sizeBytes = null) }
        assertThat(unsized.estimatedTotalBytes(emptyMap())).isNull()
        // 900 bytes for 90 s: 10 bytes a second over the whole 245 s.
        assertThat(unsized.estimatedTotalBytes(mapOf(0 to 900L))).isEqualTo(2_450)
        assertThat(emptyList<DownloadPart>().estimatedTotalBytes(emptyMap())).isNull()
        // Without lengths there is nothing to go by.
        val noLengths = unsized.map { it.copy(durationMs = 0) }
        assertThat(noLengths.estimatedTotalBytes(mapOf(0 to 900L))).isNull()
    }

    @Test
    fun `parts and chapters are kept and read back as they were`() {
        val chapters = listOf(Chapter("Arrival", 0), Chapter("Storm Night", 170_000))
        val text = DownloadPartsCodec.encode(parts, chapters)
        assertThat(text).isNotNull()
        assertThat(DownloadPartsCodec.decode(text)).isEqualTo(parts to chapters)
    }

    @Test
    fun `a download of one file keeps nothing, and unreadable text reads as nothing`() {
        assertThat(DownloadPartsCodec.encode(emptyList(), listOf(Chapter("x", 0)))).isNull()
        assertThat(DownloadPartsCodec.decode(null)).isEqualTo(emptyList<DownloadPart>() to emptyList<Chapter>())
        assertThat(DownloadPartsCodec.decode("not json")).isEqualTo(emptyList<DownloadPart>() to emptyList<Chapter>())
    }
}
