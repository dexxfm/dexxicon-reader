package net.dexxicon.reader.core.data.catalog

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.catalog.StumpCatalogSource.Companion.readingStatus
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.StumpApi
import net.dexxicon.reader.core.serverapi.browse.StumpMedia
import net.dexxicon.reader.core.serverapi.browse.StumpReadProgress
import net.dexxicon.reader.core.serverapi.browse.StumpReadthrough
import org.junit.Test

/** issue #353 — Stump's GraphQL API, mocked with the shapes the test server returns. */
class StumpCatalogSourceTest {

    private val server = Server(
        id = "s",
        displayName = "Stump",
        baseUrl = "https://stump.test",
        type = ServerType.STUMP,
        authMode = AuthMode.NATIVE,
    )
    private val requests = mutableListOf<HttpRequestData>()

    /** Each request's GraphQL document and variables. */
    private val sent = mutableListOf<JsonObject>()

    private fun source(answer: (query: String) -> String): StumpCatalogSource {
        val engine = MockEngine { request ->
            requests += request
            val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
            sent += body
            respond(answer(body["query"]!!.jsonPrimitive.content), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        return StumpCatalogSource(StumpApi(client))
    }

    // As Stump 0.1.14 answers: thumbnails would be http:// behind a TLS proxy, Decimal is a string.
    private val epub = """
        {"id":"m1","name":"01. Dune (2003)","resolvedName":"Dune","extension":"epub","pages":569,"size":848183,
         "seriesId":"s1","libraryId":"lib1","seriesPosition":1,"createdAt":"2026-12-04T09:16:03.565616686+00:00",
         "metadata":{"title":"Dune","number":null,"writers":["Frank Herbert"],"series":"Dune",
           "summary":"<p>Set on the desert planet <i>Arrakis</i>.</p>","publisher":"Ace","language":"en",
           "year":1965,"month":8,"day":1,"genres":["Science Fiction"],"identifierIsbn":"9780441013593"},
         "tags":[{"name":"classic"}],
         "series":{"name":"01. Dune (2003)","metadata":null},
         "readProgress":null,"readHistory":[]}
    """.trimIndent()
    private val comic = """
        {"id":"m2","name":"Saga 002","resolvedName":"Saga 002","extension":"cbz","pages":24,"size":40000000,
         "seriesId":"s2","libraryId":"lib2","seriesPosition":2,
         "metadata":{"title":null,"number":"2","writers":[]},
         "series":{"name":"Saga"},
         "readProgress":{"page":12,"percentageCompleted":null,"updatedAt":"2026-12-04T10:00:00+00:00","locator":null},
         "readHistory":[]}
    """.trimIndent()

    private fun media(vararg nodes: String, totalPages: Int = 1, totalItems: Int = nodes.size) =
        """{"data":{"media":{"nodes":[${nodes.joinToString(",")}],
            "pageInfo":{"totalPages":$totalPages,"totalItems":$totalItems,"currentPage":1}}}}"""

    private fun book(node: String, permissions: String = """["DOWNLOAD_FILE"]""", owner: Boolean = false) =
        """{"data":{"mediaById":$node,"me":{"permissions":$permissions,"isServerOwner":$owner}}}"""

    private fun variables() = sent.last()["variables"]!!.jsonObject

    @Test
    fun aLibraryPageFiltersOnTheServerAndMapsEachBook() = runTest {
        val source = source { media(epub, comic, totalPages = 3, totalItems = 41) }

        val result = source.books(
            server, shelfId = "lib1", query = "dune", sort = BookSort.TITLE, page = 1, pageSize = 20,
            formats = setOf(ContentFormat.COMIC), facetHref = null,
        ) as Outcome.Success

        assertThat(requests.single().url.toString()).isEqualTo("https://stump.test/api/graphql")
        val vars = variables()
        // The app counts pages from 0, Stump from 1.
        assertThat(vars["page"]!!.jsonPrimitive.int).isEqualTo(2)
        assertThat(vars["size"]!!.jsonPrimitive.int).isEqualTo(20)
        val parts = vars["filter"]!!.jsonObject["_and"]!!.jsonArray.map { it.jsonObject }
        assertThat(parts[0].toString()).isEqualTo("""{"series":{"libraryId":{"eq":"lib1"}}}""")
        assertThat(parts[1]["_or"]!!.jsonArray.first().toString()).isEqualTo("""{"name":{"contains":"dune"}}""")
        assertThat(parts[2].toString()).isEqualTo("""{"extension":{"anyOf":["cbz","cbr","zip","rar","cb7","7z"]}}""")
        assertThat(vars["orderBy"].toString()).isEqualTo("""[{"media":{"field":"NAME","direction":"ASC"}}]""")

        val page = result.value
        assertThat(page.total).isEqualTo(41)
        assertThat(page.hasMore).isTrue()
        val dune = page.books[0]
        assertThat(dune.title).isEqualTo("Dune")
        assertThat(dune.authors).containsExactly("Frank Herbert")
        assertThat(dune.series).isEqualTo("Dune")
        assertThat(dune.seriesIndex).isEqualTo(1.0)
        assertThat(dune.format).isEqualTo(ContentFormat.EPUB)
        assertThat(dune.coverUrl).isEqualTo("https://stump.test/api/v2/media/m1/thumbnail")
        assertThat(dune.shelfId).isEqualTo("lib1")
        val saga = page.books[1]
        // No metadata title: the file's name. No metadata series: the series (its folder).
        assertThat(saga.title).isEqualTo("Saga 002")
        assertThat(saga.series).isEqualTo("Saga")
        assertThat(saga.seriesIndex).isEqualTo(2.0)
        assertThat(saga.format).isEqualTo(ContentFormat.COMIC)
    }

    @Test
    fun theLastPageSaysThereIsNoMore() = runTest {
        val source = source { media(epub, totalPages = 3) }

        val result = source.books(server, null, null, BookSort.RECENT, page = 2, pageSize = 20, formats = null, facetHref = null)

        assertThat((result as Outcome.Success).value.hasMore).isFalse()
        assertThat(variables()["filter"].toString()).isEqualTo("{}")
        assertThat(variables()["orderBy"].toString()).isEqualTo("""[{"media":{"field":"CREATED_AT","direction":"DESC"}}]""")
    }

    @Test
    fun aSeriesReadsInItsOwnOrder() = runTest {
        val source = source { media(comic) }
        val group = BookGroup(server.id, BookGroupKind.SERIES, "s2", "Saga")

        source.groupBooks(server, group, null, BookSort.RECENT, 0, 50, null, null)

        assertThat(variables()["filter"].toString()).isEqualTo("""{"seriesId":{"eq":"s2"}}""")
        assertThat(variables()["orderBy"].toString()).isEqualTo(
            """[{"metadata":{"field":"NUMBER","direction":"ASC"}},{"media":{"field":"NAME","direction":"ASC"}}]""",
        )
    }

    @Test
    fun seriesAreSearchedAndPaged() = runTest {
        val source = source {
            """{"data":{"series":{"nodes":[{"id":"s2","name":"Saga","resolvedName":"Saga","mediaCount":54,
               "libraryId":"lib2","metadata":{"writers":["Brian K. Vaughan"]}}],
               "pageInfo":{"totalPages":1,"totalItems":1,"currentPage":1}}}}"""
        }

        val result = source.series(server, "sag", 0, 30) as Outcome.Success

        assertThat(variables()["filter"]!!.jsonObject["_or"]!!.jsonArray.first().toString())
            .isEqualTo("""{"name":{"contains":"sag"}}""")
        val saga = result.value.groups.single()
        assertThat(saga.name).isEqualTo("Saga")
        assertThat(saga.bookCount).isEqualTo(54)
        assertThat(saga.coverUrl).isEqualTo("https://stump.test/api/v2/series/s2/thumbnail")
        assertThat(saga.authors).containsExactly("Brian K. Vaughan")
        assertThat(result.value.hasMore).isFalse()
    }

    @Test
    fun aBookThatMayBeDownloadedStreamsItsFile() = runTest {
        val source = source { book(epub) }

        val detail = (source.detail(server, "m1") as Outcome.Success).value

        assertThat(variables()["id"]!!.jsonPrimitive.content).isEqualTo("m1")
        val acquisition = detail.acquisitions.single()
        assertThat(acquisition.href).isEqualTo("https://stump.test/api/v2/media/m1/file")
        assertThat(acquisition.mediaType).isEqualTo("application/epub+zip")
        assertThat(acquisition.relation).isEqualTo(AcquisitionRelation.ACQUIRE)
        assertThat(acquisition.sizeBytes).isEqualTo(848183)
        assertThat(detail.pageStream).isNull()
        assertThat(detail.description).isEqualTo("Set on the desert planet Arrakis.")
        assertThat(detail.publisher).isEqualTo("Ace")
        assertThat(detail.publishedDate).isEqualTo("1965-08-01")
        assertThat(detail.isbn).isEqualTo("9780441013593")
        assertThat(detail.categories).containsExactly("Science Fiction", "classic").inOrder()
        // An EPUB's "pages" are its spine items.
        assertThat(detail.pageCount).isNull()
        assertThat(detail.readingStatus).isEqualTo(ReadingStatus.UNREAD)
    }

    @Test
    fun withoutTheDownloadPermissionAComicIsReadPageByPage() = runTest {
        val source = source { book(comic, permissions = "[]") }

        val detail = (source.detail(server, "m2") as Outcome.Success).value

        // The reader still starts from the file link; the page stream takes over.
        assertThat(detail.acquisitions.single().href).isEqualTo("https://stump.test/api/v2/media/m2/file")
        val stream = detail.pageStream!!
        assertThat(stream.count).isEqualTo(24)
        assertThat(stream.firstPage).isEqualTo(1)
        // Stump counts pages from 1: the app's first page is Stump's page 1.
        assertThat(stream.pageUrl(0)).isEqualTo("https://stump.test/api/v2/media/m2/page/1")
        assertThat(stream.pageUrl(23)).isEqualTo("https://stump.test/api/v2/media/m2/page/24")
        assertThat(stream.lastRead).isEqualTo(11)
        assertThat(detail.pageCount).isEqualTo(24)
        assertThat(detail.readingStatus).isEqualTo(ReadingStatus.READING)
    }

    @Test
    fun withoutTheDownloadPermissionAnEpubIsNotStreamedPageByPage() = runTest {
        val source = source { book(epub, permissions = "[]") }

        val detail = (source.detail(server, "m1") as Outcome.Success).value

        // Only the file, which Stump refuses without the permission: no page stream for an EPUB.
        assertThat(detail.acquisitions.single().format).isEqualTo(ContentFormat.EPUB)
        assertThat(detail.pageStream).isNull()
    }

    @Test
    fun theServerOwnerMayAlwaysDownload() = runTest {
        val source = source { book(comic, permissions = "[]", owner = true) }

        val detail = (source.detail(server, "m2") as Outcome.Success).value

        assertThat(detail.acquisitions.single().mediaType).isEqualTo("application/vnd.comicbook+zip")
        assertThat(detail.pageStream).isNull()
    }

    @Test
    fun aMissingBookIsReportedAsGone() = runTest {
        val source = source { """{"data":{"mediaById":null,"me":{"permissions":[]}}}""" }

        val result = source.detail(server, "nope")

        assertThat((result as Outcome.Failure).error).isInstanceOf(DexxiconError.NotFound::class.java)
    }

    @Test
    fun aGraphqlErrorWithoutDataIsAFailure() = runTest {
        val source = source { """{"data":null,"errors":[{"message":"Unknown field"}]}""" }

        val result = source.shelves(server)

        assertThat((result as Outcome.Failure).error.message).isEqualTo("Unknown field")
    }

    @Test
    fun librariesAreTheShelvesAndTheLibraryGroups() = runTest {
        val source = source { """{"data":{"libraries":{"nodes":[{"id":"lib1","name":"Books"},{"id":"lib2","name":"Comics"}]}}}""" }

        val shelves = (source.shelves(server) as Outcome.Success).value
        val groups = (source.groups(server, BookGroupKind.LIBRARY) as Outcome.Success).value

        assertThat(shelves.map { it.title }).containsExactly("Books", "Comics").inOrder()
        assertThat(groups.map { it.id }).containsExactly("lib1", "lib2").inOrder()
        assertThat((source.groups(server, BookGroupKind.COLLECTION) as Outcome.Success).value).isEmpty()
    }

    @Test
    fun keepReadingCarriesHowFarEachBookIsWithStumpsDecimalStrings() = runTest {
        // As Stump sends a saved EPUB locator: its decimals are strings.
        val reading = epub.replace(
            "\"readProgress\":null",
            """"readProgress":{"page":null,"percentageCompleted":"0.04205607476635514","updatedAt":"2026-12-04T09:50:20.045920479+00:00",
               "locator":{"locations":{"position":10,"progression":"0.25","totalProgression":"0.042"}}}""",
        )
        val source = source { """{"data":{"keepReading":{"nodes":[$reading,$comic]}}}""" }

        val rows = source.inProgress(server)

        assertThat(rows.map { it.first.id }).containsExactly("m1", "m2").inOrder()
        assertThat(rows[0].second).isEqualTo(0.042)
        // issue #656 — page 12 of 24, at the start of it.
        assertThat(rows[1].second).isEqualTo(11.0 / 24)
    }

    @Test
    fun theReadingStatusFollowsTheReadThroughs() {
        val book = StumpMedia(id = "m")
        assertThat(book.readingStatus()).isEqualTo(ReadingStatus.UNREAD)
        assertThat(book.copy(readProgress = StumpReadProgress(page = 3)).readingStatus()).isEqualTo(ReadingStatus.READING)
        val read = StumpReadthrough(completedAt = "2026-12-01T00:00:00Z")
        val givenUp = StumpReadthrough(completedAt = "2026-12-02T00:00:00Z", dnf = true)
        assertThat(book.copy(readHistory = listOf(read)).readingStatus()).isEqualTo(ReadingStatus.READ)
        // The latest read-through decides.
        assertThat(book.copy(readHistory = listOf(read, givenUp)).readingStatus()).isEqualTo(ReadingStatus.ABANDONED)
        assertThat(book.copy(readHistory = listOf(givenUp.copy(completedAt = "2026-11-01T00:00:00Z"), read)).readingStatus())
            .isEqualTo(ReadingStatus.READ)
        // Reading again after finishing.
        assertThat(book.copy(readHistory = listOf(read), readProgress = StumpReadProgress(page = 1)).readingStatus())
            .isEqualTo(ReadingStatus.READING)
    }

    @Test
    fun formatsAndMediaTypesComeFromTheExtension() {
        assertThat(StumpCatalogSource.formatOf("EPUB")).isEqualTo(ContentFormat.EPUB)
        assertThat(StumpCatalogSource.formatOf("pdf")).isEqualTo(ContentFormat.PDF)
        assertThat(StumpCatalogSource.formatOf("cbr")).isEqualTo(ContentFormat.COMIC)
        assertThat(StumpCatalogSource.formatOf("mobi")).isEqualTo(ContentFormat.UNKNOWN)
        assertThat(StumpCatalogSource.mediaTypeOf("cbr")).isEqualTo("application/vnd.comicbook-rar")
        assertThat(StumpCatalogSource.extensionsOf(null)).isNull()
        assertThat(StumpCatalogSource.extensionsOf(setOf(ContentFormat.AUDIOBOOK))).isNull()
        assertThat(StumpCatalogSource.extensionsOf(setOf(ContentFormat.EPUB, ContentFormat.PDF))).containsExactly("epub", "pdf")
    }
}
