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
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.model.Highlight
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBook
import net.dexxicon.reader.core.serverapi.browse.GrimmoryFile
import net.dexxicon.reader.core.serverapi.browse.GrimmoryMetadata
import net.dexxicon.reader.core.serverapi.stats.BookOrbitDailyReading
import net.dexxicon.reader.core.serverapi.stats.BookOrbitHourStat
import net.dexxicon.reader.core.serverapi.stats.BookOrbitSessionPoint
import net.dexxicon.reader.core.serverapi.stats.BookOrbitStatsApi
import net.dexxicon.reader.core.serverapi.stats.BookOrbitWeekdayStat
import net.dexxicon.reader.core.serverapi.stats.GrimmoryBookTimeline
import net.dexxicon.reader.core.serverapi.stats.GrimmoryDayCount
import net.dexxicon.reader.core.serverapi.stats.GrimmoryHourStat
import net.dexxicon.reader.core.serverapi.stats.GrimmoryListeningDay
import net.dexxicon.reader.core.serverapi.stats.GrimmorySessionPoint
import net.dexxicon.reader.core.serverapi.stats.GrimmoryStatsApi
import net.dexxicon.reader.core.serverapi.stats.GrimmoryWeekdayStat
import org.junit.Test
import kotlin.random.Random

/** issue #506 — Year in Review's dates and numbers. */
class YearReviewTest {

    private val utc = TimeZone.UTC
    private val bookOrbit = Server(id = "bo", displayName = "BookOrbit", baseUrl = "https://bo.example.test", type = ServerType.BOOKORBIT)
    private val grimmory = Server(id = "gr", displayName = "Grimmory", baseUrl = "https://gr.example.test", type = ServerType.GRIMMORY)

    private fun day(month: Int, day: Int, year: Int = 2026) = LocalDate(year, month, day)

    private fun book(
        id: String,
        finished: LocalDate,
        authors: List<String> = emptyList(),
        genres: List<String> = emptyList(),
        audio: Boolean = false,
        pages: Int? = null,
        audioSeconds: Long? = null,
        series: String? = null,
        started: LocalDate? = null,
        seconds: Long? = null,
    ) = YearBook(
        serverId = "bo", id = id, title = "Book $id", authors = authors, genres = genres, audio = audio,
        pages = pages, audioSeconds = audioSeconds, series = series, startedOn = started, finishedOn = finished, seconds = seconds,
    )

    // ---- When it shows ------------------------------------------------------------------------

    @Test
    fun `the story opens on 20 December for that year`() {
        assertThat(YearInReview.storyYear(day(12, 19))).isNull()
        assertThat(YearInReview.storyYear(day(12, 20))).isEqualTo(2026)
        assertThat(YearInReview.storyYear(day(12, 31))).isEqualTo(2026)
    }

    @Test
    fun `from 1 to 20 January it covers the year just ended`() {
        assertThat(YearInReview.storyYear(day(1, 1, 2027))).isEqualTo(2026)
        assertThat(YearInReview.storyYear(day(1, 20, 2027))).isEqualTo(2026)
        assertThat(YearInReview.storyYear(day(1, 21, 2027))).isNull()
    }

    @Test
    fun `the rest of the year has no story`() {
        assertThat(YearInReview.storyYear(day(12, 4))).isNull()
        assertThat(YearInReview.storyYear(day(6, 20))).isNull()
        assertThat(YearInReview.storyYear(day(2, 1))).isNull()
    }

    // ---- Windows and clipping -----------------------------------------------------------------

    @Test
    fun `BookOrbit's year stops on 20 December and Grimmory's runs to the end`() {
        assertThat(YearWindow.bookOrbit(2026).end).isEqualTo(day(12, 20))
        assertThat(day(12, 21) in YearWindow.bookOrbit(2026)).isFalse()
        assertThat(day(12, 31) in YearWindow.calendar(2026)).isTrue()
        assertThat(day(1, 1, 2027) in YearWindow.calendar(2026)).isFalse()
    }

    @Test
    fun `BookOrbit looks back far enough to reach 1 January`() {
        assertThat(YearInReview.lookBackDays(day(1, 1), day(1, 1))).isEqualTo(1)
        assertThat(YearInReview.lookBackDays(day(12, 20), day(1, 1))).isEqualTo(354)
        // In January, the year just ended plus the new days.
        assertThat(YearInReview.lookBackDays(day(1, 10, 2027), day(1, 1))).isEqualTo(375)
    }

