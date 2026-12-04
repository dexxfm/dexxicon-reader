package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitMediaOverlayItem
import net.dexxicon.reader.core.serverapi.browse.BookOrbitMediaOverlayPlaylist
import net.dexxicon.reader.core.serverapi.browse.BookOrbitMediaOverlayResource
import net.dexxicon.reader.core.serverapi.browse.BookOrbitMediaOverlaySection
import org.junit.Test

/** issue #495 — BookOrbit's read-along routes and the playlist they give. */
class ReadAlongRepositoryTest {

    private val server = Server(id = "s", displayName = "Orbit", baseUrl = "https://orbit.example/", type = ServerType.BOOKORBIT)

    @Test
    fun `each segment of an audio path is escaped in its stream URL`() {
        assertThat(bookOrbitAudioUrl(server, "12", 34, "/OEBPS/Audio/Chapter 1 (intro).mp3"))
            .isEqualTo("https://orbit.example/api/v1/epub/12/media-overlay/file/OEBPS/Audio/Chapter%201%20%28intro%29.mp3?fileId=34")
        assertThat(bookOrbitAudioUrl(server, "12", 34, "audio/caf%C3%A9.m4a"))
            .isEqualTo("https://orbit.example/api/v1/epub/12/media-overlay/file/audio/caf%C3%A9.m4a?fileId=34")
    }

    @Test
    fun `the audioless download is the same file as its serve URL`() {
        assertThat(canonicalBookFileUrl("https://orbit.example/api/v1/books/files/34/audioless-epub/download"))
            .isEqualTo("https://orbit.example/api/v1/books/files/34/serve")
        assertThat(canonicalBookFileUrl("https://orbit.example/api/v1/books/files/34/serve"))
            .isEqualTo("https://orbit.example/api/v1/books/files/34/serve")
        assertThat(canonicalBookFileUrl("file:///data/book.epub")).isEqualTo("file:///data/book.epub")
        assertThat(canonicalBookFileUrl(null)).isNull()
    }

    @Test
    fun `the server's playlist becomes clips, sections and the audio's size`() {
        val playlist = BookOrbitMediaOverlayPlaylist(
            durationSeconds = 12.5,
            items = listOf(
                BookOrbitMediaOverlayItem(0, "OEBPS/ch1.xhtml", "s1", "OEBPS/a1.mp3", 0.0, 2.0),
                BookOrbitMediaOverlayItem(0, "OEBPS/ch1.xhtml", "s2", "OEBPS/a1.mp3", 2.0, null),
            ),
            sections = listOf(BookOrbitMediaOverlaySection(0, "OEBPS/ch1.xhtml", "One", 0.0)),
            resources = listOf(
                BookOrbitMediaOverlayResource("OEBPS/a1.mp3", "audio/mpeg", 1_000_000),
                BookOrbitMediaOverlayResource("OEBPS/a2.mp3", "audio/mpeg", 500_000),
                BookOrbitMediaOverlayResource("OEBPS/ch1.smil", "application/smil+xml", 4_000),
            ),
        ).toPlaylist()

        assertThat(playlist.clips.map { it.fragment }).containsExactly("s1", "s2").inOrder()
        assertThat(playlist.clips[1].end).isNull()
        assertThat(playlist.sectionLabel(1)).isEqualTo("One")
        assertThat(playlist.durationSeconds).isEqualTo(12.5)
        assertThat(playlist.audioBytes).isEqualTo(1_500_000)
    }

    @Test
    fun `a playlist without sizes has no audio size`() {
        assertThat(BookOrbitMediaOverlayPlaylist().toPlaylist().audioBytes).isNull()
    }

    @Test
    fun `Read along is taken once, by the book it was asked for`() {
        PendingReadAlong.set("s", "1")
        assertThat(PendingReadAlong.isSet("s", "2")).isFalse()
        assertThat(PendingReadAlong.isSet("s", "1")).isTrue()
        assertThat(PendingReadAlong.take("s", "2")).isFalse()
        assertThat(PendingReadAlong.take("s", "1")).isTrue()
        assertThat(PendingReadAlong.take("s", "1")).isFalse()
    }
}
