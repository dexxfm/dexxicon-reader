package net.dexxicon.reader.core.media

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CastStreamTest {

    private fun book(mimeType: String? = "audio/mpeg", castBlock: CastBlock? = null) = PlayableAudiobook(
        mediaId = "server::book",
        uri = "https://example.test/stream",
        title = "Book",
        author = null,
        artworkUri = null,
        startPositionMs = 0L,
        durationMs = 1_000L,
        castBlock = castBlock,
        mimeType = mimeType,
    )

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
    fun `a book that can't be cast is never served`() {
        val choice = book(castBlock = CastBlock.SEVERAL_FILES)
            .streamFor(casting = true) { _, _ -> error("not asked") }

        assertThat(choice.leaveCast).isEqualTo(CastBlock.SEVERAL_FILES)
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