    @Test
    fun `days and timestamps are read as the day they fall on`() {
        assertThat(YearInReview.parseDay("2026-03-14", utc)).isEqualTo(day(3, 14))
        assertThat(YearInReview.parseDay("2026-03-14T23:30:00Z", utc)).isEqualTo(day(3, 14))
        assertThat(YearInReview.parseDay("2026-03-14T23:30:00Z", TimeZone.of("Asia/Tokyo"))).isEqualTo(day(3, 15))
        assertThat(YearInReview.parseDay("2026-03-14T09:30:00", utc)).isEqualTo(day(3, 14))
        assertThat(YearInReview.parseDay("soon", utc)).isNull()
        assertThat(YearInReview.parseDay(null, utc)).isNull()
    }

    @Test
    fun `BookOrbit's days after 20 December are clipped, and so are last year's`() {
        val data = bookOrbitYear(
            window = YearWindow.bookOrbit(2026),
            books = emptyList(),
            daily = listOf(
                BookOrbitDailyReading("2025-12-31", 600),
                BookOrbitDailyReading("2026-01-02", 1200),
                BookOrbitDailyReading("2026-01-03", 0),
                BookOrbitDailyReading("2026-09-10", 3600),
                BookOrbitDailyReading("2026-12-20", 60),
                BookOrbitDailyReading("2026-12-21", 9999),
            ),
            hours = listOf(BookOrbitHourStat(hour = 21, readingSeconds = 500), BookOrbitHourStat(hour = 30, readingSeconds = 1)),
            weekdays = listOf(BookOrbitWeekdayStat(0, 70), BookOrbitWeekdayStat(1, 10)),
            sessions = listOf(BookOrbitSessionPoint(durationMinutes = 30.0), BookOrbitSessionPoint(durationMinutes = 0.0)),
            series = 2 to 1,
            zone = utc,
        )
        assertThat(data.activeDays).containsExactly(day(1, 2), day(9, 10), day(12, 20))
        assertThat(data.months.map { it.total }).isEqualTo(listOf(1200L, 0, 0, 0, 0, 0, 0, 0, 3600, 0, 0, 60))
        assertThat(data.months.all { it.reading == 0L && it.listening == 0L }).isTrue()
        assertThat(data.hours[21]).isEqualTo(500)
        // Sunday (0) goes last, Monday (1) first.
        assertThat(data.weekdays).isEqualTo(listOf(10L, 0, 0, 0, 0, 0, 70))
        assertThat(data.sittingMinutes).containsExactly(30.0)
        assertThat(data.seriesStarted to data.seriesFinished).isEqualTo(2 to 1)
    }

    @Test
    fun `months add up a year's days only`() {
        val months = YearInReview.monthTotals(mapOf(day(2, 1) to 10L, day(2, 28) to 5L, day(2, 1, 2025) to 99L), 2026)
        assertThat(months[1]).isEqualTo(15)
        assertThat(months.sum()).isEqualTo(15)
    }

    @Test
    fun `the longest run counts days in a row`() {
        val days = setOf(day(1, 30), day(1, 31), day(2, 1), day(2, 3), day(2, 4))
        assertThat(YearInReview.longestRun(days)).isEqualTo(3)
        assertThat(YearInReview.longestRun(emptySet())).isEqualTo(0)
    }

    // ---- Grimmory -----------------------------------------------------------------------------

    private fun grimmoryBook(
        id: Long,
        status: String? = null,
        finished: String? = null,
        series: String? = null,
        extension: String = "epub",
        authors: List<String> = listOf("Mary Shelley"),
    ) = GrimmoryBook(
        id = id,
        readStatus = status,
        dateFinished = finished,
        metadata = GrimmoryMetadata(title = "G$id", authors = authors, seriesName = series, pageCount = 300, categories = listOf("Horror")),
        primaryFile = GrimmoryFile(id = id, extension = extension, bookType = if (extension == "m4b") "AUDIOBOOK" else "EPUB"),
    )

