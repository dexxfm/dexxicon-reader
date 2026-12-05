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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.LatencyBucket
import net.dexxicon.reader.core.model.stats.ProgressFunnel
import net.dexxicon.reader.core.serverapi.sessions.BookOrbitSessionHistoryApi
import net.dexxicon.reader.core.serverapi.sessions.GrimmorySessionHistoryApi
import net.dexxicon.reader.core.serverapi.stats.BookOrbitStatsApi
import net.dexxicon.reader.core.serverapi.stats.GrimmoryStatsApi
import org.junit.Test

/** issue #535 — the Me tab's extra numbers and reading sessions, from each server's own routes. */
class MeSourcesTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
    private val utc = TimeZone.UTC
    private val today = LocalDate(2026, 12, 5)

    /** Answers by path, or by path and query where a key has a `?`; anything else is 404. */
    private fun client(routes: Map<String, String>, status: Map<String, HttpStatusCode> = emptyMap(), requests: MutableList<String> = mutableListOf()) =
        HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            val full = path + (request.url.encodedQuery.takeIf { it.isNotEmpty() }?.let { "?$it" } ?: "")
            requests += full
            status[path]?.let { return@MockEngine respond("", it) }
            val body = routes[full] ?: routes[path]
            if (body == null) respond("", HttpStatusCode.NotFound)
            else respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }

    private val bookOrbit = Server("bo", "Home library", "https://bookorbit.example.test", ServerType.BOOKORBIT)
    private val grimmory = Server("gr", "Grimmory", "https://grimmory.example.test/", ServerType.GRIMMORY)

    private val bookOrbitRoutes = mapOf(
        "/api/v1/user-statistics/daily-reading" to """[{"day":"2026-12-04","readingSeconds":3600,"progressDelta":4,"eventsCount":2},{"day":"2026-12-03","readingSeconds":1200},{"day":"2025-12-30","readingSeconds":600}]""",
        "/api/v1/user-statistics/activity-overview" to """{"snapshot":{"currentStreak":2,"longestStreak":19},"goal":{"year":2026,"goalBooks":20,"completedBooks":14,"projectedBooks":15.2,"status":"behind","points":[]}}""",
        "/api/v1/user-statistics/peak-hours" to """[{"hour":21,"readingSeconds":3000,"eventsCount":3,"byFormat":{},"bySource":{}},{"hour":7,"readingSeconds":600}]""",
        "/api/v1/user-statistics/favorite-days" to """[{"dayOfWeek":0,"readingSeconds":4000},{"dayOfWeek":3,"readingSeconds":100}]""",
        "/api/v1/user-statistics/progress-funnel" to """{"days":365,"current":{"started":52,"reached25":41,"reached50":33,"reached75":27,"completed":23},"previous":{"started":40,"reached25":30,"reached50":22,"reached75":18,"completed":15}}""",
        "/api/v1/user-statistics/completion-latency" to """{"totalCompletions":5,"medianDays":12.5,"percentile75Days":40,"percentile90Days":90,"buckets":[{"label":"8-30d","minDays":8,"maxDays":30,"count":3},{"label":"0-7d","minDays":0,"maxDays":7,"count":2},{"label":"731d+","minDays":731,"maxDays":null,"count":0}]}""",
        "/api/v1/user-statistics/genre-reading-time" to """[{"genre":"Fantasy","readingSeconds":51000,"bySource":{}},{"genre":"History","readingSeconds":15300}]""",
    )

    @Test
    fun `BookOrbit's Me numbers come from its user-statistics routes`() = runBlocking<Unit> {
        val requests: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        val result = BookOrbitMeSource(BookOrbitStatsApi(client(bookOrbitRoutes, requests = requests))) { utc }.me(bookOrbit, today)
        val me = (result as MeResult.Ready).data
        assertThat(me.goal!!.goalBooks).isEqualTo(20)
        assertThat(me.goal!!.finished).isEqualTo(14)
        assertThat(me.secondsThisYear).isEqualTo(4800)
        assertThat(me.activeDays).hasSize(3)
        assertThat(me.longestStreak).isEqualTo(19)
        assertThat(me.rhythm!!.hourSeconds[21]).isEqualTo(3000)
        assertThat(me.rhythm!!.favouriteWeekday).isEqualTo(6) // Sunday
        assertThat(me.funnel!!.current).isEqualTo(ProgressFunnel(52, 41, 33, 27, 23))
        assertThat(me.funnel!!.previous!!.finished).isEqualTo(15)
        assertThat(me.latency!!.buckets.first()).isEqualTo(LatencyBucket(0, 7, 2))
        assertThat(me.latency!!.typicalDays).isEqualTo(12.5)
        assertThat(me.genres.map { it.genre }).containsExactly("Fantasy", "History").inOrder()
        assertThat(requests).contains("/api/v1/user-statistics/progress-funnel?days=365&comparePrevious=true")
        assertThat(requests).contains("/api/v1/user-statistics/daily-reading?days=730")
    }

    @Test
    fun `a BookOrbit without a goal or the extras still has its reading time`() = runBlocking<Unit> {
        val routes = mapOf(
            "/api/v1/user-statistics/daily-reading" to """[{"day":"2026-12-04","readingSeconds":60}]""",
            "/api/v1/user-statistics/activity-overview" to """{"snapshot":{"currentStreak":1,"longestStreak":1},"goal":{"year":2026,"goalBooks":null,"completedBooks":3}}""",
        )
        val me = (BookOrbitMeSource(BookOrbitStatsApi(client(routes))) { utc }.me(bookOrbit, today) as MeResult.Ready).data
        assertThat(me.goal).isNull()
        assertThat(me.hasTime).isTrue()
        assertThat(me.funnel).isNull()
        assertThat(me.latency).isNull()
        assertThat(me.rhythm).isNull()
    }

    private val grimmoryRoutes = mapOf(
        "/api/v1/user-stats/reading/streak" to """{"currentStreak":1,"longestStreak":5,"totalReadingDays":40,"last52Weeks":[{"date":"2026-12-04","active":true},{"date":"2026-12-05","active":false}]}""",
        "/api/v1/user-stats/reading/heatmap?year=2026" to """[{"date":"2026-12-04","count":3},{"date":"2026-11-01","count":1}]""",
        "/api/v1/user-stats/reading/peak-hours?year=2026" to """[{"hourOfDay":22,"sessionCount":2,"totalDurationSeconds":1800}]""",
        "/api/v1/user-stats/reading/peak-hours" to """[{"hourOfDay":22,"sessionCount":5,"totalDurationSeconds":9000}]""",
        "/api/v1/user-stats/reading/favorite-days" to """[{"dayOfWeek":2,"dayName":"Monday","sessionCount":3,"totalDurationSeconds":500}]""",
        "/api/v1/user-stats/reading/genres" to """[{"genre":"Comics","bookCount":2,"totalSessions":5,"totalDurationSeconds":27600,"averageSessionsPerBook":2.5},{"genre":null,"totalDurationSeconds":10}]""",
        "/api/v1/user-stats/reading/book-distributions" to """{"ratingDistribution":[{"rating":5,"count":6},{"rating":4,"count":9}],"progressDistribution":[],"statusDistribution":[]}""",
        "/api/v1/user-stats/reading/page-turner-scores" to """[{"bookId":12,"bookTitle":"Ivanhoe","gripScore":92,"totalSessions":9,"avgSessionDurationSeconds":2520.4}]""",
    )

    @Test
    fun `Grimmory's Me numbers come from its user-stats reading routes`() = runBlocking<Unit> {
        val me = (GrimmoryMeSource(GrimmoryStatsApi(client(grimmoryRoutes))) { utc }.me(grimmory, today) as MeResult.Ready).data
        assertThat(me.currentStreak).isEqualTo(1)
        assertThat(me.activeDays).containsExactly(LocalDate(2026, 12, 4), LocalDate(2026, 11, 1))
        assertThat(me.daySessions[LocalDate(2026, 12, 4)]).isEqualTo(3)
        assertThat(me.secondsThisYear).isEqualTo(1800)
        assertThat(me.rhythm!!.hourSeconds[22]).isEqualTo(9000)
        assertThat(me.rhythm!!.favouriteWeekday).isEqualTo(0) // Monday
        assertThat(me.genres.single().genre).isEqualTo("Comics")
        assertThat(me.ratings!!.counts).containsExactly(0L, 0L, 0L, 9L, 6L).inOrder()
        val turner = me.pageTurners.single()
        assertThat(turner.title).isEqualTo("Ivanhoe")
        assertThat(turner.coverUrl).isEqualTo("https://grimmory.example.test/api/v1/media/book/12/cover")
        assertThat(turner.averageSeconds).isEqualTo(2520)
    }

    @Test
    fun `a Grimmory account without the stats permission is told apart`() = runBlocking<Unit> {
        val forbidden = client(grimmoryRoutes, status = mapOf("/api/v1/user-stats/reading/streak" to HttpStatusCode.Forbidden))
        assertThat(GrimmoryMeSource(GrimmoryStatsApi(forbidden)) { utc }.me(grimmory, today)).isEqualTo(MeResult.NoPermission)
        val down = client(grimmoryRoutes, status = mapOf("/api/v1/user-stats/reading/streak" to HttpStatusCode.BadGateway))
        assertThat(GrimmoryMeSource(GrimmoryStatsApi(down)) { utc }.me(grimmory, today)).isInstanceOf(MeResult.Failed::class.java)
    }

    @Test
    fun `the repository adds every server up and names those without permission`() = runBlocking<Unit> {
        val grimmoryDenied = Server("gr2", "Other Grimmory", "https://grimmory2.example.test", ServerType.GRIMMORY)
        val engine = MockEngine { request ->
            val host = request.url.host
            val path = request.url.encodedPath
            val query = request.url.encodedQuery.takeIf { it.isNotEmpty() }?.let { "?$it" } ?: ""
            when {
                host.startsWith("grimmory2") -> respond("", HttpStatusCode.Forbidden)
                host.startsWith("bookorbit") -> (bookOrbitRoutes[path])?.let {
                    respond(it, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                } ?: respond("", HttpStatusCode.NotFound)
                else -> (grimmoryRoutes[path + query] ?: grimmoryRoutes[path])?.let {
                    respond(it, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                } ?: respond("", HttpStatusCode.NotFound)
            }
        }
        val http = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }
        val servers = flowOf(listOf(bookOrbit, grimmory, grimmoryDenied, Server("k", "Kavita", "https://k.example.test", ServerType.KAVITA)))
        val bookOrbitStats = BookOrbitStatsApi(http)
        val grimmoryStats = GrimmoryStatsApi(http)
        val repository = StatsRepository(
            servers = servers,
            bookOrbit = BookOrbitStatsSource(bookOrbitStats),
            grimmory = GrimmoryStatsSource(grimmoryStats),
            io = Dispatchers.Unconfined,
            bookOrbitMe = BookOrbitMeSource(bookOrbitStats) { utc },
            grimmoryMe = GrimmoryMeSource(grimmoryStats) { utc },
            sessions = ReadingSessionsRepository(
                servers = servers,
                bookOrbit = BookOrbitSessionHistory(BookOrbitSessionHistoryApi(http), bookOrbitStats),
                grimmory = GrimmorySessionHistory(GrimmorySessionHistoryApi(http), grimmoryStats) { utc },
                io = Dispatchers.Unconfined,
            ),
        )
        val result = repository.meMoreEverywhere(today)
        assertThat(result.noPermission.map { it.id }).containsExactly("gr2")
        val more = result.more
        assertThat(more.goal!!.from).containsExactly(ServerType.BOOKORBIT)
        assertThat(more.time!!.value.seconds).isEqualTo(4800 + 1800)
        assertThat(more.genres!!.value.map { it.genre }).containsExactly("Fantasy", "Comics", "History").inOrder()
        assertThat(more.ratings!!.from).containsExactly(ServerType.GRIMMORY)
        assertThat(more.recent).isNull()
    }
}
