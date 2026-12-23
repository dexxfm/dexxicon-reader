package net.dexxicon.reader.core.serverapi.browse

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.utils.io.writeStringUtf8
import io.ktor.utils.io.writer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.seconds

/** issue #890 — BookOrbit's narration playlist, read as it arrives. */
class BookOrbitReadAlongApiTest {

    private val server = CoroutineScope(Dispatchers.Default + Job())

    @AfterTest
    fun stopServer() = server.cancel()

    /** A server that writes its answer piece by piece, waiting for the reader when it's behind. */
    private fun api(write: suspend (send: suspend (String) -> Unit) -> Unit) = BookOrbitReadAlongApi(
        HttpClient(
            MockEngine {
                val body = server.writer { write { channel.writeStringUtf8(it) } }.channel
                respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json; charset=utf-8"))
            },
        ),
    )

    /** An item with every field BookOrbit 3.13 sends (`EpubMediaOverlayPlaylistItem`). */
    private fun item(i: Int): String {
        val chapter = i / WORDS_PER_CHAPTER
        return """{"index":$i,"sectionIndex":$chapter,"smilHref":"OEBPS/MediaOverlays/ch$chapter.smil",""" +
            """"textHref":"OEBPS/text/ch$chapter.xhtml","textFragment":"ch$chapter-s${i / 12}-w${i % 12}",""" +
            """"audioHref":"OEBPS/Audio/ch$chapter.mp4","audioMimeType":"audio/mp4","clipBeginSeconds":${i / 4.0},""" +
            """"clipEndSeconds":${if (i % 100 == 99) "null" else "${i / 4.0 + 0.25}"},"durationSeconds":0.25,"label":"Chapter “$chapter”"}"""
    }

    private suspend fun writeBook(words: Int, send: suspend (String) -> Unit) {
        send("""{"bookId":7,"fileId":34,"durationSeconds":${words / 4.0},"items":[""")
        for (i in 0 until words) send((if (i == 0) "" else ",") + item(i))
        send(
            """],"sections":[{"index":0,"href":"OEBPS/text/ch0.xhtml","label":"Chapter “0”","smilHref":"x.smil","startSeconds":0,"durationSeconds":null}],""" +
                """"resources":[{"href":"OEBPS/Audio/ch0.mp4","mediaType":"audio/mp4","size":5000000000}]}""",
        )
    }

    @Test
    fun aNovelOfSingleWordsIsReadInOrderSharingItsAddresses() = runTest(timeout = 60.seconds) {
        val playlist = api { send -> writeBook(WORDS, send) }.mediaOverlay(URL)

        assertEquals(WORDS, playlist.items.size)
        assertEquals(WORDS / 4.0, playlist.durationSeconds)
        assertEquals("Chapter “0”", playlist.sections.single().label)
        assertEquals(5_000_000_000, playlist.resources.single().size)
        playlist.items.forEachIndexed { i, clip ->
            val chapter = i / WORDS_PER_CHAPTER
            assertEquals("OEBPS/text/ch$chapter.xhtml", clip.textHref)
            assertEquals("OEBPS/Audio/ch$chapter.mp4", clip.audioHref)
            assertEquals("ch$chapter-s${i / 12}-w${i % 12}", clip.fragment)
            assertEquals(chapter, clip.sectionIndex)
            assertEquals(i / 4.0, clip.begin)
            if (i % 100 == 99) assertNull(clip.end) else assertEquals(i / 4.0 + 0.25, clip.end)
            // One copy of each address, not one for each word.
            assertSame(playlist.items[chapter * WORDS_PER_CHAPTER].textHref, clip.textHref)
            assertSame(playlist.items[chapter * WORDS_PER_CHAPTER].audioHref, clip.audioHref)
        }
    }

    @Test
    fun theAudiosSizeIsReadPastTheClips() = runTest(timeout = 60.seconds) {
        val resources = api { send -> writeBook(2_000, send) }.mediaOverlayResources(URL)
        assertEquals(listOf(BookOrbitMediaOverlayResource("OEBPS/Audio/ch0.mp4", "audio/mp4", 5_000_000_000)), resources)
    }

    @Test
    fun anAnswerWithoutClipsHasNone() = runTest {
        assertEquals(BookOrbitMediaOverlayPlaylist(), api { it("{}") }.mediaOverlay(URL))
        assertEquals(emptyList(), api { it("""{"items":[]}""") }.mediaOverlay(URL).items)
    }

    @Test
    fun anAnswerCutShortFails() = runTest {
        assertFailsWith<SerializationException> {
            api { send -> send("""{"items":[${item(0)},{"textHref":"a.xh""") }.mediaOverlay(URL)
        }
    }

    /** Waiting for the whole answer before reading it would never end here. */
    @Test
    fun theAnswerIsReadWhileItArrives() = runTest {
        val endless = api { send ->
            send("""{"items":[${item(0)},""")
            while (true) send("nonsense ".repeat(1_000))
        }
        // On a real clock: a test's own would run the timeout out at once.
        withContext(Dispatchers.Default) {
            withTimeout(20.seconds) { assertFailsWith<SerializationException> { endless.mediaOverlay(URL) } }
        }
    }

    private companion object {
        const val URL = "https://orbit.test/api/v1/epub/7/media-overlay?fileId=34"
        const val WORDS = 60_000
        const val WORDS_PER_CHAPTER = 4_000
    }
}