    @Test
    fun `Grimmory's year splits reading from listening and finds the year's finished books`() {
        val library = listOf(
            grimmoryBook(1, "READ", "2026-03-12T10:00:00Z", series = "Saga"),
            grimmoryBook(2, "READ", "2025-12-30T10:00:00Z", series = "Saga"),
            grimmoryBook(3, "READING", series = "Other"),
            grimmoryBook(4, "READ", null, extension = "m4b"),
            grimmoryBook(5, "READ", "2026-07-01T10:00:00Z", series = "Other"),
        )
        val data = grimmoryYear(
            server = grimmory,
            window = YearWindow.calendar(2026),
            library = library,
            timeline = listOf(
                GrimmoryBookTimeline(bookId = 1, firstSessionDate = "2026-03-01", lastSessionDate = "2026-03-12", totalSessions = 6, totalDurationSeconds = 36_000),
                GrimmoryBookTimeline(bookId = 4, firstSessionDate = "2026-05-01", lastSessionDate = "2026-05-20", totalSessions = 3, totalDurationSeconds = 7_200, readStatus = "READ"),
            ),
            readingDays = listOf(GrimmoryDayCount("2026-03-01", 1), GrimmoryDayCount("2026-03-02", 0)),
            readingMonths = listOf(
                listOf(GrimmoryHourStat(hourOfDay = 21, totalDurationSeconds = 3_600)),
                emptyList(),
                listOf(GrimmoryHourStat(hourOfDay = 22, totalDurationSeconds = 1_800), GrimmoryHourStat(hourOfDay = 8, totalDurationSeconds = 600)),
            ),
            listeningDays = listOf(GrimmoryListeningDay("2026-05-02", sessions = 1, durationMinutes = 90)),
            listeningHours = listOf(GrimmoryHourStat(hourOfDay = 8, totalDurationSeconds = 5_400)),
            weekdays = listOf(GrimmoryWeekdayStat(dayOfWeek = 1, totalDurationSeconds = 100), GrimmoryWeekdayStat(dayOfWeek = 2, totalDurationSeconds = 50)),
            sessions = listOf(GrimmorySessionPoint(durationMinutes = 150.0)),
            zone = utc,
        )
        assertThat(data.books.map { it.id }).containsExactly("1", "4", "5")
        val first = data.books.first { it.id == "1" }
        assertThat(first.startedOn).isEqualTo(day(3, 1))
        assertThat(first.seconds).isEqualTo(36_000)
        assertThat(first.pages).isEqualTo(300)
        // No finish date: the last session stands in.
        val audio = data.books.first { it.id == "4" }
        assertThat(audio.finishedOn).isEqualTo(day(5, 20))
        assertThat(audio.audio).isTrue()
        assertThat(audio.pages).isNull()
        assertThat(audio.coverUrl).endsWith("/audiobook-cover")
        assertThat(data.months[0]).isEqualTo(MonthTime(reading = 3_600))
        assertThat(data.months[2]).isEqualTo(MonthTime(reading = 2_400))
        assertThat(data.months[4]).isEqualTo(MonthTime(listening = 5_400))
        assertThat(data.hours[8]).isEqualTo(6_000)
        assertThat(data.activeDays).containsExactly(day(3, 1), day(5, 2))
        // Grimmory's Sunday is 1, Monday 2.
        assertThat(data.weekdays).isEqualTo(listOf(50L, 0, 0, 0, 0, 0, 100))
        // "Saga" has book 2 read too; "Other" still has book 3 unread.
        assertThat(data.seriesStarted to data.seriesFinished).isEqualTo(2 to 1)
    }

