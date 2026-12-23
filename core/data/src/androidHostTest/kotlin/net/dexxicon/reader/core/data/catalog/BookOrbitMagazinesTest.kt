package net.dexxicon.reader.core.data.catalog

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.IssueDatePrecision
import net.dexxicon.reader.core.model.IssueDay
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.BookOrbitMagazineApi
import org.junit.Test

/**
 * issue #784 — magazines show only for BookOrbit servers that list `magazines` in app-info;
 * those servers' Series then ask for book series only; issues, years and the list are read from
 * BookOrbit 3.13.0's own shapes.
 */
class BookOrbitMagazinesTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
    private val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val server = Server(id = "bo", displayName = "Home Library", baseUrl = "https://books.example.org", type = ServerType.BOOKORBIT)

    private fun client(routes: (String) -> Pair<HttpStatusCode, String>): HttpClient {
        val engine = MockEngine { request ->
            val url = request.url.toString()
            requests += url
            val (status, body) = routes(url)
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        return HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }
    }

    private fun magazines(routes: (String) -> Pair<HttpStatusCode, String>) =
        BookOrbitMagazines(BookOrbitMagazineApi(client(routes))) { id -> server.takeIf { it.id == id } }

    private val ok = HttpStatusCode.OK

    @Test
    fun `a server without the feature, or too old for app-info, has no magazines`() = runBlocking<Unit> {
        val without = magazines { ok to """{"version":"3.12.0","features":["cawpile"]}""" }
        assertThat(without.supports(server)).isFalse()
        val old = magazines { HttpStatusCode.NotFound to """{"message":"Not found"}""" }
        assertThat(old.supports(server)).isFalse()
        old.supports(server)
        // A 404 is an answer: asked once.
        assertThat(requests.count { it.endsWith("/api/v1/app-info") }).isEqualTo(2)
        val opds = server.copy(type = ServerType.GENERIC)
        assertThat(without.supports(opds)).isFalse()
    }

    @Test
    fun `a failed app-info is asked again next time`() = runBlocking<Unit> {
        val failing = magazines { HttpStatusCode.BadGateway to "{}" }
        assertThat(failing.supports(server)).isFalse()
        assertThat(failing.supports(server)).isFalse()
        assertThat(requests.count { it.endsWith("/api/v1/app-info") }).isEqualTo(2)
    }

    @Test
    fun `the Magazines view shows only where there's a magazine`() = runBlocking<Unit> {
        var periodicals = 0
        val m = magazines { url ->
            when {
                url.endsWith("/app-info") -> ok to """{"features":["magazines"]}"""
                url.endsWith("/series/counts") -> ok to """{"books":12,"periodicals":$periodicals}"""
                else -> error(url)
            }
        }
        m.refresh(listOf(server))
        assertThat(m.withMagazines.value).isEmpty()
        periodicals = 2
        m.refresh(listOf(server))
        assertThat(m.withMagazines.value).containsExactly("bo")
    }

    @Test
    fun `the list asks for periodicals by newest issue and reads the latest issue`() = runBlocking<Unit> {
        val m = magazines { url ->
            when {
                url.endsWith("/app-info") -> ok to """{"features":["magazines"]}"""
                url.contains("/api/v1/series?") -> ok to """{"items":[
                    {"id":7,"name":"Field & Lantern","bookCount":34,"readCount":20,"coverBookIds":[901],"kind":"periodical",
                     "latestIssue":{"bookId":901,"title":"F&L 2025-03","issue":{"date":"2025-03-01","precision":"month","number":"34.0","special":false}},
                     "firstYear":2019,"lastYear":2025},
                    {"id":8,"name":"Atlas Quarterly","bookCount":3,"kind":"periodical"}
                  ],"total":2,"page":0,"size":100}"""
                else -> error(url)
            }
        }
        val list = m.list(listOf(server), "lan").getOrThrow()
        val url = requests.single { it.contains("/api/v1/series?") }
        assertThat(url).contains("kind=periodical")
        assertThat(url).contains("sort=latestIssue")
        assertThat(url).contains("order=desc")
        assertThat(url).contains("q=lan")
        assertThat(list.map { it.name }).containsExactly("Field & Lantern", "Atlas Quarterly").inOrder()
        val first = list.first()
        assertThat(first.latest?.date).isEqualTo(IssueDay(2025, 3, 1))
        assertThat(first.latest?.number).isEqualTo("34.0")
        assertThat(first.issueCount).isEqualTo(34)
        assertThat(first.coverUrl).contains("901")
    }

    @Test
    fun `years come newest first with the undated ones last`() = runBlocking<Unit> {
        val m = magazines {
            ok to """{"years":[
                {"year":2025,"bookCount":3,"readCount":1,"covers":[{"bookId":6},{"bookId":5},{"bookId":4},{"bookId":3},{"bookId":2},{"bookId":1}]},
                {"year":2024,"bookCount":12,"readCount":12,"covers":[]}
              ],"undated":{"bookCount":2,"readCount":0,"covers":[{"bookId":50}]}}"""
        }
        val years = m.years("bo", "7").getOrThrow()
        assertThat(years.map { it.year }).containsExactly(2025, 2024, null).inOrder()
        assertThat(years.first().coverUrls).hasSize(5)
        assertThat(years.last().issueCount).isEqualTo(2)
    }

    @Test
    fun `issues of a year carry their date, number, read state and magazine`() = runBlocking<Unit> {
        val m = magazines {
            ok to """{"items":[
                {"id":27,"title":"F&L 27","pageCount":96,"readingProgress":100,"readStatus":{"status":"READ"},
                 "issue":{"date":"2024-07-01","precision":"month","endDate":"2024-08-01","number":27,"special":false},
                 "seriesMemberships":[{"seriesId":3,"seriesName":"Gardening","kind":"books"},{"seriesId":7,"seriesName":"Field & Lantern","kind":"periodical"}]},
                {"id":28,"title":"F&L special","readingProgress":40,
                 "issue":{"date":"2024-04-01","precision":"month","label":"Spring special","special":true}}
              ],"total":2,"page":0,"size":100}"""
        }
        val issues = m.issues("bo", "7", 2024, newestFirst = true).getOrThrow()
        val url = requests.single()
        assertThat(url).contains("/api/v1/series/7/books")
        assertThat(url).contains("year=2024")
        assertThat(url).contains("order=desc")
        val double = issues.first()
        assertThat(double.read).isTrue()
        assertThat(double.issue.magazineId).isEqualTo("7")
        assertThat(double.issue.magazineName).isEqualTo("Field & Lantern")
        assertThat(double.issue.precision).isEqualTo(IssueDatePrecision.MONTH)
        assertThat(double.issue.monthSpan).isEqualTo(2)
        assertThat(double.name).isEqualTo("July–August 2024")
        val special = issues.last()
        assertThat(special.read).isFalse()
        assertThat(special.progress).isWithin(0.001f).of(0.4f)
        assertThat(special.issue.special).isTrue()
        assertThat(special.issue.magazineId).isEqualTo("7")

        m.issues("bo", "7", null, newestFirst = false)
        assertThat(requests.last()).contains("year=none")
        m.issues("bo", "7", BookOrbitMagazines.ALL, newestFirst = false)
        assertThat(requests.last()).doesNotContain("year=")
    }

    @Test
    fun `Series asks for book series only on a server with magazines`() = runBlocking<Unit> {
        val http = client { ok to """{"items":[],"total":0,"page":0,"size":50}""" }
        val plain = BookOrbitCatalogSource(BookOrbitBrowseApi(http))
        assertThat(plain.series(server, null, 0, 50)).isInstanceOf(Outcome.Success::class.java)
        assertThat(requests.last()).doesNotContain("kind=")
        val withMagazines = BookOrbitCatalogSource(BookOrbitBrowseApi(http), hasMagazines = { true })
        withMagazines.series(server, null, 0, 50)
        assertThat(requests.last()).contains("kind=books")
    }

    @Test
    fun `an older server's book has no issue`() {
        val book = json.decodeFromString(
            net.dexxicon.reader.core.serverapi.browse.BookOrbitBook.serializer(),
            """{"id":1,"title":"A novel","seriesName":"Saga","seriesId":4}""",
        )
        assertThat(book.magazineIssue()).isNull()
    }

    @Test
    fun `progress reads a percent or a fraction`() {
        assertThat(bookOrbitProgress(null)).isNull()
        assertThat(bookOrbitProgress(0.0)).isNull()
        assertThat(bookOrbitProgress(50.0)).isWithin(0.001f).of(0.5f)
        assertThat(bookOrbitProgress(0.25)).isWithin(0.001f).of(0.25f)
    }
}
