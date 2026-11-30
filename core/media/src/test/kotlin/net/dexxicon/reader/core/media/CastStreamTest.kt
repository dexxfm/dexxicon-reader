package net.dexxicon.reader.core.media

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CastStreamTest {

    private fun book(castUri: String? = null, mimeType: String? = "audio/mpeg") = PlayableAudiobook(
        mediaId = "server::book",
        uri = "https://example.test/stream",
        title = "Book",
        author = null,
        artworkUri = null,
        startPositionMs = 0L,
        durationMs = 1_000L,
        castUri = castUri,
        mimeType = mimeType,
    )

    @Test
    fun `the phone plays the stream itself`() {
        val choice = book(castUri = "https://example.test/stream?token=t").streamFor(casting = false)

        assertThat(choice).isEqualTo(StreamChoice("https://example.test/stream", null, mustLeaveCast = false))
    }

    @Test
    fun `a Cast receiver gets the address with the token, and the type`() {
        val choice = book(castUri = "https://example.test/stream?token=t").streamFor(casting = true)

        assertThat(choice)
            .isEqualTo(StreamChoice("https://example.test/stream?token=t", "audio/mpeg", mustLeaveCast = false))
    }

    @Test
    fun `a book that can't be cast sends playback back to the phone`() {
        assertThat(book(castUri = null).streamFor(casting = true).mustLeaveCast).isTrue()
    }

    @Test
    fun `an unknown type still gets one for the receiver`() {
        val choice = book(castUri = "https://example.test/c", mimeType = null).streamFor(casting = true)

        assertThat(choice.mimeType).isEqualTo(FALLBACK_CAST_MIME_TYPE)
    }
}
