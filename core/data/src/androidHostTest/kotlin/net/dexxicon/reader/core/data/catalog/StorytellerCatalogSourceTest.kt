package net.dexxicon.reader.core.data.catalog

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.StorytellerApi
import org.junit.Test

/** issue #354 — Storyteller's book list, mocked with the shapes its 2.14 API returns. */
class StorytellerCatalogSourceTest {

    private val server = Server(
        id = "s",
        displayName = "Storyteller",
        baseUrl = "https://st.test/",
        type = ServerType.STORYTELLER,
        authMode = AuthMode.NATIVE,
    )
    private val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())

    private fun file(size: Long = 1000, path: String? = "/books/x.epub", missing: String = "0") =
        """{"uuid":"f","filepath":${path?.let { "\"$it\"" } ?: "null"},"missing":$missing,"fileSize":$size}"""

    private fun book(
        uuid: String,
        title: String,
        createdAt: String,
        author: String = "Neal Stephenson",
        series: String = "[]",
        collections: String = "[]",
        status: String = "To read",
        position: String = "null",
        ebook: String? = file(),
        readaloud: String? = null,
        audiobook: String? = null,
    ) = """
        {"uuid":"$uuid","id":1,"title":"$title","subtitle":null,"language":"en","description":"<p>A <b>long</b> book.</p>",
         "publicationDate":"2015-05-19T00:00:00.000Z","createdAt":"$createdAt","updatedAt":"$createdAt",
         "authors":[{"uuid":"a","name":"$author"}],"narrators":[{"uuid":"n","name":"Mary Robinette Kowal"}],
         "creators":[],"series":$series,"tags":[{"uuid":"t","name":"Science fiction"}],"collections":$collections,
         "identifiers":[],"externalData":[],
         "status":{"uuid":"st-$status","name":"$status"},"position":$position,
         "ebook":${ebook ?: "null"},"audiobook":${audiobook ?: "null"},"readaloud":${readaloud ?: "null"}}
    """.trimIndent()

    private val books = listOf(
        book(
            "b1", "Seveneves", "2026-10-01 10:00:00",
            series = """[{"uuid":"s1","name":"Standalones","featured":1,"position":2}]""",
            collections = """[{"uuid":"c1","name":"Sci-fi"}]""",
            status = "Reading",
            // The locator as text: kysely's nested JSON can come back that way.
            position = """{"uuid":"p","locator":"{\"href\":\"OEBPS/ch3.xhtml\",\"type\":\"application/xhtml+xml\",\"locations\":{\"progression\":0.5,\"totalProgression\":0.31}}","timestamp":1764900000000}""",
        ),
        book(
            "b2", "Anathem", "2026-10-03 10:00:00",
            series = """[{"uuid":"s1","name":"Standalones","featured":0,"position":1}]""",
            ebook = null,
            readaloud = """{"uuid":"r","filepath":"/books/anathem-readaloud.epub","missing":0,"fileSize":90000,"status":"ALIGNED"}""",
        ),
        book("b3", "Audio only", "2026-10-04 10:00:00", ebook = null, audiobook = file(5000, "/books/audio")),
        book("b4", "Missing", "2026-10-05 10:00:00", ebook = file(missing = "1")),
        book(
            "b5", "Cryptonomicon", "2026-10-02 10:00:00", author = "Someone Else",
            status = "Reading",
            position = """{"uuid":"p","locator":{"href":"text/ch1.xhtml","type":"application/xhtml+xml","locations":{"totalProgression":0.8}},"timestamp":1764999999000}""",
        ),
    )

    private fun source(list: List<String> = books): StorytellerCatalogSource {
        val engine = MockEngine { request ->
            requests += request
            val body = when (request.url.encodedPath) {
                "/api/v2/books" -> list.joinToString(",", "[", "]")
                "/api/v2/collections" -> """[{"uuid":"c1","name":"Sci-fi","description":null,"public":1}]"""
                "/api/v2/books/b1" -> books[0]
                "/api/v2/books/b2" -> books[1]
                "/api/v2/books/b3" -> books[2]
                "/api/v2/books/b3/listen/manifest.json" -> """
                    {"metadata":{"duration":90.0},"readingOrder":[
                      {"href":"00000-00001.mp3","type":"audio/mpeg","duration":60.0,"title":"One"},
                      {"href":"00000-00002.mp3","type":"audio/mpeg","duration":30.0,"title":"Two"}],"toc":[]}
                """.trimIndent()
                else -> return@MockEngine respond("""{"message":"no"}""", HttpStatusCode.NotFound)
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        return StorytellerCatalogSource(
            StorytellerApi(
                HttpClient(engine) {
                    expectSuccess = true
                    install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
                },
            ),
        )
    }

    private fun <T> Outcome<T>.value(): T = (this as Outcome.Success).value

    @Test
    fun aReadAlongBookCarriesItsOwnNarration() = runTest {
        // issue #529 — Anathem has only its read-along EPUB: that's what opens and what narrates.
        val anathem = source().detail(server, "b2").value()
        val info = anathem.readAlong!!
        assertThat(info.embedded).isTrue()
        assertThat(info.href).isEqualTo("https://st.test/api/v2/books/b2/files?format=readaloud")
        assertThat(anathem.primaryAcquisition?.href).isEqualTo(info.href)
        assertThat(info.sizeBytes).isEqualTo(90000L)
        // No plain ebook beside it: nothing to choose between when downloading.
        assertThat(info.hasTextOnly).isFalse()
        assertThat(source().detail(server, "b1").value().readAlong).isNull()
    }

    @Test
    fun withAnEbookTooBookOnlyIsTheEbook() {
        val both = Json { ignoreUnknownKeys = true; explicitNulls = false }.decodeFromString(
            net.dexxicon.reader.core.serverapi.browse.StorytellerBook.serializer(),
            book(
                "b6", "Both", "2026-10-06 10:00:00",
                ebook = file(2000),
                readaloud = """{"uuid":"r","filepath":"/books/both.epub","missing":0,"fileSize":80000,"duration":3600.5,"status":"ALIGNED"}""",
            ),
        )
        val info = StorytellerCatalogSource.readAlongOf(server, both)!!
        assertThat(info.textOnlyHref).isEqualTo("https://st.test/api/v2/books/b6/files?format=ebook")
        assertThat(info.textOnlyBytes).isEqualTo(2000L)
        assertThat(info.hasTextOnly).isTrue()
        assertThat(info.durationSeconds).isEqualTo(3600.5)
        // Flagged missing: no narration to offer.
        val missing = both.copy(readaloud = both.readaloud!!.copy(missing = Json.parseToJsonElement("1")))
        assertThat(StorytellerCatalogSource.readAlongOf(server, missing)).isNull()
    }

    @Test
    fun booksThatOpenAreListedNewestFirst() = runTest {
        val page = source().books(server, null, null, BookSort.RECENT, 0, 10).value()

        // An ebook flagged missing can't be opened; an audiobook alone plays (issue #529).
        assertThat(page.books.map { it.title }).containsExactly("Audio only", "Anathem", "Cryptonomicon", "Seveneves").inOrder()
        assertThat(page.total).isEqualTo(4)
        assertThat(page.books.first().format).isEqualTo(ContentFormat.AUDIOBOOK)
        val seveneves = page.books.last()
        assertThat(seveneves.id).isEqualTo("b1")
        assertThat(seveneves.format).isEqualTo(ContentFormat.EPUB)
        assertThat(seveneves.authors).containsExactly("Neal Stephenson")
        assertThat(seveneves.series).isEqualTo("Standalones")
        assertThat(seveneves.seriesIndex).isEqualTo(2.0)
        assertThat(seveneves.seriesId).isEqualTo("s1")
        assertThat(seveneves.coverUrl).isEqualTo("https://st.test/api/v2/books/b1/cover")
    }

    @Test
    fun unreadOnlyLeavesFinishedBooksOutBeforePaging() = runTest {
        // issue #832 — the whole list is here, so a page is full of unread books.
        val source = source(
            listOf(
                book("r1", "Alpha", "2026-10-01 10:00:00", status = "Read"),
                book("r2", "Beta", "2026-10-02 10:00:00"),
                book("r3", "Gamma", "2026-10-03 10:00:00", status = "Reading"),
            ),
        )

        val page = source.books(server, null, null, BookSort.TITLE, 0, 2, unreadOnly = true).value()
        val all = source.books(server, null, null, BookSort.TITLE, 0, 2).value()

        assertThat(page.books.map { it.title }).containsExactly("Beta", "Gamma").inOrder()
        assertThat(page.hasMore).isFalse()
        assertThat(page.books.map { it.readingStatus }).containsExactly(ReadingStatus.UNREAD, ReadingStatus.READING).inOrder()
        assertThat(all.books.first().readingStatus).isEqualTo(ReadingStatus.READ)
    }

    @Test
    fun theListIsFetchedOnceThenSearchedSortedAndPagedHere() = runTest {
        val source = source()
        val first = source.books(server, null, null, BookSort.TITLE, 0, 2).value()
        val second = source.books(server, null, null, BookSort.TITLE, 1, 2).value()
        val found = source.books(server, null, "someone", BookSort.TITLE, 0, 10).value()
        val narrated = source.books(server, null, "kowal", BookSort.TITLE, 0, 10).value()

        assertThat(first.books.map { it.title }).containsExactly("Anathem", "Audio only").inOrder()
        assertThat(first.hasMore).isTrue()
        assertThat(second.books.map { it.title }).containsExactly("Cryptonomicon", "Seveneves").inOrder()
        assertThat(second.hasMore).isFalse()
        assertThat(found.books.map { it.title }).containsExactly("Cryptonomicon")
        assertThat(narrated.books).hasSize(4)
        assertThat(requests.count { it.url.encodedPath == "/api/v2/books" }).isEqualTo(1)
    }

    @Test
    fun epubsAndAudiobooksAreOffered() = runTest {
        val comics = source().books(server, null, null, BookSort.TITLE, 0, 10, formats = setOf(ContentFormat.COMIC)).value()
        val epubs = source().books(server, null, null, BookSort.TITLE, 0, 10, formats = setOf(ContentFormat.EPUB)).value()
        val audio = source().books(server, null, null, BookSort.TITLE, 0, 10, formats = setOf(ContentFormat.AUDIOBOOK)).value()

        assertThat(comics.books).isEmpty()
        assertThat(epubs.books).hasSize(3)
        assertThat(audio.books.map { it.title }).containsExactly("Audio only")
    }

    @Test
    fun aSeriesReadsInItsOwnOrder() = runTest {
        val source = source()
        val series = source.series(server, null, 0, 10).value()

        assertThat(series.groups).hasSize(1)
        val group = series.groups.single()
        assertThat(group.name).isEqualTo("Standalones")
        assertThat(group.bookCount).isEqualTo(2)
        // The cover is the first volume's.
        assertThat(group.coverUrl).isEqualTo("https://st.test/api/v2/books/b2/cover")
        assertThat(source.series(server, "nothing", 0, 10).value().groups).isEmpty()

        val volumes = source.groupBooks(server, group, null, BookSort.TITLE, 0, 10).value()
        assertThat(volumes.books.map { it.title }).containsExactly("Anathem", "Seveneves").inOrder()
    }

    @Test
    fun collectionsAreGroups() = runTest {
        val source = source()
        val collections = source.groups(server, BookGroupKind.COLLECTION).value()

        assertThat(collections.map { it.name to it.bookCount }).containsExactly("Sci-fi" to 1)
        val members = source.groupBooks(server, collections.single(), null, BookSort.TITLE, 0, 10).value()
        assertThat(members.books.map { it.title }).containsExactly("Seveneves")
        val unknown = BookGroup("s", BookGroupKind.COLLECTION, "c9", "Gone")
        assertThat(source.groupBooks(server, unknown, null, BookSort.TITLE, 0, 10).value().books).isEmpty()
    }

    @Test
    fun theServerIsOneLibraryHoldingEveryBook() = runTest {
        val source = source()
        val library = source.groups(server, BookGroupKind.LIBRARY).value().single()

        // So the Library tab's filter can narrow to this server like any other.
        assertThat(library.name).isEqualTo("Books")
        assertThat(library.bookCount).isEqualTo(4)
        assertThat(library.serverId).isEqualTo(server.id)
        val books = source.groupBooks(server, library, null, BookSort.TITLE, 0, 10).value()
        assertThat(books.books.map { it.title }).containsExactly("Anathem", "Audio only", "Cryptonomicon", "Seveneves").inOrder()
        val found = source.groupBooks(server, library, "someone", BookSort.TITLE, 0, 10).value()
        assertThat(found.books.map { it.title }).containsExactly("Cryptonomicon")
    }

    @Test
    fun theDetailOffersTheEbookByRangeRequests() = runTest {
        val detail = source().detail(server, "b1").value()

        assertThat(detail.description).isEqualTo("A long book.")
        assertThat(detail.publishedDate).isEqualTo("2015-05-19")
        assertThat(detail.narrators).containsExactly("Mary Robinette Kowal")
        assertThat(detail.categories).containsExactly("Science fiction")
        assertThat(detail.readingStatus).isEqualTo(ReadingStatus.READING)
        val acquisition = detail.acquisitions.single()
        assertThat(acquisition.href).isEqualTo("https://st.test/api/v2/books/b1/files?format=ebook")
        assertThat(acquisition.format).isEqualTo(ContentFormat.EPUB)
        assertThat(acquisition.relation).isEqualTo(AcquisitionRelation.ACQUIRE)
        assertThat(acquisition.sizeBytes).isEqualTo(1000)
    }

    @Test
    fun withoutAnEbookTheReadAlongEpubIsOpenedAsText() = runTest {
        val detail = source().detail(server, "b2").value()

        assertThat(detail.acquisitions.single().href).isEqualTo("https://st.test/api/v2/books/b2/files?format=readaloud")
        assertThat(detail.fileSizeBytes).isEqualTo(90000)
        assertThat(detail.readingStatus).isEqualTo(ReadingStatus.UNREAD)
    }

    @Test
    fun anAudiobookAlonePlaysTrackByTrack() = runTest {
        // issue #529 — its tracks streamed from `listen/`, the files as its chapters.
        val detail = source().detail(server, "b3").value()

        assertThat(detail.summary.format).isEqualTo(ContentFormat.AUDIOBOOK)
        val audio = detail.audio!!
        assertThat(audio.durationMs).isEqualTo(90_000)
        assertThat(audio.chapters.map { it.title to it.startMs }).containsExactly("One" to 0L, "Two" to 60_000L).inOrder()
        assertThat(audio.tracks.map { it.url }).containsExactly(
            "https://st.test/api/v2/books/b3/listen/00000-00001.mp3",
            "https://st.test/api/v2/books/b3/listen/00000-00002.mp3",
        ).inOrder()
        val acquisition = detail.acquisitions.single()
        assertThat(acquisition.format).isEqualTo(ContentFormat.AUDIOBOOK)
        assertThat(acquisition.href).isEqualTo(audio.tracks.first().url)
        assertThat(detail.fileExtension).isEqualTo("mp3")
        assertThat(detail.readAlong).isNull()
    }

    @Test
    fun aBookWithItsAudiobookListsTheAudiobookBesideIt() = runTest {
        // issue #617 — one Storyteller book, its ebook and its audiobook: two entries that pair.
        val both = book("b7", "Fall", "2026-10-07 10:00:00", audiobook = file(5000, "/books/fall-audio"))
        val engine = MockEngine { request ->
            requests += request
            val body = when (request.url.encodedPath) {
                "/api/v2/books" -> "[$both]"
                "/api/v2/books/b7" -> both
                "/api/v2/books/b7/listen/manifest.json" -> """
                    {"metadata":{"duration":60.0},"readingOrder":[{"href":"01.mp3","type":"audio/mpeg","duration":60.0,"title":"One"}],"toc":[]}
                """.trimIndent()
                else -> return@MockEngine respond("""{"message":"no"}""", HttpStatusCode.NotFound)
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val source = StorytellerCatalogSource(
            StorytellerApi(
                HttpClient(engine) {
                    expectSuccess = true
                    install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
                },
            ),
        )
        val half = net.dexxicon.reader.core.data.pairing.AudiobookHalf.idOf("b7")

        val list = source.books(server, null, null, BookSort.TITLE, 0, 10).value().books
        assertThat(list.map { it.id to it.format }).containsExactly("b7" to ContentFormat.EPUB, half to ContentFormat.AUDIOBOOK)
        // The same cover: it's the same book.
        assertThat(list.map { it.coverUrl }.distinct()).containsExactly("https://st.test/api/v2/books/b7/cover")
        val audio = source.books(server, null, null, BookSort.TITLE, 0, 10, formats = setOf(ContentFormat.AUDIOBOOK)).value().books
        assertThat(audio.map { it.id }).containsExactly(half)

        // The audiobook's details are its own, under its own id, from the book's tracks.
        val detail = source.detail(server, half).value()
        assertThat(detail.summary.id).isEqualTo(half)
        assertThat(detail.summary.format).isEqualTo(ContentFormat.AUDIOBOOK)
        assertThat(detail.audio!!.tracks).isEmpty()
        assertThat(detail.acquisitions.single().href).isEqualTo("https://st.test/api/v2/books/b7/listen/01.mp3")
        assertThat(detail.readAlong).isNull()
        // The book's own details are unchanged.
        assertThat(source.detail(server, "b7").value().summary.format).isEqualTo(ContentFormat.EPUB)
        // A book with no text has no "half": it's an audiobook already.
        assertThat((source.detail(server, "b3~audiobook") as Outcome.Failure).error).isInstanceOf(DexxiconError.NotFound::class.java)
    }

    @Test
    fun aBookThatIsGoneIsNotFound() = runTest {
        assertThat((source().detail(server, "gone") as Outcome.Failure).error).isInstanceOf(DexxiconError.NotFound::class.java)
    }

    @Test
    fun booksBeingReadComeMostRecentFirst() = runTest {
        val reading = source().inProgress(server)

        assertThat(reading.map { it.first.title to it.second }).containsExactly(
            "Cryptonomicon" to 0.8,
            "Seveneves" to 0.31,
        ).inOrder()
    }

    @Test
    fun statusesMapByName() {
        assertThat(StorytellerCatalogSource.readingStatusOf("To read")).isEqualTo(ReadingStatus.UNREAD)
        assertThat(StorytellerCatalogSource.readingStatusOf("Reading")).isEqualTo(ReadingStatus.READING)
        assertThat(StorytellerCatalogSource.readingStatusOf("Read")).isEqualTo(ReadingStatus.READ)
        assertThat(StorytellerCatalogSource.readingStatusOf("Want to read")).isEqualTo(ReadingStatus.WANT_TO_READ)
        assertThat(StorytellerCatalogSource.readingStatusOf("Shelved")).isNull()
        assertThat(StorytellerCatalogSource.readingStatusOf(null)).isNull()
        assertThat(StorytellerCatalogSource.statusNamesFor(ReadingStatus.UNREAD)).containsExactly("To read")
        assertThat(StorytellerCatalogSource.statusNamesFor(ReadingStatus.ABANDONED)).isEmpty()
    }
}
