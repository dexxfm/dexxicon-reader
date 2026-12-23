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
import net.dexxicon.reader.core.data.catalog.CodexCatalogSource.Companion.issueLabel
import net.dexxicon.reader.core.data.catalog.CodexCatalogSource.Companion.title
import net.dexxicon.reader.core.model.AcquisitionRelation
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.CodexApi
import org.junit.Test

/** issue #511 — Codex's REST API, mocked with the shapes a Codex 2.8.3 server answers. */
class CodexCatalogSourceTest {

    private val server = Server(
        id = "c",
        displayName = "Codex",
        baseUrl = "https://codex.test",
        type = ServerType.CODEX,
        authMode = AuthMode.NATIVE,
    )
    private val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())

    private fun source(answer: (HttpRequestData) -> Pair<HttpStatusCode, String>): CodexCatalogSource {
        val engine = MockEngine { request ->
            requests += request
            val (status, body) = answer(request)
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        return CodexCatalogSource(CodexApi(client))
    }

    private fun ok(data: String) = HttpStatusCode.OK to """{"data":$data,"meta":{},"errors":[]}"""

    private fun level(model: String, collections: String = "", books: String = "", numPages: Int = 1, count: Int = 0) =
        ok("""{"modelCollection":"$model","numPages":$numPages,"count":$count,"collections":[$collections],"books":[$books]}""")

    private val publishers = """
        {"collection":"publishers","ids":[1],"pk":1,"name":"","childCount":1,"coverPk":6},
        {"collection":"publishers","ids":[2],"pk":2,"name":"Acme Comics","childCount":4,"coverPk":2}
    """.trimIndent()

    private val series = """
        {"collection":"series","ids":[3],"pk":3,"name":"Moon Base","childCount":1,"coverPk":1},
        {"collection":"series","ids":[2],"pk":2,"name":"Rocket Tales","childCount":3,"coverPk":2}
    """.trimIndent()

    private fun book(pk: Int, file: String, issue: String?, name: String = "", page: Int = 0, finished: Boolean = false, pages: Int = 6) = """
        {"collection":"comics","ids":[$pk],"page":$page,"finished":$finished,"progress":0.0,"pk":$pk,
         "publisherName":"Acme Comics","seriesName":"Rocket Tales","volumeName":"2024","fileName":"$file",
         "name":"$name","issueNumber":${issue ?: "null"},"issueSuffix":"","pageCount":$pages,"coverPk":$pk}
    """.trimIndent()

    private fun HttpRequestData.param(name: String) = url.parameters[name]

    @Test
    fun publishersAreTheLibraries() = runTest {
        val codex = source { level("publishers", publishers) }

        val groups = (codex.groups(server, BookGroupKind.LIBRARY) as Outcome.Success).value

        assertThat(groups.map { it.name }).containsExactly("No publisher", "Acme Comics").inOrder()
        assertThat(groups.map { it.id }).containsExactly("publishers:1", "publishers:2").inOrder()
        assertThat(groups[1].kind).isEqualTo(BookGroupKind.LIBRARY)
        assertThat(groups[1].bookCount).isEqualTo(4)
        assertThat(groups[1].coverUrl).isEqualTo("https://codex.test/api/v4/covers/comic/2")
        val request = requests.single()
        assertThat(request.url.encodedPath).isEqualTo("/api/v4/browse/publishers")
        // Search and filters always go along, so the web app's remembered ones never apply.
        assertThat(request.param("search")).isEqualTo("")
        assertThat(request.param("filters")).isEqualTo("{}")
        assertThat(request.param("orderBy")).isEqualTo("sort_name")
    }

    @Test
    fun allBooksIsTheFlatComicsListInTheChosenOrder() = runTest {
        val codex = source {
            level(
                "comics",
                books = book(2, "Rocket Tales 001 (2024).cbz", "1.0", "Lift Off", page = 3) + "," +
                    book(4, "Rocket Tales 2.5 (2024).cbz", "2.5") + "," +
                    book(6, "Pamphlet 001 (2022).pdf", null, pages = 3),
                numPages = 3,
                count = 250,
            )
        }

        val page = (codex.books(server, null, "rocket", BookSort.RECENT, 1, 50) as Outcome.Success).value

        val request = requests.single()
        assertThat(request.url.encodedPath).isEqualTo("/api/v4/browse/comics")
        assertThat(request.param("page")).isEqualTo("2")
        assertThat(request.param("search")).isEqualTo("rocket")
        assertThat(request.param("orderBy")).isEqualTo("created_at")
        assertThat(request.param("orderReverse")).isEqualTo("true")
        assertThat(page.books.map { it.title })
            .containsExactly("Rocket Tales #1: Lift Off", "Rocket Tales #2.5", "Pamphlet 001 (2022)").inOrder()
        assertThat(page.books.map { it.format }).containsExactly(ContentFormat.COMIC, ContentFormat.COMIC, ContentFormat.PDF).inOrder()
        assertThat(page.books[0].series).isEqualTo("Rocket Tales")
        assertThat(page.books[0].seriesIndex).isEqualTo(1.0)
        assertThat(page.books[0].coverUrl).isEqualTo("https://codex.test/api/v4/covers/comic/2")
        assertThat(page.hasMore).isTrue()
        assertThat(page.total).isEqualTo(250)
    }

    @Test
    fun aPublisherListsItsSeriesAsCardsThatOpenThem() = runTest {
        val codex = source { request ->
            if (request.url.encodedPath == "/api/v4/browse/publishers/2") {
                level("series", series)
            } else {
                level("comics", books = book(2, "Rocket Tales 001 (2024).cbz", "1.0") + "," + book(3, "Rocket Tales 002 (2024).cbz", "2.0"))
            }
        }
        val acme = BookGroup(server.id, BookGroupKind.LIBRARY, "publishers:2", "Acme Comics")

        val cards = (codex.groupBooks(server, acme, null, BookSort.TITLE, 0, 50) as Outcome.Success).value.books

        assertThat(cards.map { it.title }).containsExactly("Moon Base", "Rocket Tales").inOrder()
        val rocket = cards[1].opensGroup!!
        assertThat(rocket.kind).isEqualTo(BookGroupKind.SERIES)
        assertThat(rocket.id).isEqualTo("series:2")
        assertThat(cards[1].id).isEqualTo("series:2")
        assertThat(cards[1].format).isEqualTo(ContentFormat.COMIC)
        assertThat(rocket.coverUrl).isEqualTo("https://codex.test/api/v4/covers/comic/2")

        // Opening the card lists the series' comics, in the series' own order whatever was chosen.
        val comics = (codex.groupBooks(server, rocket, null, BookSort.RECENT, 0, 50) as Outcome.Success).value.books
        assertThat(comics.map { it.id }).containsExactly("2", "3").inOrder()
        assertThat(comics.all { it.opensGroup == null }).isTrue()
        val last = requests.last()
        assertThat(last.url.encodedPath).isEqualTo("/api/v4/browse/series/2")
        assertThat(last.param("orderBy")).isEqualTo("sort_name")
        assertThat(last.param("orderReverse")).isEqualTo("false")
    }

    @Test
    fun aLibraryChosenAsAShelfListsTheSameWay() = runTest {
        val codex = source { level("series", series) }

        val page = (codex.books(server, "publishers:2,3", null, BookSort.TITLE, 0, 50) as Outcome.Success).value

        assertThat(requests.single().url.encodedPath).isEqualTo("/api/v4/browse/publishers/2,3")
        assertThat(page.books.mapNotNull { it.opensGroup?.id }).containsExactly("series:3", "series:2").inOrder()
    }

    @Test
    fun seriesAreEveryPublishersAndStepPastImprintsWhenShown() = runTest {
        val codex = source { request ->
            when (request.url.encodedPath) {
                // An account that shows imprints gets them under "all publishers".
                "/api/v4/browse/publishers/0" -> level(
                    "imprints",
                    """{"collection":"imprints","ids":[2],"pk":2,"name":"Acme Kids","childCount":1}""",
                )
                "/api/v4/browse/imprints/0" -> level("series", series, numPages = 2)
                else -> HttpStatusCode.NotFound to "{}"
            }
        }

        val page = (codex.series(server, "moon", 0, 50) as Outcome.Success).value

        assertThat(requests.map { it.url.encodedPath })
            .containsExactly("/api/v4/browse/publishers/0", "/api/v4/browse/imprints/0").inOrder()
        assertThat(requests.last().param("search")).isEqualTo("moon")
        assertThat(page.groups.map { it.name }).containsExactly("Moon Base", "Rocket Tales").inOrder()
        assertThat(page.groups.all { it.kind == BookGroupKind.SERIES }).isTrue()
        assertThat(page.hasMore).isTrue()
    }

    @Test
    fun aHiddenLevelOrAPagePastTheEndIsEmpty() = runTest {
        // Codex answers both with a 303 carrying JSON and no Location.
        val codex = source {
            HttpStatusCode.SeeOther to """{"data":{"route":{"name":"browser"},"reason":"Nav collection imprints unavailable"}}"""
        }

        val page = (codex.groupBooks(server, BookGroup(server.id, BookGroupKind.LIBRARY, "imprints:2", "Acme Kids"), null, BookSort.TITLE, 0, 50)
            as Outcome.Success).value

        assertThat(page.books).isEmpty()
        assertThat(page.hasMore).isFalse()
    }

    @Test
    fun aRefusedSessionIsAnAuthError() = runTest {
        val codex = source { HttpStatusCode.Forbidden to """{"detail":"Authentication credentials were not provided."}""" }

        val result = codex.books(server, null, null, BookSort.TITLE, 0, 50)

        assertThat((result as Outcome.Failure).error).isInstanceOf(DexxiconError.Unauthorized::class.java)
    }

    @Test
    fun onlyEpubsOrAudiobooksMeansNothingToAskFor() = runTest {
        val codex = source { level("comics") }

        val page = (codex.books(server, null, null, BookSort.TITLE, 0, 50, setOf(ContentFormat.EPUB)) as Outcome.Success).value

        assertThat(page.books).isEmpty()
        assertThat(requests).isEmpty()
    }

    private val metadata = """
        {"pk":2,"page":3,"finished":false,"progress":60.0,"language":{"pk":1,"name":"English"},
         "credits":{"Writer":[{"pk":1,"name":"Ada Writer","url":"","primary":false}],"Penciller":[{"pk":2,"name":"Pen Person"}]},
         "genres":[{"pk":1,"name":"Science Fiction"}],"tags":[{"pk":4,"name":"rockets"}],
         "fileName":"Rocket Tales 001 (2024).cbz","seriesSummary":"","publisherList":[{"ids":[2],"name":"Acme Comics"}],
         "seriesList":[{"ids":[2],"name":"Rocket Tales"}],"volumeList":[{"ids":[2],"name":"2024","numberTo":null}],
         "name":"Lift Off","issueNumber":"1.00","issueSuffix":"","year":2024,"month":3,"day":5,
         "summary":"Issue 1 of Rocket Tales: Lift Off.","pageCount":6,"size":31741,"fileType":"CBZ"}
    """.trimIndent()

    @Test
    fun aComicsDetailFetchesTheWholeFile() = runTest {
        val codex = source { ok(metadata) }

        val detail = (codex.detail(server, "2") as Outcome.Success).value

        val request = requests.single()
        assertThat(request.url.encodedPath).isEqualTo("/api/v4/browse/comics/2/metadata")
        assertThat(request.param("search")).isEqualTo("")
        assertThat(request.param("filters")).isEqualTo("{}")
        assertThat(detail.summary.title).isEqualTo("Rocket Tales #1: Lift Off")
        assertThat(detail.summary.authors).containsExactly("Ada Writer")
        assertThat(detail.summary.seriesIndex).isEqualTo(1.0)
        assertThat(detail.publisher).isEqualTo("Acme Comics")
        assertThat(detail.publishedDate).isEqualTo("2024-03-05")
        assertThat(detail.language).isEqualTo("English")
        assertThat(detail.pageCount).isEqualTo(6)
        assertThat(detail.categories).containsExactly("Science Fiction", "rockets").inOrder()
        assertThat(detail.readingStatus).isEqualTo(ReadingStatus.READING)
        assertThat(detail.description).isEqualTo("Issue 1 of Rocket Tales: Lift Off.")
        assertThat(detail.pageStream).isNull()
        val file = detail.acquisitions.single()
        assertThat(file.href).isEqualTo("https://codex.test/api/v4/comics/2/download/2.cbz")
        assertThat(file.relation).isEqualTo(AcquisitionRelation.OPEN_ACCESS)
        assertThat(file.format).isEqualTo(ContentFormat.COMIC)
        assertThat(file.mediaType).isEqualTo("application/vnd.comicbook+zip")
        assertThat(file.sizeBytes).isEqualTo(31741L)
    }

    @Test
    fun aCb7IsReadPageByPageFromZero() = runTest {
        val codex = source { ok(metadata.replace("Rocket Tales 001 (2024).cbz", "Rocket Tales 001 (2024).cb7").replace("\"CBZ\"", "\"CB7\"")) }

        val detail = (codex.detail(server, "2") as Outcome.Success).value

        val stream = detail.pageStream!!
        assertThat(stream.count).isEqualTo(6)
        assertThat(stream.firstPage).isEqualTo(0)
        assertThat(stream.lastRead).isEqualTo(3)
        assertThat(stream.pageUrl(0)).isEqualTo("https://codex.test/api/v4/comics/2/pages/0")
        assertThat(stream.pageUrl(5)).isEqualTo("https://codex.test/api/v4/comics/2/pages/5")
        assertThat(detail.summary.format).isEqualTo(ContentFormat.COMIC)
    }

    @Test
    fun keepReadingIsTheBookmarkedComicsNotFinished() = runTest {
        val codex = source {
            level(
                "comics",
                books = book(2, "Rocket Tales 001 (2024).cbz", "1.0", page = 2) + "," +
                    book(3, "Rocket Tales 002 (2024).cbz", "2.0", page = 3, finished = true) + "," +
                    book(4, "Rocket Tales 2.5 (2024).cbz", "2.5"),
            )
        }

        val rows = codex.inProgress(server)

        val request = requests.single()
        assertThat(request.param("orderBy")).isEqualTo("bookmark_updated_at")
        assertThat(request.param("orderReverse")).isEqualTo("true")
        assertThat(request.param("filters")).isEqualTo("{}")
        val row = rows.single()
        assertThat(row.book.id).isEqualTo("2")
        // issue #656 — Codex page 2 is the app's page 3 of 6, at the start of it.
        assertThat(row.percent).isEqualTo(2.0 / 6)
        assertThat(row.fileUrl).isEqualTo("https://codex.test/api/v4/comics/2/download/2.cbz")
    }

    @Test
    fun titlesFollowCodex() {
        assertThat(title("Rocket Tales", 2.5, "", "", "x.cbz")).isEqualTo("Rocket Tales #2.5")
        assertThat(title("Rocket Tales", 1.0, "a", "Lift Off", "x.cbz")).isEqualTo("Rocket Tales #1a: Lift Off")
        assertThat(title(null, null, null, "Named", "x.cbz")).isEqualTo("Named")
        assertThat(title("", null, null, null, "Pamphlet 001.pdf")).isEqualTo("Pamphlet 001")
        assertThat(issueLabel(12.0)).isEqualTo("12")
        assertThat(CodexCatalogSource.GroupRef.parse("series:2,3")).isEqualTo(CodexCatalogSource.GroupRef("series", listOf(2, 3)))
        assertThat(CodexCatalogSource.GroupRef.parse("comics:2")).isNull()
        assertThat(CodexCatalogSource.GroupRef.parse("42")).isNull()
    }
}
