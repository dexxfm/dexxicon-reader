package net.dexxicon.reader.core.data.catalog

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.data.pairing.PairMatch
import net.dexxicon.reader.core.data.pairing.PairedTitle
import net.dexxicon.reader.core.data.pairing.choosePair
import net.dexxicon.reader.core.data.pairing.libraryPairs
import net.dexxicon.reader.core.datastore.PairingSettings
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookCopy
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import org.junit.Test

/**
 * issue #755 — a BookOrbit book merged with its audiobook is listed as its text and, beside it,
 * its audiobook half, which pairs with it as one book (issue #617).
 */
class BookOrbitMergedBooksTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
    private val server = Server(id = "bo", displayName = "BookOrbit", baseUrl = "https://orbit.test", type = ServerType.BOOKORBIT)
    private val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val bodies: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val merged = mutableListOf<Pair<String, List<String>>>()

    /** The merged book: an EPUB and an M4B, [primary] naming which BookOrbit calls primary. */
    private fun mergedBook(primary: String = "epub") = """
        {"id":42,"title":"Fall","authors":["Neal Stephenson"],"coverAspectRatio":"${if (primary == "m4b") "1/1" else "2/3"}",
         "files":[
           {"id":7,"format":"epub","role":"${if (primary == "epub") "primary" else "content"}","sizeBytes":1000,"filename":"Fall.epub"},
           {"id":8,"format":"m4b","role":"${if (primary == "m4b") "primary" else "content"}","sizeBytes":9000,"filename":"Fall.m4b","durationSeconds":3600},
           {"id":9,"format":"jpg","role":"cover","sizeBytes":10}
         ],
         "audioMetadata":{"durationSeconds":3600,"chapters":[{"title":"One","startMs":0}]}}
    """.trimIndent()

    private val plainEpub = """{"id":43,"title":"Anathem","authors":["Neal Stephenson"],"files":[{"id":10,"format":"epub","role":"primary","sizeBytes":5}]}"""
    private val plainAudiobook = """{"id":44,"title":"Seveneves","authors":["Neal Stephenson"],"files":[{"id":11,"format":"m4b","role":"primary","sizeBytes":5}]}"""

    private val manifest = """{"revision":"r1","assets":[{"assetId":"aud_1","sequence":0,"fileId":8,"format":"m4b","durationMs":3600000,"sizeBytes":9000}]}"""

    private fun source(book: String = mergedBook(), page: String = """{"items":[$book],"total":1,"page":0,"size":50}"""): BookOrbitCatalogSource {
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            requests += path
            bodies += request.body.toByteArray().decodeToString()
            val body = when {
                path.endsWith("/manifest") -> manifest
                path.endsWith("/books/query") || path.contains("/libraries/") -> page
                else -> book
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }
        return BookOrbitCatalogSource(BookOrbitBrowseApi(client)) { serverId, ids -> merged += serverId to ids }
    }

    private fun listed(source: BookOrbitCatalogSource, formats: Set<ContentFormat>? = null): List<BookSummary> = runBlocking {
        val page = source.books(server, null, null, BookSort.TITLE, 0, 50, formats)
        (page as Outcome.Success).value.books
    }

    @Test
    fun `a merged book is listed as its text and, beside it, its audiobook half`() {
        val books = listed(source())

        assertThat(books.map { it.id }).containsExactly("42", AudiobookHalf.idOf("42")).inOrder()
        val (text, audio) = books
        assertThat(text.format).isEqualTo(ContentFormat.EPUB)
        assertThat(audio.format).isEqualTo(ContentFormat.AUDIOBOOK)
        // Each with its own cover, in its own frame.
        assertThat(text.coverUrl).isEqualTo("https://orbit.test/api/v1/books/42/cover?medium=ebook")
        assertThat(audio.coverUrl).isEqualTo("https://orbit.test/api/v1/books/42/cover?medium=audio")
        assertThat(text.coverAspect).isEqualTo(0.66f)
        assertThat(audio.coverAspect).isEqualTo(1f)
        assertThat(audio.title).isEqualTo("Fall")
        // The text is primary here: nothing was kept for it as an audiobook.
        assertThat(merged).isEmpty()
    }

    @Test
    fun `books that hold one kind are listed once, as before`() {
        val page = """{"items":[$plainEpub,$plainAudiobook],"total":2,"page":0,"size":50}"""
        val books = listed(source(page = page))

        assertThat(books.map { it.id to it.format }).containsExactly(
            "43" to ContentFormat.EPUB,
            "44" to ContentFormat.AUDIOBOOK,
        ).inOrder()
        assertThat(books.first().coverUrl).isEqualTo("https://orbit.test/api/v1/books/43/cover")
    }

    @Test
    fun `a format filter lists only the half that was asked for`() {
        assertThat(listed(source(), setOf(ContentFormat.AUDIOBOOK)).map { it.id }).containsExactly(AudiobookHalf.idOf("42"))
        assertThat(listed(source(), setOf(ContentFormat.EPUB)).map { it.id }).containsExactly("42")
        // Both formats asked for: both halves.
        assertThat(listed(source(), setOf(ContentFormat.EPUB, ContentFormat.AUDIOBOOK))).hasSize(2)
    }

    @Test
    fun `a merged book whose text is a MOBI with an EPUB beside it opens the EPUB`() {
        // issue #620 — the EPUB wins over a file the app would have to convert.
        val book = mergedBook().replace(
            """{"id":7,"format":"epub","role":"primary"""",
            """{"id":6,"format":"mobi","role":"primary","sizeBytes":800,"filename":"Fall.mobi"},{"id":7,"format":"epub","role":"content"""",
        )
        val source = source(book)

        assertThat(listed(source).map { it.id to it.format }).containsExactly(
            "42" to ContentFormat.EPUB,
            AudiobookHalf.idOf("42") to ContentFormat.AUDIOBOOK,
        ).inOrder()
        val detail = (runBlocking { source.detail(server, "42") } as Outcome.Success).value
        assertThat(detail.acquisitions.single().href).isEqualTo("https://orbit.test/api/v1/books/files/7/serve")
        assertThat(detail.fileExtension).isEqualTo("epub")
    }

    @Test
    fun `the book's own id is always its text, even when the audiobook is the primary file`() {
        val source = source(mergedBook(primary = "m4b"))
        val books = listed(source)

        assertThat(books.map { it.id to it.format }).containsExactly(
            "42" to ContentFormat.EPUB,
            AudiobookHalf.idOf("42") to ContentFormat.AUDIOBOOK,
        ).inOrder()
        // The server's square frame is the audiobook's; the text keeps a book's.
        assertThat(books.first().coverAspect).isEqualTo(0.66f)
        // What the app kept for it as an audiobook, under its own id, is to move to the half.
        assertThat(merged).containsExactly("bo" to listOf("42"))

        val detail = (runBlocking { source.detail(server, "42") } as Outcome.Success).value
        assertThat(detail.summary.format).isEqualTo(ContentFormat.EPUB)
        assertThat(detail.acquisitions.single().href).isEqualTo("https://orbit.test/api/v1/books/files/7/serve")
        assertThat(detail.fileExtension).isEqualTo("epub")
        assertThat(detail.audio).isNull()
    }

    @Test
    fun `the audiobook half's details are the book's audiobook, streamed under the book's own id`() {
        val source = source()
        val detail = (runBlocking { source.detail(server, AudiobookHalf.idOf("42")) } as Outcome.Success).value

        assertThat(detail.summary.id).isEqualTo(AudiobookHalf.idOf("42"))
        assertThat(detail.summary.format).isEqualTo(ContentFormat.AUDIOBOOK)
        assertThat(detail.acquisitions.single().href).isEqualTo("https://orbit.test/api/v1/audiobooks/42/assets/aud_1/content")
        assertThat(detail.fileExtension).isEqualTo("m4b")
        assertThat(detail.fileSizeBytes).isEqualTo(9000L)
        assertThat(detail.audio?.durationMs).isEqualTo(3_600_000L)
        assertThat(detail.readAlong).isNull()
        // Asked of the server by the book's own id, never the half's.
        assertThat(requests).containsExactly("/api/v1/books/42", "/api/v1/audiobooks/42/manifest").inOrder()

        val text = (runBlocking { source.detail(server, "42") } as Outcome.Success).value
        assertThat(text.summary.format).isEqualTo(ContentFormat.EPUB)
        assertThat(text.acquisitions.single().href).isEqualTo("https://orbit.test/api/v1/books/files/7/serve")
    }

    @Test
    fun `the half of a book that is no longer merged is gone`() {
        val outcome = runBlocking { source(plainEpub).detail(server, AudiobookHalf.idOf("43")) }

        assertThat((outcome as Outcome.Failure).error).isInstanceOf(DexxiconError.NotFound::class.java)
    }

    @Test
    fun `the text and its half pair as one book, automatic pairing on or off`() {
        val books = listed(source())
        fun aggregated(summary: BookSummary) = AggregatedBook(
            title = summary.title,
            authors = summary.authors,
            format = summary.format,
            coverUrl = summary.coverUrl,
            copies = listOf(BookCopy(server.id, server.displayName, summary.id)),
        )
        val pairs = libraryPairs(books.map(::aggregated), byHand = emptyMap(), autoPair = false)
        assertThat(pairs.books).hasSize(1)
        assertThat(pairs.audiobooks).hasSize(1)

        val half = books.last()
        val found = listOf(PairedTitle(server.id, server.displayName, half.id, half.title, half.authorLine, half.coverUrl, half.format, PairMatch.SAME_BOOK))
        assertThat(AudiobookHalf.sameBook("bo::42", "bo::${half.id}")).isTrue()
        val lookup = choosePair("bo::42", wantsAudio = true, found, PairingSettings(autoPair = false))
        assertThat(lookup.paired?.bookId).isEqualTo(AudiobookHalf.idOf("42"))
    }
}
