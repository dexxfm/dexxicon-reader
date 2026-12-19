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
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.LatencyBucket
import net.dexxicon.reader.core.model.stats.MonthCount
import net.dexxicon.reader.core.model.stats.NameCount
import net.dexxicon.reader.core.model.stats.ProgressFunnel
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.stats.BookOrbitFinishedBook
import net.dexxicon.reader.core.serverapi.stats.BookOrbitFinishedBooks
import net.dexxicon.reader.core.serverapi.stats.BookOrbitStatsApi
import org.junit.Test

/**
 * issue #782 — BookOrbit 3.13.0 removed the statistics routes Stats, Me and Year in Review used,
 * so the app falls back to its new Library Stats and My Reading routes. Responses are shaped as
 * 3.13.0's `library-statistics.ts` and `my-reading-statistics.ts` describe them, trimmed.
 */
class BookOrbitNewRoutesTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
    private val utc = TimeZone.UTC
    private val today = LocalDate(2026, 12, 16)
    private val bookOrbit = Server("bo", "Home library", "https://bookorbit.example.test", ServerType.BOOKORBIT)

    /** Answers by path and query, or by path alone; anything else is 404, as 3.13.0 answers a removed route. */
    private fun client(
        routes: Map<String, String>,
        status: Map<String, HttpStatusCode> = emptyMap(),
        requests: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf()),
    ) = HttpClient(MockEngine { request ->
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

    private val libraryRoutes = mapOf(
        "/api/v1/statistics/library-overview" to """{"libraryIds":[1,2],"books":342,"addedThisYear":12,"storageBytes":68767522195,"authors":115,"series":60,"publishers":92,"medianScore":81,"lowScoreCount":4}""",
        "/api/v1/statistics/library-languages" to """{"libraryIds":[1,2],"totalBooks":342,"languages":[{"key":"en","spelling":null,"books":300}],"languageTotal":5,"noLanguageCount":2,"spellingCount":7}""",
        "/api/v1/statistics/library-formats" to """{"libraryIds":[1,2],"totalBooks":342,"formats":[{"format":"cbz","books":65,"bytes":1},{"format":"EPUB","books":129,"bytes":2},{"format":"","books":1,"bytes":0}],"libraries":[],"moreLibraries":0,"links":[]}""",
        "/api/v1/statistics/library-authors" to """{"libraryIds":[1],"authors":[{"id":90,"name":"Hiroya Oku","books":21},{"id":26,"name":"Loren L. Coleman","books":16}],"authorTotal":115,"singleBookAuthors":80}""",
        "/api/v1/statistics/library-genres" to """{"libraryIds":[1],"totalBooks":342,"genres":[{"id":6,"name":"Science Fiction","books":147},{"id":7,"name":"Fiction","books":88}],"genreTotal":303,"noGenreCount":89,"links":[]}""",
        "/api/v1/statistics/library-published" to """{"libraryIds":[1],"totalBooks":342,"years":[{"year":2011,"books":23},{"year":1985,"books":1}],"unknownCount":26}""",
    )

    @Test
    fun `library stats come from 3_13's Library Stats cards when the old routes are gone`() = runBlocking<Unit> {
        val requests: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        val source = BookOrbitStatsSource(BookOrbitStatsApi(client(libraryRoutes, requests = requests)))
        val stats = (source.library(bookOrbit, refresh = false) as Outcome.Success).value
        assertThat(stats.books).isEqualTo(342)
        assertThat(stats.authors).isEqualTo(115)
        assertThat(stats.series).isEqualTo(60)
        assertThat(stats.publishers).isEqualTo(92)
        assertThat(stats.languages).isEqualTo(5)
        assertThat(stats.storageBytes).isEqualTo(68767522195)
        assertThat(stats.formats).containsExactly(NameCount("epub", 129), NameCount("cbz", 65)).inOrder()
        assertThat(stats.topAuthors.first()).isEqualTo(NameCount("Hiroya Oku", 21))
        assertThat(stats.genres.map { it.name }).containsExactly("Science Fiction", "Fiction").inOrder()
        assertThat(stats.publicationYears.map { it.year }).containsExactly(1985, 2011).inOrder()
        assertThat(requests).contains("/api/v1/statistics/summary") // asked first, for older servers
    }

    @Test
    fun `an older server's own statistics are used without asking the new routes`() = runBlocking<Unit> {
        val requests: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        val routes = mapOf(
            "/api/v1/statistics/summary" to """{"totalBooks":3,"totalAuthors":2,"totalSeries":1,"totalPublishers":1,"totalLanguages":1}""",
            "/api/v1/statistics/format-distribution" to """{"items":[{"format":"epub","count":3}]}""",
            "/api/v1/statistics/top-authors" to """{"items":[]}""",
            "/api/v1/statistics/genre-distribution" to """{"items":[]}""",
            "/api/v1/statistics/publication-year-timeline" to """{"items":[]}""",
        )
        val stats = (BookOrbitStatsSource(BookOrbitStatsApi(client(routes, requests = requests))).library(bookOrbit, false) as Outcome.Success).value
        assertThat(stats.books).isEqualTo(3)
        assertThat(requests.none { "library-" in it }).isTrue()
    }

    @Test
    fun `a server error on the old routes is reported, not taken for a newer server`() = runBlocking<Unit> {
        val status = mapOf("/api/v1/statistics/summary" to HttpStatusCode.InternalServerError)
        val outcome = BookOrbitStatsSource(BookOrbitStatsApi(client(libraryRoutes, status))).library(bookOrbit, false)
        assertThat((outcome as Outcome.Failure).error).isNotInstanceOf(DexxiconError.Unsupported::class.java)
    }

    @Test
    fun `a slow server error on the summary still wins over quick 404s from the other old routes`() = runBlocking<Unit> {
        // issue #841 — the 404s always land first here; before the fix this fell back to the new routes.
        val client = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path == "/api/v1/statistics/summary" -> { kotlinx.coroutines.delay(200); respond("", HttpStatusCode.InternalServerError) }
                path in libraryRoutes -> respond(libraryRoutes.getValue(path), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                else -> respond("", HttpStatusCode.NotFound)
            }
        }) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }
        val outcome = BookOrbitStatsSource(BookOrbitStatsApi(client)).library(bookOrbit, false)
        assertThat(outcome).isInstanceOf(Outcome.Failure::class.java)
        assertThat((outcome as Outcome.Failure).error).isNotInstanceOf(DexxiconError.Unsupported::class.java)
    }

    @Test
    fun `a server with neither the old nor the new routes still says it has no statistics`() = runBlocking<Unit> {
        val outcome = BookOrbitStatsSource(BookOrbitStatsApi(client(emptyMap()))).library(bookOrbit, false)
        assertThat((outcome as Outcome.Failure).error).isInstanceOf(DexxiconError.Unsupported::class.java)
    }

    @Test
    fun `the finished-by-month chart comes from 3_13's finished books`() = runBlocking<Unit> {
        val routes = mapOf(
            "/api/v1/user-statistics/summary" to """{"trackedBooks":56,"startedBooks":52,"inProgressBooks":29,"completedBooks":23,"meanProgressPercent":42.92}""",
            "/api/v1/user-statistics/finished-books?period=2026" to """{"goalBooks":null,"books":[],"truncated":false,"months":[{"year":2025,"month":11,"count":2},{"year":2026,"month":9,"count":14},{"year":2026,"month":13,"count":1}]}""",
        )
        val stats = (BookOrbitStatsSource(BookOrbitStatsApi(client(routes))).reading(bookOrbit, 2026, false) as Outcome.Success).value
        assertThat(stats.finished).isEqualTo(23)
        assertThat(stats.finishedByMonth).containsExactly(MonthCount(2025, 11, 2), MonthCount(2026, 9, 14)).inOrder()
    }

    private val readingRoutes = mapOf(
        "/api/v1/user-statistics/reading-calendar?period=2026" to """{"days":[{"day":"2026-12-04","readingSeconds":3000,"listeningSeconds":600,"sessionsCount":2},{"day":"2026-12-03","readingSeconds":1200,"listeningSeconds":0,"sessionsCount":1}],"parts":[]}""",
        "/api/v1/user-statistics/reading-calendar?period=2025" to """{"days":[{"day":"2025-12-30","readingSeconds":600,"listeningSeconds":0,"sessionsCount":1}],"parts":[]}""",
        "/api/v1/user-statistics/reading-year?period=2026" to """{"availableYears":[2026,2025],"totalSeconds":4800,"previousTotalSeconds":0,"finishedCount":14,"goalBooks":20,"goalReachedOn":null,"currentStreak":2,"longestStreak":19,"longestStreakEnd":null,"daysRead":2,"daysElapsed":350}""",
        "/api/v1/user-statistics/reading-rhythm?period=last-12-months" to """{"cells":[{"dayOfWeek":0,"hour":21,"readingSeconds":2000,"listeningSeconds":1000,"sessionsCount":2},{"dayOfWeek":3,"hour":21,"readingSeconds":0,"listeningSeconds":0,"sessionsCount":0},{"dayOfWeek":3,"hour":7,"readingSeconds":100,"listeningSeconds":0,"sessionsCount":1}]}""",
        "/api/v1/user-statistics/where-you-stop?period=last-12-months" to """{"current":{"all":{"started":52,"reached25":41,"reached50":33,"reached75":27,"finished":23},"reading":{},"listening":{}},"previous":{"all":{"started":40,"reached25":30,"reached50":22,"reached75":18,"finished":15}}}""",
        "/api/v1/user-statistics/finished-books?period=last-12-months" to """{"books":[{"bookId":1,"title":"A","startedOn":"2026-01-01","endedOn":"2026-01-05","listened":false},{"bookId":2,"title":"B","startedOn":"2026-02-01","endedOn":"2026-02-21","listened":false},{"bookId":3,"title":"C","startedOn":null,"endedOn":"2026-03-01","listened":true}],"months":[]}""",
        "/api/v1/user-statistics/genre-hours?period=last-12-months" to """{"totalSeconds":66400,"genres":[{"name":"Fantasy","seconds":51000,"authors":[]},{"name":null,"seconds":100,"authors":[]},{"name":"History","seconds":15300,"authors":[]}]}""",
    )

    @Test
    fun `Me falls back to 3_13's My Reading routes`() = runBlocking<Unit> {
        val requests: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        val result = BookOrbitMeSource(BookOrbitStatsApi(client(readingRoutes, requests = requests))) { utc }.me(bookOrbit, today)
        val me = (result as MeResult.Ready).data
        assertThat(me.daySeconds[LocalDate(2026, 12, 4)]).isEqualTo(3600) // reading and listening
        assertThat(me.activeDays).hasSize(3) // last year's calendar too
        assertThat(me.secondsThisYear).isEqualTo(4800)
        assertThat(me.goal!!.goalBooks).isEqualTo(20)
        assertThat(me.goal!!.finished).isEqualTo(14)
        assertThat(me.currentStreak).isEqualTo(2)
        assertThat(me.longestStreak).isEqualTo(19)
        assertThat(me.rhythm!!.hourSeconds[21]).isEqualTo(3000)
        assertThat(me.rhythm!!.hourSeconds[7]).isEqualTo(100)
        assertThat(me.rhythm!!.favouriteWeekday).isEqualTo(6) // Sunday
        assertThat(me.funnel!!.current).isEqualTo(ProgressFunnel(52, 41, 33, 27, 23))
        assertThat(me.funnel!!.previous!!.finished).isEqualTo(15)
        assertThat(me.latency!!.buckets.first()).isEqualTo(LatencyBucket(0, 7, 1))
        assertThat(me.latency!!.typicalDays).isEqualTo(12.0)
        assertThat(me.genres.map { it.genre }).containsExactly("Fantasy", "History").inOrder()
        assertThat(requests).contains("/api/v1/user-statistics/daily-reading?days=730") // asked first
    }

    @Test
    fun `Me on 3_13 keeps its reading time when the extras are missing`() = runBlocking<Unit> {
        val routes = mapOf("/api/v1/user-statistics/reading-calendar?period=2026" to readingRoutes.getValue("/api/v1/user-statistics/reading-calendar?period=2026"))
        val me = (BookOrbitMeSource(BookOrbitStatsApi(client(routes))) { utc }.me(bookOrbit, today) as MeResult.Ready).data
        assertThat(me.secondsThisYear).isEqualTo(4800)
        assertThat(me.goal).isNull()
        assertThat(me.rhythm).isNull()
        assertThat(me.funnel).isNull()
        assertThat(me.latency).isNull()
    }

    @Test
    fun `Year in Review falls back to the year's own calendar and rhythm`() = runBlocking<Unit> {
        val requests: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        val routes = mapOf(
            "/api/v1/user-statistics/reading-calendar?period=2026" to """{"days":[{"day":"2026-02-01","readingSeconds":1200,"listeningSeconds":600},{"day":"2026-12-22","readingSeconds":60,"listeningSeconds":0}],"parts":[]}""",
            "/api/v1/user-statistics/reading-rhythm?period=2026" to """{"cells":[{"dayOfWeek":6,"hour":20,"readingSeconds":1800,"listeningSeconds":0,"sessionsCount":1}]}""",
            "/api/v1/books/query" to """{"items":[{"id":1,"title":"Dracula","readStatus":{"status":"read","finishedAt":"2026-10-31T21:00:00Z"},"files":[{"id":9,"format":"epub"}]}],"total":1,"page":0,"size":100}""",
        )
        val client = client(routes, requests = requests)
        val result = BookOrbitYearSource(BookOrbitStatsApi(client), BookOrbitBrowseApi(client)) { utc }
            .year(bookOrbit, 2026, LocalDate(2026, 12, 24), refresh = false)
        val data = (result as YearResult.Ready).data
        assertThat(data.daySeconds[LocalDate(2026, 2, 1)]).isEqualTo(1800)
        assertThat(data.activeDays).containsExactly(LocalDate(2026, 2, 1)) // still stops on 20 December
        assertThat(data.hours[20]).isEqualTo(1800)
        assertThat(data.weekdays[5]).isEqualTo(1800) // Saturday
        assertThat(data.sittingMinutes).isEmpty()
        assertThat(data.books.map { it.title }).containsExactly("Dracula")
        assertThat(requests.any { it.startsWith("/api/v1/user-statistics/daily-reading?days=") }).isTrue()
    }

    @Test
    fun `time to finish uses 3_12's buckets and skips books without a start`() {
        val finished = BookOrbitFinishedBooks(
            books = listOf(
                BookOrbitFinishedBook("2026-01-01", "2026-01-01"),
                BookOrbitFinishedBook("2026-01-01", "2026-01-31"),
                BookOrbitFinishedBook("2024-01-01", "2026-01-01"),
                BookOrbitFinishedBook(null, "2026-01-01"),
                BookOrbitFinishedBook("2026-02-01", "2026-01-01"), // finished before it started
            ),
        )
        val latency = finished.toLatency(utc)!!
        assertThat(latency.totalCompletions).isEqualTo(3)
        assertThat(latency.medianDays).isEqualTo(30.0)
        assertThat(latency.buckets.map { it.count }).containsExactly(1, 1, 0, 0, 0, 0, 1).inOrder()
        assertThat(latency.buckets.last().maxDays).isNull()
        assertThat(BookOrbitFinishedBooks().toLatency(utc)).isNull()
    }
}
