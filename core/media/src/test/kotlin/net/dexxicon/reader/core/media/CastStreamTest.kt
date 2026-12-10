package net.dexxicon.reader.core.media

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.AudioTrack
import org.junit.Test

class CastStreamTest {

    private fun book(
        mimeType: String? = "audio/mpeg",
        tracks: List<AudioTrack> = emptyList(),
        trackMimeTypes: List<String?> = emptyList(),
    ) = PlayableAudiobook(
        mediaId = "server::book",
        uri = "https://example.test/stream",
        title = "Book",
        author = null,
        artworkUri = null,
        startPositionMs = 0L,
        durationMs = 1_000L,
        mimeType = mimeType,
        tracks = tracks,
        trackMimeTypes = trackMimeTypes,
    )

    private val files = listOf(
        AudioTrack("https://example.test/1.mp3", startMs = 0L, durationMs = 600_000L),
        AudioTrack("https://example.test/2.m4a", startMs = 600_000L, durationMs = 300_000L),
        AudioTrack("https://example.test/3.mp3", startMs = 900_000L, durationMs = 450_000L),
    )

    /** Serves each address at its own made-up one on the phone. */
    private val servesEach: (String, String) -> Relayed = { uri, _ ->
        Relayed.At("http://192.168.1.2:4000/" + uri.substringAfterLast('/'))
    }

    private val served: (String, String) -> Relayed = { _, _ -> Relayed.At("http://192.168.1.2:4000/abc") }

    @Test
    fun `the phone plays the stream itself`() {
        val choice = book().streamFor(casting = false) { _, _ -> error("not asked") }

        assertThat(choice).isEqualTo(StreamChoice("https://example.test/stream", null))
    }

    @Test
    fun `a Cast receiver gets the phone's address, and the type`() {
        val choice = book().streamFor(casting = true, served)

        assertThat(choice).isEqualTo(StreamChoice("http://192.168.1.2:4000/abc", "audio/mpeg"))
    }

    @Test
    fun `the relay serves what the phone would play`() {
        var asked: Pair<String, String>? = null

        book().streamFor(casting = true) { uri, type ->
            asked = uri to type
            Relayed.At("http://192.168.1.2:4000/abc")
        }

        assertThat(asked).isEqualTo("https://example.test/stream" to "audio/mpeg")
    }

    @Test
    fun `the phone plays a book of several files from the server`() {
        val choice = book(tracks = files).streamFor(casting = false) { _, _ -> error("not asked") }

        assertThat(choice.tracks).isEqualTo(files)
        assertThat(choice.trackTypes).isEmpty()
    }

    @Test
    fun `every file of a book is served to the receiver, with its type`() {
        val choice = book(tracks = files, trackMimeTypes = listOf(null, "audio/mp4", null))
            .streamFor(casting = true, servesEach)

        assertThat(choice.leaveCast).isNull()
        assertThat(choice.tracks.map { it.url }).containsExactly(
            "http://192.168.1.2:4000/1.mp3",
            "http://192.168.1.2:4000/2.m4a",
            "http://192.168.1.2:4000/3.mp3",
        ).inOrder()
        assertThat(choice.tracks.map { it.durationMs }).isEqualTo(files.map { it.durationMs })
        assertThat(choice.trackTypes).containsExactly("audio/mpeg", "audio/mp4", "audio/mpeg").inOrder()
        assertThat(choice.uri).isEqualTo("http://192.168.1.2:4000/1.mp3")
        assertThat(choice.mimeType).isEqualTo("audio/mpeg")
    }

    @Test
    fun `the relay is asked for each file with its type`() {
        val asked = mutableListOf<Pair<String, String>>()

        book(tracks = files, trackMimeTypes = listOf(null, "audio/mp4", null)).streamFor(casting = true) { uri, type ->
            asked += uri to type
            Relayed.At("http://192.168.1.2:4000/x")
        }

        assertThat(asked).containsExactly(
            "https://example.test/1.mp3" to "audio/mpeg",
            "https://example.test/2.m4a" to "audio/mp4",
            "https://example.test/3.mp3" to "audio/mpeg",
        ).inOrder()
    }

    @Test
    fun `a file that can't be served sends the whole book back to the phone`() {
        val choice = book(tracks = files).streamFor(casting = true) { uri, _ ->
            if (uri.endsWith("2.m4a")) Relayed.No(CastBlock.NO_NETWORK) else Relayed.At("http://192.168.1.2:4000/x")
        }

        assertThat(choice.leaveCast).isEqualTo(CastBlock.NO_NETWORK)
        assertThat(choice.tracks).isEmpty()
    }

    @Test
    fun `files of no known type take the book's, or the fallback`() {
        val served = relayFiles(files, types = listOf("audio/mpeg"), servesEach) as RelayedFiles.At

        assertThat(served.tracks).hasSize(3)
        assertThat(book(mimeType = null, tracks = files).streamFor(casting = true, servesEach).trackTypes)
            .containsExactly(FALLBACK_CAST_MIME_TYPE, FALLBACK_CAST_MIME_TYPE, FALLBACK_CAST_MIME_TYPE)
    }

    @Test
    fun `no network to serve on sends playback back to the phone`() {
        val choice = book().streamFor(casting = true) { _, _ -> Relayed.No(CastBlock.NO_NETWORK) }

        assertThat(choice.leaveCast).isEqualTo(CastBlock.NO_NETWORK)
        assertThat(choice.uri).isEqualTo("https://example.test/stream")
    }

    @Test
    fun `an unknown type still gets one for the receiver`() {
        val choice = book(mimeType = null).streamFor(casting = true, served)

        assertThat(choice.mimeType).isEqualTo(FALLBACK_CAST_MIME_TYPE)
    }

    @Test
    fun `every reason has something to say`() {
        CastBlock.entries.forEach { assertThat(castRefusalMessage(it)).isNotEmpty() }
    }
}
