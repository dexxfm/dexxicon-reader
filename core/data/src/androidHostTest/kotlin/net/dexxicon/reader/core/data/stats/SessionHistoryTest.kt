package net.dexxicon.reader.core.data.stats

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.sessions.BookOrbitBookSession
import net.dexxicon.reader.core.serverapi.sessions.BookOrbitSessionHistoryApi
import net.dexxicon.reader.core.serverapi.sessions.GrimmoryBookSession
import net.dexxicon.reader.core.serverapi.sessions.GrimmorySessionHistoryApi
import net.dexxicon.reader.core.serverapi.stats.BookOrbitStatsApi
import net.dexxicon.reader.core.serverapi.stats.GrimmoryStatsApi
import org.junit.Test

/** issue #535 — reading sessions read back from BookOrbit and Grimmory. */
class SessionHistoryTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
    private val utc = TimeZone.UTC
    private val bookOrbit = Server("bo", "Home library", "https://bookorbit.example.test", ServerType.BOOKORBIT)
    private val grimmory = Server("gr", "Grimmory", "https://grimmory.example.test", ServerType.GRIMMORY)

    private fun client(answer: (path: String, query: Map<String, String>) -> String?, requests: MutableList<String> = mutableListOf()) =
        HttpClient(MockEngine { request ->
            val query = request.url.parameters.names().associateWith { request.url.parameters[it].orEmpty() }
            requests += request.url.encodedPath + "?" + request.url.encodedQuery
            val body = answer(request.url.encodedPath, query)
            if (body == null) respond("", HttpStatusCode.NotFound)
            else respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }

    @Test
    fun `source labels say where a sitting was read`() {
        assertThat(bookOrbitSourceLabel("web")).isEqualTo("Web reader")
        assertThat(bookOrbitSourceLabel("bookorbit")).isEqualTo("Web reader")
        assertThat(bookOrbitSourceLabel("koreader")).isEqualTo("KOReader")
        assertThat(bookOrbitSourceLabel("KOBO")).isEqualTo("Kobo")
        assertThat(bookOrbitSourceLabel("manual")).isEqualTo("Added by hand")
        assertThat(bookOrbitSourceLabel("android")).isEqualTo("Android app")
        assertThat(bookOrbitSourceLabel("ios")).isEqualTo("iOS app")
        assertThat(bookOrbitSourceLabel("watchos")).isEqualTo("Apple Watch")
        assertThat(bookOrbitSourceLabel("someday")).isEqualTo("Someday")
        assertThat(bookOrbitSourceLabel(null)).isNull()
        assertThat(bookOrbitSourceLabel("")).isNull()
    }

    @Test
    fun `a BookOrbit session starts where it ended less what it gained`() {
        val session = BookOrbitBookSession(
            id = 1, startedAt = "2026-12-05T21:12:00Z", durationSeconds = 2880,
            progressDelta = 7.2, endProgress = 62.4, source = "koreader",
        ).toSession(bookOrbit, "42", "Ivanhoe")!!
        assertThat(session.startProgress!!).isWithin(0.001).of(55.2)
        assertThat(session.endProgress).isEqualTo(62.4)
        assertThat(session.source).isEqualTo("KOReader")
        assertThat(session.coverUrl).isEqualTo("https://bookorbit.example.test/api/v1/books/42/cover")
        val noProgress = BookOrbitBookSession(id = 2, startedAt = "2026-12-05T21:12:00Z").toSession(bookOrbit, "42", null)!!
        assertThat(noProgress.startProgress).isNull()
        assertThat(noProgress.endProgress).isNull()
        assertThat(BookOrbitBookSession(id = 3, startedAt = null).toSession(bookOrbit, "42", null)).isNull()
    }

    @Test
    fun `a Grimmory session keeps its own start, or works it out from the gain`() {
        val own = GrimmoryBookSession(id = 1, bookId = 12, startTime = "2026-12-05T21:12:00Z", startProgress = 10.0, endProgress = 20.0, progressDelta = 10.0)
            .toSession(grimmory, "12")!!
        assertThat(own.startProgress).isEqualTo(10.0)
        assertThat(own.source).isNull()
        val worked = GrimmoryBookSession(id = 2, startTime = "2026-12-05T21:12:00Z", endProgress = 20.0, progressDelta = 5.0).toSession(grimmory, "12")!!
        assertThat(worked.startProgress).isEqualTo(15.0)
        assertThat(worked.bookId).isEqualTo("12")
        assertThat(worked.coverUrl).isEqualTo("https://grimmory.example.test/api/v1/media/book/12/cover")
    }

    @Test
    fun `a BookOrbit book's sessions come page by page with the server's totals`() = runBlocking<Unit> {
        val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val api = BookOrbitSessionHistoryApi(
            client({ path, query ->
                if (path != "/api/v1/books/42/sessions") return@client null
                val page = query["page"]!!.toInt()
                val items = (0 until if (page == 1) 100 else 3).joinToString(",") { i ->
                    """{"id":${page * 1000 + i},"startedAt":"2026-11-${(i % 28 + 1).toString().padStart(2, '0')}T10:00:00Z","durationSeconds":60,"source":"web"}"""
                }
                """{"items":[$items],"total":103,"page":$page,"pageSize":100,"stats":{"totalSessions":103,"totalSeconds":6180,"firstSessionAt":"2026-11-01T10:00:00Z"}}"""
            }, requests),
        )
        val reading = BookOrbitSessionHistory(api, BookOrbitStatsApi(HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) })))
            .forBook(bookOrbit, "42")
        assertThat(reading.sittings).isEqualTo(103)
        assertThat(reading.totalSeconds).isEqualTo(6180)
        assertThat(reading.sessions).hasSize(103)
        assertThat(reading.startedAt).isEqualTo(parseInstantMillis("2026-11-01T10:00:00Z"))
        assertThat(reading.sessions.first().startedAt).isAtLeast(reading.sessions.last().startedAt)
        assertThat(requests).containsExactly(
            "/api/v1/books/42/sessions?page=1&pageSize=100",
            "/api/v1/books/42/sessions?page=2&pageSize=100",
        ).inOrder()
    }

    @Test
    fun `a merged book's audiobook half reads the plain book's sessions`() = runBlocking<Unit> {
        // issue #755 — the half's id never goes into a BookOrbit path.
        val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val api = BookOrbitSessionHistoryApi(
            client({ path, _ ->
                if (path != "/api/v1/books/42/sessions") return@client null
                """{"items":[{"id":1,"startedAt":"2026-12-05T21:12:00Z","durationSeconds":60,"format":"mp3"}],"total":1,"stats":{"totalSessions":1,"totalSeconds":60}}"""
            }, requests),
        )
        val reading = BookOrbitSessionHistory(api, BookOrbitStatsApi(HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) })))
            .forBook(bookOrbit, "42~audiobook")
        assertThat(requests).containsExactly("/api/v1/books/42/sessions?page=1&pageSize=100")
        assertThat(reading.sittings).isEqualTo(1)
        assertThat(reading.sessions.single().bookId).isEqualTo("42~audiobook")
        assertThat(reading.sessions.single().coverUrl).isEqualTo("https://bookorbit.example.test/api/v1/books/42/cover")
    }

    @Test
    fun `a Grimmory book's sessions are added up from every page`() = runBlocking<Unit> {
        val api = GrimmorySessionHistoryApi(
            client({ path, query ->
                if (path != "/api/v1/reading-sessions/book/12") return@client null
                when (query["page"]) {
                    "0" -> {
                        val items = (0 until 100).joinToString(",") { i ->
                            """{"id":${1000 + i},"bookId":12,"startTime":"2026-12-02T10:${(i % 60).toString().padStart(2, '0')}:00Z","durationSeconds":60}"""
                        }
                        """{"content":[$items],"totalElements":101,"last":false}"""
                    }
                    else -> """{"content":[{"id":1,"bookId":12,"startTime":"2026-11-24T10:00:00Z","durationSeconds":1200}],"totalElements":101,"last":true}"""
                }
            }),
        )
        val reading = GrimmorySessionHistory(api, GrimmoryStatsApi(HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) }))) { utc }
            .forBook(grimmory, "12")
        // Read until the server says it's the last page.
        assertThat(reading.sittings).isEqualTo(101)
        assertThat(reading.totalSeconds).isEqualTo(100 * 60 + 1200)
        assertThat(reading.startedAt).isEqualTo(parseInstantMillis("2026-11-24T10:00:00Z"))
    }

    @Test
    fun `BookOrbit's recent sessions find their books in the weekly timeline`() = runBlocking<Unit> {
        // The weeks are asked for at once, so the list must take adds from several threads.
        val requests: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        val http = client({ path, query ->
            when (path) {
                "/api/v1/user-statistics/session-timeline" -> if (query["week"] == "49") {
                    """{"year":2026,"week":49,"items":[
                        {"sessionId":31,"bookId":1,"bookTitle":"Ivanhoe","bookSource":"android","startedAt":"2026-12-05T21:12:00Z","durationSeconds":2880},
                        {"sessionId":32,"bookId":2,"bookTitle":"Saga","bookSource":"bookorbit","startedAt":"2026-12-04T22:40:00Z","durationSeconds":1500}]}"""
                } else {
                    """{"items":[]}"""
                }
                "/api/v1/books/1/sessions" -> """{"items":[{"id":31,"startedAt":"2026-12-05T21:12:00Z","durationSeconds":2880,"progressDelta":7,"endProgress":62,"source":"android"}],"total":1,"stats":{"totalSessions":1}}"""
                else -> null // Book 2's own list fails: its timeline row stands in.
            }
        }, requests)
        val sessions = BookOrbitSessionHistory(BookOrbitSessionHistoryApi(http), BookOrbitStatsApi(http))
            .recent(bookOrbit, since = LocalDate(2026, 11, 7), today = LocalDate(2026, 12, 5), maxBooks = 4)
        assertThat(sessions.map { it.title }).containsExactly("Ivanhoe", "Saga").inOrder()
        assertThat(sessions.first().gained).isEqualTo(7.0)
        assertThat(sessions.first().source).isEqualTo("Android app")
        assertThat(sessions.last().endProgress).isNull()
        assertThat(sessions.last().source).isEqualTo("Web reader")
        assertThat(requests).contains("/api/v1/books/1/sessions?page=1&pageSize=100&dateFrom=2026-11-07")
        assertThat(requests.count { it.startsWith("/api/v1/user-statistics/session-timeline") }).isEqualTo(5)
    }

    @Test
    fun `Grimmory's recent sessions find their books by their last session day`() = runBlocking<Unit> {
        val http = client({ path, query ->
            when (path) {
                "/api/v1/user-stats/reading/book-timeline" -> if (query["year"] == "2026") {
                    """[{"bookId":12,"title":"Ivanhoe","firstSessionDate":"2026-11-20","lastSessionDate":"2026-12-04","totalSessions":3,"totalDurationSeconds":4000},
                        {"bookId":13,"title":"Old book","firstSessionDate":"2026-01-02","lastSessionDate":"2026-02-01","totalSessions":1,"totalDurationSeconds":100}]"""
                } else {
                    null
                }
                "/api/v1/reading-sessions/book/12" -> """{"content":[
                    {"id":3,"bookId":12,"startTime":"2026-12-04T20:00:00Z","durationSeconds":600,"startProgress":40,"endProgress":45},
                    {"id":1,"bookId":12,"startTime":"2026-10-01T20:00:00Z","durationSeconds":600}],"totalElements":2,"last":true}"""
                else -> null
            }
        })
        val sessions = GrimmorySessionHistory(GrimmorySessionHistoryApi(http), GrimmoryStatsApi(http)) { utc }
            .recent(grimmory, since = LocalDate(2026, 11, 7), today = LocalDate(2026, 12, 5), maxBooks = 4)
        // The old book isn't asked for, and the book's sitting from before the window is left out.
        assertThat(sessions).hasSize(1)
        assertThat(sessions.single().title).isEqualTo("Ivanhoe")
        assertThat(sessions.single().gained).isEqualTo(5.0)
    }

    @Test
    fun `books on servers without a sessions API have no reading`() = runBlocking<Unit> {
        val kavita = Server("k", "Kavita", "https://k.example.test", ServerType.KAVITA)
        val http = HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) })
        val repository = ReadingSessionsRepository(
            servers = flowOf(listOf(kavita, bookOrbit)),
            bookOrbit = BookOrbitSessionHistory(BookOrbitSessionHistoryApi(http), BookOrbitStatsApi(http)),
            grimmory = GrimmorySessionHistory(GrimmorySessionHistoryApi(http), GrimmoryStatsApi(http)),
            io = Dispatchers.Unconfined,
        )
        assertThat(repository.forBook("k", "1")).isNull()
        // A server that couldn't be asked has none to show either.
        assertThat(repository.forBook("bo", "1")).isNull()
        assertThat(repository.forBook("missing", "1")).isNull()
    }
}