    @Test
    fun `a Grimmory account without the stats permission is told apart`() = runBlocking<Unit> {
        val client = HttpClient(MockEngine { respond("", HttpStatusCode.Forbidden) }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val api = GrimmoryStatsApi(client)
        val result = GrimmoryYearSource(api, GrimmoryStatsSource(api)) { utc }.year(grimmory, 2026, day(12, 22), refresh = false)
        assertThat(result).isEqualTo(YearResult.NoPermission)
    }

    @Test
    fun `BookOrbit's year asks back to 1 January and keeps the year's finished books`() = runBlocking<Unit> {
        val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val routes = mapOf(
            "/api/v1/user-statistics/daily-reading" to """[{"day":"2026-02-01","readingSeconds":1800},{"day":"2026-12-22","readingSeconds":60}]""",
            "/api/v1/user-statistics/peak-hours" to """{"items":[{"hour":20,"readingSeconds":1800,"byFormat":{"epub":1800}}]}""",
            "/api/v1/user-statistics/favorite-days" to """[{"dayOfWeek":6,"readingSeconds":1800}]""",
            "/api/v1/user-statistics/session-archetypes" to """[{"hour":20.5,"durationMinutes":45,"dayOfWeek":6}]""",
            "/api/v1/books/query" to """{"items":[
                {"id":1,"title":"Dracula","authors":["Bram Stoker"],"genres":["Horror"],"pageCount":400,"seriesName":"Vamp",
                 "readStatus":{"status":"read","startedAt":"2026-10-22T08:00:00Z","finishedAt":"2026-10-31T21:00:00Z"},"files":[{"id":9,"format":"epub"}]},
                {"id":2,"title":"Late","readStatus":{"status":"read","finishedAt":"2026-12-23T08:00:00Z"}},
                {"id":3,"title":"Old","readStatus":{"status":"read","finishedAt":"2025-11-01T08:00:00Z"}}
            ],"total":3,"page":0,"size":100}""",
        )
        val client = HttpClient(MockEngine { request ->
            requests += request.url.toString()
            val body = routes[request.url.encodedPath]
            if (body == null) respond("", HttpStatusCode.NotFound) else respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }) }
        }
        val result = BookOrbitYearSource(BookOrbitStatsApi(client), BookOrbitBrowseApi(client)) { utc }
            .year(bookOrbit, 2026, day(12, 24), refresh = false)
        val data = (result as YearResult.Ready).data
        assertThat(requests.first { "daily-reading" in it }).endsWith("daily-reading?days=358")
        assertThat(data.books.map { it.title }).containsExactly("Dracula")
        assertThat(data.books.single().startedOn).isEqualTo(day(10, 22))
        assertThat(data.activeDays).containsExactly(day(2, 1))
        assertThat(data.hours[20]).isEqualTo(1800)
        assertThat(data.weekdays[5]).isEqualTo(1800)
        assertThat(data.sittingMinutes).containsExactly(45.0)
        // The series query came back with Dracula itself, read.
        assertThat(data.seriesStarted to data.seriesFinished).isEqualTo(1 to 1)
    }

    // ---- The story ----------------------------------------------------------------------------

    @Test
    fun `servers add up into one story`() {
        val a = YearData(
            window = YearWindow.bookOrbit(2026),
            books = listOf(
                book("1", day(3, 1), authors = listOf("Jane Austen"), genres = listOf("Classics"), pages = 300),
                book("2", day(9, 5), authors = listOf("H. G. Wells"), genres = listOf("Science fiction", "Classics"), pages = 200, seconds = 7200),
            ),
            daySeconds = mapOf(day(3, 1) to 3600L, day(3, 2) to 1800L),
            activeDays = setOf(day(3, 1), day(3, 2)),
            months = List(12) { if (it == 2) MonthTime(unsplit = 5400) else MonthTime() },
            sittingMinutes = listOf(60.0, 130.0),
            seriesStarted = 1,
        )
        val b = YearData(
            window = YearWindow.calendar(2026),
            books = listOf(book("3", day(9, 20), authors = listOf("jane austen "), audio = true, audioSeconds = 36_000, genres = listOf("Classics"))),
            activeDays = setOf(day(3, 3), day(12, 28)),
            months = List(12) { if (it == 8) MonthTime(reading = 3600, listening = 7200) else MonthTime() },
            sittingMinutes = listOf(20.0),
            seriesStarted = 2,
            seriesFinished = 1,
        )
        val story = buildYearStory(2026, listOf("BookOrbit" to a, "Grimmory" to b), emptyList(), asOf = day(12, 28))
        assertThat(story.sources).containsExactly("BookOrbit", "Grimmory").inOrder()
        assertThat(story.finished).isEqualTo(3)
        assertThat(story.readCount to story.listenedCount).isEqualTo(2 to 1)
        assertThat(story.pages).isEqualTo(500)
        assertThat(story.narrationSeconds).isEqualTo(36_000)
        // 362 days to 28 December, three books.
        assertThat(story.everyDays).isEqualTo(121)
        assertThat(story.totalSeconds).isEqualTo(16_200)
        assertThat(story.listeningSeconds).isEqualTo(7_200)
        assertThat(story.bestMonth).isEqualTo(8)
        assertThat(story.monthFinished[8]).isEqualTo(2)
        assertThat(story.activeDays).hasSize(4)
        assertThat(story.longestRun).isEqualTo(3)
        assertThat(story.windowEnd).isEqualTo(day(12, 31))
        assertThat(story.authorCount).isEqualTo(2)
        assertThat(story.topAuthor).isEqualTo(AuthorYear("Jane Austen", 2, null))
        assertThat(story.genres).containsExactly(GenreShare("Classics", 75), GenreShare("Science fiction", 25)).inOrder()
        assertThat(story.topBook?.book?.id).isEqualTo("2")
        assertThat(story.averageSittingMinutes).isEqualTo(70)
        assertThat(story.longSittings).isEqualTo(1)
        assertThat(story.seriesStarted to story.seriesFinished).isEqualTo(3 to 1)
    }

    @Test
    fun `an empty year still makes a story`() {
        val story = buildYearStory(2026, emptyList(), emptyList(), asOf = day(12, 22))
        assertThat(story.finished).isEqualTo(0)
        assertThat(story.everyDays).isNull()
        assertThat(story.bestMonth).isNull()
        assertThat(story.peak).isNull()
        assertThat(story.topBook).isNull()
        assertThat(story.averageSittingMinutes).isNull()
        assertThat(story.windowEnd).isEqualTo(day(12, 20))
    }

    @Test
    fun `with no time at all the best month is the one with most books finished`() {
        assertThat(bestMonth(List(12) { MonthTime() }, List(12) { if (it == 4) 2 else if (it == 6) 2 else 0 })).isEqualTo(6)
    }

    @Test
    fun `the peak is the busiest four hours, wrapping past midnight`() {
        val hours = MutableList(24) { 0L }
        hours[22] = 10; hours[23] = 10; hours[0] = 10; hours[1] = 10; hours[12] = 20
        val peak = peakHours(hours)!!
        assertThat(peak.startHour).isEqualTo(22)
        assertThat(peak.share).isWithin(0.001).of(40.0 / 60.0)
        assertThat(peakHours(List(24) { 0L })).isNull()
    }

    @Test
    fun `top authors rank by books, then time`() {
        val books = listOf(
            book("1", day(1, 1), authors = listOf("A"), seconds = 100),
            book("2", day(1, 2), authors = listOf("B"), seconds = 900),
            book("3", day(1, 3), authors = listOf("A", "a")),
            book("4", day(1, 4), authors = listOf("C"), seconds = 50),
        )
        assertThat(topAuthors(books)).containsExactly(
            AuthorYear("A", 2, 100), AuthorYear("B", 1, 900), AuthorYear("C", 1, 50),
        ).inOrder()
    }

    @Test
    fun `genres past the top four become Other and the shares add up to 100`() {
        val books = listOf("A", "A", "B", "C", "D", "E", "F").mapIndexed { i, g -> book("$i", day(1, i + 1), genres = listOf(g)) }
        val shares = genreShares(books)
        assertThat(shares.map { it.name }).containsExactly("A", "B", "C", "D", "Other").inOrder()
        assertThat(shares.sumOf { it.percent }).isEqualTo(100)
        assertThat(shares.first().percent).isEqualTo(29)
        assertThat(wholePercents(listOf(1, 1, 1))).isEqualTo(listOf(34, 33, 33))
        assertThat(genreShares(listOf(book("x", day(1, 1))))).isEmpty()
    }

    @Test
    fun `the top book is the one with most time, else the quickest, else the last`() {
        val timed = listOf(book("1", day(2, 1), seconds = 10), book("2", day(3, 1), seconds = 50, started = day(2, 20)))
        assertThat(topBook(timed)).isEqualTo(TopBook(timed[1], 10))
        val dated = listOf(book("1", day(2, 10), started = day(2, 1)), book("2", day(3, 5), started = day(3, 1)))
        assertThat(topBook(dated)?.book?.id).isEqualTo("2")
        assertThat(topBook(dated)?.daysToFinish).isEqualTo(5)
        val bare = listOf(book("1", day(2, 1)), book("2", day(5, 1)))
        assertThat(topBook(bare)).isEqualTo(TopBook(bare[1], null))
        assertThat(topBook(emptyList())).isNull()
    }

    @Test
    fun `picking another highlight never repeats the one on show`() {
        assertThat(pickHighlight(0, null)).isNull()
        assertThat(pickHighlight(1, 0)).isEqualTo(0)
        val random = Random(7)
        repeat(50) {
            val current = it % 5
            val next = pickHighlight(5, current, random)!!
            assertThat(next).isNotEqualTo(current)
            assertThat(next).isIn(0..4)
        }
    }

    @Test
    fun `a series is finished when every book in it is`() {
        val year = listOf(book("1", day(1, 1), series = "Saga"), book("2", day(1, 2), series = "saga "), book("3", day(1, 3), series = "Other"))
        val members = listOf(SeriesBook("Saga", true), SeriesBook("Saga", true), SeriesBook("Other", true), SeriesBook("Other", false))
        assertThat(seriesTally(year, members)).isEqualTo(2 to 1)
        assertThat(seriesTally(year, emptyList())).isEqualTo(2 to 0)
    }

    @Test
    fun `highlights get their book's name and the day they were made`() {
        val h = Highlight(id = "h", serverId = "bo", bookId = "7", locatorJson = "{}", progression = 0.1, text = " Beware ", createdAt = 1_773_446_400_000)
        val blank = h.copy(id = "b", text = "  ")
        val list = yearHighlights(listOf(h, blank), mapOf("bo/7" to ("Frankenstein" to "Mary Shelley")), utc)
        assertThat(list).containsExactly(YearHighlight("Beware", "Frankenstein", "Mary Shelley", day(3, 14)))
    }
}
