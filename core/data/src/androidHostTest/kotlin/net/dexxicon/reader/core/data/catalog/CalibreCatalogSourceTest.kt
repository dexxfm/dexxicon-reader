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
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.CalibreBrowseApi
import org.junit.Test

/** issue #329 — Calibre's content server, mocked with the shapes calibre 9.19 returns. */
class CalibreCatalogSourceTest {

    private val server = Server(
        id = "c",
        displayName = "Calibre",
        baseUrl = "http://calibre.test:8080",
        type = ServerType.CALIBRE,
        authMode = AuthMode.DIGEST,
    )
    private val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())

    private fun source(routes: Map<String, String>): CalibreCatalogSource {
        val engine = MockEngine { request ->
            requests += request
            val body = routes[request.url.encodedPath]
            respond(
                body ?: "No book",
                if (body == null) HttpStatusCode.NotFound else HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }) }
        }
        return CalibreCatalogSource(CalibreBrowseApi(client))
    }

    private val libraries = """{"library_map":{"libB":"Shelf B","libA":"Shelf A"},"default_library":"libA"}"""
    private val river = """
        {"title":"The River Road","title_sort":"River Road, The","authors":["Ada Moreno"],"series":"Coast Cycle",
         "series_index":1.0,"tags":["Fiction"],"comments":"<p>A <b>journey</b>.</p>","publisher":null,"pubdate":"None",
         "timestamp":"2026-11-30T10:00:00+00:00","languages":["eng"],"identifiers":{"isbn":"123"},
         "formats":["azw3","epub","pdf"],"format_metadata":{"epub":{"size":7151},"pdf":{"size":9}},"pages":0}
    """.trimIndent()
    private val glass = """
        {"title":"The Glass Orchard","title_sort":"Glass Orchard, The","authors":["Mina Sato"],"series":null,
         "series_index":1.0,"timestamp":"2026-11-30T11:00:00+00:00","formats":["mobi"]}
    """.trimIndent()

    private fun search(total: Int, vararg ids: Int) = """{"total_num":$total,"book_ids":[${ids.joinToString(",")}]}"""

    @Test
    fun theDefaultLibraryComesFirst() = runTest {
        val result = source(mapOf("/ajax/library-info" to libraries)).groups(server, BookGroupKind.LIBRARY)

        assertThat((result as Outcome.Success).value.map { it.id to it.name })
            .containsExactly("libA" to "Shelf A", "libB" to "Shelf B").inOrder()
    }

    @Test
    fun aLibraryPageSearchesOnTheServerAndMapsEachBook() = runTest {
        val source = source(
            mapOf(
                "/ajax/search/libA" to search(41, 1),
                "/ajax/books/libA" to """{"1":$river}""",
            ),
        )

        val result = source.books(
            server, shelfId = "libA", query = "river road", sort = BookSort.RECENT, page = 1, pageSize = 20,
            formats = setOf(ContentFormat.EPUB, ContentFormat.COMIC),
        )

        val sent = requests.first().url.parameters
        assertThat(sent["offset"]).isEqualTo("20")
        assertThat(sent["sort"]).isEqualTo("timestamp")
        assertThat(sent["sort_order"]).isEqualTo("desc")
        assertThat(sent["query"]).isEqualTo(
            "\"river\" \"road\" (formats:\"=EPUB\" or formats:\"=KEPUB\" or formats:\"=CBZ\" or formats:\"=CBR\")",
        )
        val page = (result as Outcome.Success).value
        assertThat(page.hasMore).isTrue()
        val book = page.books.single()
        assertThat(book.id).isEqualTo("1~libA")
        assertThat(book.format).isEqualTo(ContentFormat.EPUB)
        assertThat(book.series).isEqualTo("Coast Cycle")
        assertThat(book.seriesIndex).isEqualTo(1.0)
        assertThat(book.coverUrl).isEqualTo("http://calibre.test:8080/get/thumb/1/libA?sz=400x600")
    }

    @Test
    fun everyLibraryTogetherIsOneSortedList() = runTest {
        val source = source(
            mapOf(
                "/ajax/library-info" to libraries,
                "/ajax/search/libA" to search(1, 1),
                "/ajax/books/libA" to """{"1":$river}""",
                "/ajax/search/libB" to search(1, 1),
                "/ajax/books/libB" to """{"1":$glass}""",
            ),
        )

        val result = source.books(server, null, null, BookSort.RECENT, page = 0, pageSize = 20)

        val books = (result as Outcome.Success).value.books
        assertThat(books.map { it.id }).containsExactly("1~libB", "1~libA").inOrder()
        // Outside a series, Calibre's series number means nothing.
        assertThat(books.first().seriesIndex).isNull()
        assertThat(books.first().format).isEqualTo(ContentFormat.MOBI)
    }

    @Test
    fun noMatchesNeverAsksForEveryBook() = runTest {
        val source = source(mapOf("/ajax/search/libA" to search(0)))

        val result = source.books(server, "libA", "zzz", BookSort.TITLE, page = 0, pageSize = 20)

        assertThat((result as Outcome.Success).value.books).isEmpty()
        assertThat(requests.map { it.url.encodedPath }).containsExactly("/ajax/search/libA")
    }

    @Test
    fun aBookOffersItsReadableFormatsBestFirst() = runTest {
        val source = source(mapOf("/ajax/book/1/libA" to river))

        val detail = (source.detail(server, "1~libA") as Outcome.Success).value

        // issue #620 — the AZW3 opens too (converted), after the book's own EPUB.
        assertThat(detail.acquisitions.map { it.href }).containsExactly(
            "http://calibre.test:8080/get/EPUB/1/libA",
            "http://calibre.test:8080/get/PDF/1/libA",
            "http://calibre.test:8080/get/AZW3/1/libA",
        ).inOrder()
        assertThat(detail.primaryAcquisition?.format).isEqualTo(ContentFormat.EPUB)
        assertThat(detail.acquisitions.last().format).isEqualTo(ContentFormat.AZW3)
        assertThat(detail.acquisitions.map { it.relation }.toSet()).containsExactly(AcquisitionRelation.OPEN_ACCESS)
        assertThat(detail.fileExtension).isEqualTo("epub")
        assertThat(detail.fileSizeBytes).isEqualTo(7151)
        assertThat(detail.description).isEqualTo("A journey.")
        assertThat(detail.publishedDate).isNull()
        assertThat(detail.isbn).isEqualTo("123")
        assertThat(detail.readingStatus).isNull()
    }

    @Test
    fun aMobiOnlyBookOpensItsMobi() = runTest {
        // issue #620 — it used to have nothing to open.
        val source = source(mapOf("/ajax/book/2/libA" to glass))

        val detail = (source.detail(server, "2~libA") as Outcome.Success).value

        assertThat(detail.summary.format).isEqualTo(ContentFormat.MOBI)
        assertThat(detail.acquisitions.map { it.href }).containsExactly("http://calibre.test:8080/get/MOBI/2/libA")
        assertThat(detail.acquisitions.single().format).isEqualTo(ContentFormat.MOBI)
        assertThat(detail.acquisitions.single().relation).isEqualTo(AcquisitionRelation.OPEN_ACCESS)
        assertThat(detail.fileExtension).isEqualTo("mobi")
    }

    @Test
    fun aBookWithNoReadableFileHasNothingToOpen() = runTest {
        val djvu = glass.replace("\"mobi\"", "\"djvu\"")
        val source = source(mapOf("/ajax/book/2/libA" to djvu))

        val detail = (source.detail(server, "2~libA") as Outcome.Success).value

        assertThat(detail.acquisitions).isEmpty()
    }

    @Test
    fun aRemovedBookIsNotFound() = runTest {
        val result = source(emptyMap()).detail(server, "9~libA")

        assertThat((result as Outcome.Failure).error).isInstanceOf(DexxiconError.NotFound::class.java)
    }

    @Test
    fun seriesAreMergedByNameAcrossLibraries() = runTest {
        val category = """{"total_num":2,"items":[{"name":"Coast Cycle","count":2},{"name":"Atlas","count":1}]}"""
        val source = source(
            mapOf(
                "/ajax/library-info" to libraries,
                "/ajax/category/736572696573/libA" to category,
                "/ajax/category/736572696573/libB" to """{"total_num":1,"items":[{"name":"Coast Cycle","count":1}]}""",
            ),
        )

        val page = (source.series(server, query = null, page = 0, pageSize = 20) as Outcome.Success).value

        assertThat(page.groups.map { it.name to it.bookCount }).containsExactly("Atlas" to 1, "Coast Cycle" to 3).inOrder()
        assertThat(page.hasMore).isFalse()
    }

    @Test
    fun aSeriesListsItsBooksInOrder() = runTest {
        val source = source(mapOf("/ajax/library-info" to """{"library_map":{"libA":"A"}}""", "/ajax/search/libA" to search(0)))
        val group = BookGroup("c", BookGroupKind.SERIES, "The \"Odd\" Ones", "The \"Odd\" Ones")

        source.groupBooks(server, group, null, BookSort.RECENT, page = 0, pageSize = 20)

        val sent = requests.last().url.parameters
        assertThat(sent["query"]).isEqualTo("series:\"=The \\\"Odd\\\" Ones\"")
        assertThat(sent["sort"]).isEqualTo("series")
        assertThat(sent["sort_order"]).isEqualTo("asc")
    }

    @Test
    fun typedTextIsSearchedAsText() {
        assertThat(CalibreCatalogSource.searchTerms("  =x tags:y a\"b "))
            .containsExactly("\"\\=x\"", "\"tags:y\"", "\"a\\\"b\"").inOrder()
        assertThat(CalibreCatalogSource.searchTerms("   ")).isEmpty()
    }

    @Test
    fun theWebPageIsTheBooksOwn() {
        assertThat(server.webBookUrl("12~libA"))
            .isEqualTo("http://calibre.test:8080/#book_id=12&library_id=libA&panel=book_details")
    }
}
