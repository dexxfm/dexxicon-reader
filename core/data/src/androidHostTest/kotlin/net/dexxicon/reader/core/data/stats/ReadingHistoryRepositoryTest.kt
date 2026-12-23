package net.dexxicon.reader.core.data.stats

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.CawpileKind
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.HistoryPeriod
import net.dexxicon.reader.core.model.stats.HistoryRecordKind
import net.dexxicon.reader.core.model.stats.ReadOutcome
import net.dexxicon.reader.core.serverapi.stats.BookOrbitReadingHistoryApi
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** issue #798 — BookOrbit reading history: what is asked, read back, changed and kept. */
class ReadingHistoryRepositoryTest {

    private val bookOrbit = Server(
        id = "bo",
        displayName = "Library",
        baseUrl = "https://bo.test",
        type = ServerType.BOOKORBIT,
        authMode = AuthMode.NATIVE,
        username = "tester",
    )
    private val grimmory = bookOrbit.copy(id = "gr", type = ServerType.GRIMMORY)
    private val requests: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())
    private val bodies: MutableList<String> = Collections.synchronizedList(mutableListOf())
    @get:Rule
    val temp = TemporaryFolder()

    /** When true, every request fails as if offline. */
    private var offline = false

    private fun MockRequestHandleScope.reply(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun repository(
        features: String = """["reading-history","cawpile-ratings"]""",
        cawpileOn: Boolean = true,
        handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData? = { null },
    ): ReadingHistoryRepository {
        val client = HttpClient(
            MockEngine { request ->
                if (offline) throw java.io.IOException("offline")
                requests += request
                bodies += (request.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString().orEmpty()
                handler(request) ?: when (request.url.encodedPath) {
                    "/api/v1/app-info" -> reply("""{"version":"3.13.0","features":$features}""")
                    "/api/v1/reading-history/summary" -> reply(SUMMARY)
                    "/api/v1/reading-history" -> reply(PAGE)
                    "/api/v1/reading-history/41/marks" -> reply(MARKS)
                    else -> reply("{}")
                }
            },
        ) {
            expectSuccess = false
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }) }
        }
        return ReadingHistoryRepository(
            api = BookOrbitReadingHistoryApi(client),
            servers = flowOf(listOf(bookOrbit, grimmory)),
            io = Dispatchers.Unconfined,
            cawpileOn = { cawpileOn },
            directory = temp.root.resolve("history").path.replace('\\', '/'),
        )
    }

    @Test
    fun `only BookOrbit servers that list reading-history have it`() = runTest {
        assertThat(repository().historyServers().map { it.id }).containsExactly("bo")
        assertThat(repository(features = """["cawpile-ratings"]""").historyServers()).isEmpty()
        assertThat(repository { if (it.url.encodedPath == "/api/v1/app-info") reply("", HttpStatusCode.NotFound) else null }.historyServers()).isEmpty()
        // Grimmory is never asked.
        assertThat(requests.map { it.url.host }.toSet()).containsExactly("bo.test")
    }

    @Test
    fun `the summary maps figures, months, records, devices and the goal`() = runTest {
        val load = repository().summary(bookOrbit, HistoryPeriod(2026, 4)) as HistoryLoad.Ready
        val summary = load.value
        assertThat(requests.last().url.parameters["year"]).isEqualTo("2026")
        assertThat(requests.last().url.parameters["quarter"]).isEqualTo("4")
        assertThat(summary.books).isEqualTo(23)
        assertThat(summary.rereads).isEqualTo(3)
        assertThat(summary.years).containsExactly(2026 to 26, 2025 to 31).inOrder()
        assertThat(summary.monthReads).hasSize(12)
        assertThat(summary.monthReads[11]).isEqualTo(3)
        assertThat(summary.outcomes[ReadOutcome.ABANDONED]).isEqualTo(2)
        assertThat(summary.allReads).isEqualTo(29)
        assertThat(summary.records.getValue(HistoryRecordKind.FASTEST).value).isEqualTo(211)
        assertThat(summary.records.getValue(HistoryRecordKind.LONGEST_BOOK).coverUrl).isEqualTo("https://bo.test/api/v1/books/7/cover")
        // A record of a removed book has no cover to open; a book read once is no "most re-read".
        assertThat(summary.records.getValue(HistoryRecordKind.LONGEST_READ).bookId).isNull()
        assertThat(summary.records).doesNotContainKey(HistoryRecordKind.MOST_REREAD)
        assertThat(summary.sources).containsExactly("android" to 18, "bookorbit" to 4).inOrder()
        assertThat(summary.goal!!.target).isEqualTo(30)
    }

    @Test
    fun `a page of reads maps each read, its stars, CAWPILE and months`() = runTest {
        val repo = repository()
        val query = ReadsQuery(HistoryPeriod(2026), setOf(ReadOutcome.COMPLETED, ReadOutcome.ABANDONED), search = "  dune ", newestFirst = false)
        val page = (repo.page(bookOrbit, query, 0) as HistoryLoad.Ready).value
        val params = requests.last().url.parameters
        assertThat(params["outcomes"]).isEqualTo("completed,abandoned")
        assertThat(params["search"]).isEqualTo("dune")
        assertThat(params["sort"]).isEqualTo("oldest")
        assertThat(params["offset"]).isEqualTo("0")
        assertThat(params["limit"]).isEqualTo("50")

        assertThat(page.total).isEqualTo(2)
        assertThat(page.months!!.single().key).isEqualTo("2026-12")
        val first = page.items[0]
        assertThat(first.key).isEqualTo("bo::41")
        assertThat(first.bookId).isEqualTo("7")
        assertThat(first.rating).isEqualTo(4.5)
        assertThat(first.rereadNumber).isEqualTo(2)
        assertThat(first.cawpile!!.kind).isEqualTo(CawpileKind.FICTION)
        assertThat(first.cawpile!!.scores).containsExactly(8, 9, 7, 8, 8, 6, 9).inOrder()
        val second = page.items[1]
        assertThat(second.outcome).isEqualTo(ReadOutcome.ABANDONED)
        assertThat(second.bookId).isNull()
        assertThat(second.coverUrl).isNull()
        assertThat(repo.reads.value.keys).containsExactly("bo::41", "bo::42")
    }

    @Test
    fun `no outcome chosen asks for all of them`() {
        val params = ReadingHistoryRepository.readsParams(ReadsQuery(HistoryPeriod.ALL_TIME, emptySet())).toMap()
        assertThat(params["outcomes"]).isEqualTo("completed,skimmed,abandoned")
        assertThat(params).doesNotContainKey("search")
        assertThat(params).doesNotContainKey("year")
    }

    @Test
    fun `marks keep the highlights' text and colour and the journal`() = runTest {
        val marks = (repository().marks(bookOrbit, 41) as HistoryLoad.Ready).value
        assertThat(marks.highlights.map { it.text }).containsExactly("A quote")
        assertThat(marks.highlights.single().color).isEqualTo("#FACC15")
        assertThat(marks.highlightCount).isEqualTo(12)
        assertThat(marks.journal).containsExactly("A thought")
    }

    @Test
    fun `a read's stars go to the read, and the change shows everywhere`() = runTest {
        val repo = repository { req ->
            if (req.method == HttpMethod.Patch) reply("""{"rating":4,"ratingExact":4,"bookRatingChanged":true,"cawpile":null}""") else null
        }
        val read = (repo.page(bookOrbit, ReadsQuery(HistoryPeriod(2026)), 0) as HistoryLoad.Ready).value.items[0]
        val version = repo.version.value

        val change = repo.setRating(read, 4).getOrThrow()

        assertThat(requests.last().url.encodedPath).isEqualTo("/api/v1/reading-history/41/rating")
        assertThat(bodies.last()).isEqualTo("""{"rating":4.0}""")
        assertThat(change.bookRatingChanged).isTrue()
        assertThat(repo.reads.value.getValue("bo::41").rating).isEqualTo(4.0)
        assertThat(repo.reads.value.getValue("bo::41").cawpile).isNull()
        assertThat(repo.version.value).isGreaterThan(version)
    }

    @Test
    fun `CAWPILE is saved to the read, as letters`() = runTest {
        val repo = repository { req ->
            if (req.method == HttpMethod.Put) {
                reply("""{"rating":3.5,"bookRatingChanged":false,"cawpile":{"variant":"nonfiction","scores":{"c":5,"a":5,"w":5,"p":5,"i":5,"l":5,"e":5},"score":5.0}}""")
            } else {
                null
            }
        }
        val read = (repo.page(bookOrbit, ReadsQuery(HistoryPeriod(2026)), 0) as HistoryLoad.Ready).value.items[0]

        val change = repo.saveCawpile(read, CawpileKind.NONFICTION, List(7) { 5 }).getOrThrow()

        assertThat(requests.last().url.encodedPath).isEqualTo("/api/v1/reading-history/41/cawpile")
        assertThat(bodies.last()).contains("\"variant\":\"nonfiction\"")
        assertThat(bodies.last()).contains("\"c\":5")
        assertThat(change.read.cawpile!!.kind).isEqualTo(CawpileKind.NONFICTION)
        assertThat(change.read.rating).isEqualTo(3.5)
        assertThat(repo.scored.value.map { it.key }).containsExactly("bo::41")
    }

    @Test
    fun `a read of a book on the server is removed through the book, a removed book's through history`() = runTest {
        val repo = repository { req -> if (req.method == HttpMethod.Delete) reply("", HttpStatusCode.NoContent) else null }
        val (live, gone) = (repo.page(bookOrbit, ReadsQuery(HistoryPeriod(2026)), 0) as HistoryLoad.Ready).value.items

        repo.remove(live).getOrThrow()
        assertThat(requests.last().url.encodedPath).isEqualTo("/api/v1/books/7/reading-attempts/41")
        repo.remove(gone).getOrThrow()
        assertThat(requests.last().url.encodedPath).isEqualTo("/api/v1/reading-history/42")
        assertThat(repo.reads.value).isEmpty()
    }

    @Test
    fun `a removal the server refuses is reported and the read stays`() = runTest {
        val repo = repository { req -> if (req.method == HttpMethod.Delete) reply("{}", HttpStatusCode.Forbidden) else null }
        val read = (repo.page(bookOrbit, ReadsQuery(HistoryPeriod(2026)), 0) as HistoryLoad.Ready).value.items[0]
        assertThat(repo.remove(read).isFailure).isTrue()
        assertThat(repo.reads.value).containsKey("bo::41")
    }

    @Test
    fun `offline, the last loaded copy shows`() = runTest {
        val repo = repository()
        repo.historyServers()
        val fresh = repo.summary(bookOrbit, HistoryPeriod(2026)) as HistoryLoad.Ready
        assertThat(fresh.offline).isFalse()

        offline = true
        val kept = repo.summary(bookOrbit, HistoryPeriod(2026)) as HistoryLoad.Ready
        assertThat(kept.offline).isTrue()
        assertThat(kept.value.books).isEqualTo(23)
        // Never loaded: nothing to show.
        assertThat(repo.summary(bookOrbit, HistoryPeriod(2024))).isInstanceOf(HistoryLoad.Failed::class.java)
        // A server not asked yet this run still counts, from its kept copy.
        assertThat(repository().historyServers().map { it.id }).containsExactly("bo")
    }

    @Test
    fun `the Me overview adds up the year, the latest reads and the scored books`() = runTest {
        val overview = repository().overview(2026)!!
        assertThat(overview.books).isEqualTo(23)
        assertThat(overview.goal!!.reached).isEqualTo(23)
        assertThat(overview.anyReads).isTrue()
        assertThat(overview.cawpile.keys).containsExactly(CawpileKind.FICTION)
        assertThat(repository(cawpileOn = false).overview(2026)!!.cawpile).isEmpty()
        assertThat(repository(features = "[]").overview(2026)).isNull()
    }

    private companion object {
        val SUMMARY = """
            {"year":2026,"quarter":null,"years":[{"year":2025,"reads":31},{"year":2026,"reads":26}],
             "reads":26,"books":23,"rereads":3,"pages":8123,"seconds":302400,"daysRead":141,
             "averageRating":4.1,"ratedReads":18,"notCounted":3,
             "outcomes":{"completed":26,"skimmed":1,"abandoned":2},
             "months":[{"month":1,"reads":2},{"month":12,"reads":3}],
             "records":{
               "longestBook":{"item":{"id":5,"bookId":7,"title":"Long"},"value":812},
               "longestRead":{"item":{"id":6,"bookId":null,"title":"Gone"},"value":41},
               "fastest":{"item":{"id":7,"bookId":8,"title":"Quick"},"value":210.6},
               "mostReread":{"item":{"id":8,"bookId":9,"title":"Once"},"value":1}
             },
             "sources":[{"source":"bookorbit","reads":4},{"source":"android","reads":18},{"source":"kobo","reads":0}],
             "goal":{"target":30,"reached":23,"metOn":null}}
        """.trimIndent()

        val PAGE = """
            {"items":[
              {"id":41,"bookId":7,"title":"Dune","authors":["Frank Herbert"],"pageCount":612,
               "startedOn":"2026-12-08","endedOn":"2026-12-14","outcome":"completed","readNumber":2,
               "completedReads":2,"sessions":9,"seconds":15000,"sources":["android"],"rating":4,"ratingExact":4.5,
               "cawpile":{"variant":"fiction","scores":{"c":8,"a":9,"w":7,"p":8,"i":8,"l":6,"e":9},"score":7.9},
               "highlightCount":12,"journalCount":1},
              {"id":42,"bookId":null,"title":"Gone","outcome":"abandoned","progressPercent":34,
               "startedOn":"2026-11-01","endedOn":"2026-11-20"}
             ],
             "offset":0,"limit":50,"total":2,
             "months":[{"month":"2026-12","reads":1,"completed":1,"rereads":1,"pages":612,"seconds":15000}]}
        """.trimIndent()

        val MARKS = """
            {"highlights":[{"id":1,"text":" A quote ","color":"#FACC15"},{"id":2,"text":"  ","color":"#000000"}],
             "highlightCount":12,"journal":[{"id":3,"body":"A thought"}],"journalCount":1}
        """.trimIndent()
    }
}
