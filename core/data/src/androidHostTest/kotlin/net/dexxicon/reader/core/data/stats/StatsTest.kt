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
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.FormatGroup
import net.dexxicon.reader.core.model.stats.MonthCount
import net.dexxicon.reader.core.model.stats.NameCount
import net.dexxicon.reader.core.model.stats.ReadingStats
import net.dexxicon.reader.core.model.stats.groupFormats
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBook
import net.dexxicon.reader.core.serverapi.browse.GrimmoryFile
import net.dexxicon.reader.core.serverapi.browse.GrimmoryMetadata
import net.dexxicon.reader.core.serverapi.progress.GrimmoryEpubProgress
import net.dexxicon.reader.core.serverapi.stats.BookOrbitStatsApi
import net.dexxicon.reader.core.serverapi.stats.GrimmoryStatsApi
import net.dexxicon.reader.core.serverapi.stats.monthCounts
import org.junit.Test
import java.util.Collections

/** issue #455 — the Stats screen's numbers. */
class StatsTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }

    private fun client(routes: Map<String, String>, requests: MutableList<String> = Collections.synchronizedList(mutableListOf())) =
        HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            requests += request.url.toString()
            val body = routes[path]
            if (body == null) {
                respond("", HttpStatusCode.NotFound)
            } else {
                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }) {
            expectSuccess = true // as the app's own client does
            install(ContentNegotiation) { json(json) }
        }

    private val bookOrbit = Server("bo", "Home library", "https://bookorbit.example.test", ServerType.BOOKORBIT)
    private val grimmory = Server("gr", "Grimmory", "https://grimmory.example.test/", ServerType.GRIMMORY)

    // Responses as BookOrbit 3.11.0 sent them, trimmed.
    private val bookOrbitRoutes = mapOf(
        "/api/v1/statistics/summary" to """{"totalBooks":342,"totalAuthors":115,"totalSeries":60,"totalPublishers":92,"totalStorageBytes":68767522195,"totalGenres":303,"totalLanguages":5,"publicationYearMin":1985,"publicationYearMax":2026,"booksAddedThisYear":342}""",
        "/api/v1/statistics/format-distribution" to """{"items":[{"format":"epub","count":129},{"format":"cbz","count":65},{"format":"m4b","count":54},{"format":"cbr","count":53},{"format":"pdf","count":20}],"unknownCount":0}""",
        "/api/v1/statistics/top-authors" to """{"items":[{"id":90,"name":"Hiroya Oku","count":21},{"id":26,"name":"Loren L. Coleman","count":16}],"unknownCount":0}""",
        "/api/v1/statistics/genre-distribution" to """{"items":[{"id":6,"genre":"Science Fiction","count":147},{"id":7,"genre":"Fiction","count":88}],"unknownCount":89}""",
        "/api/v1/statistics/publication-year-timeline" to """{"items":[{"year":2011,"count":23,"topTitles":["A"]},{"year":1985,"count":1,"topTitles":["B"]},{"year":2026,"count":1,"topTitles":[]}],"unknownCount":26}""",
        "/api/v1/user-statistics/summary" to """{"trackedBooks":56,"startedBooks":52,"inProgressBooks":29,"completedBooks":23,"meanProgressPercent":42.92}""",
        "/api/v1/user-statistics/completion-timeline" to """{"items":[{"year":2026,"month":9,"count":14}],"unknownCount":0}""",
    )

    @Test
    fun `BookOrbit library stats come from its statistics endpoints`() = runBlocking<Unit> {
        val source = BookOrbitStatsSource(BookOrbitStatsApi(client(bookOrbitRoutes)))
        val stats = (source.library(bookOrbit, refresh = false) as Outcome.Success).value
        assertThat(stats.books).isEqualTo(342)
        assertThat(stats.authors).isEqualTo(115)
        assertThat(stats.storageBytes).isEqualTo(68767522195)
        assertThat(stats.topAuthors.first()).isEqualTo(NameCount("Hiroya Oku", 21))
        assertThat(stats.genres.map { it.name }).containsExactly("Science Fiction", "Fiction").inOrder()
        assertThat(stats.publicationYears.map { it.year }).containsExactly(1985, 2011, 2026).inOrder()
        assertThat(stats.peakYear?.year).isEqualTo(2011)
        val groups = stats.formatGroups
        assertThat(groups.map { it.group }).containsExactly(FormatGroup.EBOOKS, FormatGroup.COMICS, FormatGroup.AUDIOBOOKS).inOrder()
        assertThat(groups.first().count).isEqualTo(149)
    }

    @Test
    fun `BookOrbit reading stats come from the user statistics endpoints`() = runBlocking<Unit> {
        val source = BookOrbitStatsSource(BookOrbitStatsApi(client(bookOrbitRoutes)))
        val stats = (source.reading(bookOrbit, 2026, refresh = false) as Outcome.Success).value
        assertThat(stats.started).isEqualTo(52)
        assertThat(stats.inProgress).isEqualTo(29)
        assertThat(stats.finished).isEqualTo(23)
        assertThat(stats.averageProgress).isWithin(0.001).of(42.92)
        assertThat(stats.finishedByMonth).containsExactly(MonthCount(2026, 9, 14))
    }

    @Test
    fun `a BookOrbit server without the timeline still shows its reading summary`() = runBlocking<Unit> {
        val routes = bookOrbitRoutes - "/api/v1/user-statistics/completion-timeline"
        val source = BookOrbitStatsSource(BookOrbitStatsApi(client(routes)))
        val stats = (source.reading(bookOrbit, 2026, refresh = false) as Outcome.Success).value
        assertThat(stats.finished).isEqualTo(23)
        assertThat(stats.finishedByMonth).isEmpty()
    }

    @Test
    fun `a BookOrbit server without statistics says so rather than failing as unreachable`() = runBlocking<Unit> {
        val source = BookOrbitStatsSource(BookOrbitStatsApi(client(emptyMap())))
        val outcome = source.library(bookOrbit, refresh = false)
        assertThat((outcome as Outcome.Failure).error).isInstanceOf(DexxiconError.Unsupported::class.java)
    }

    private fun book(
        id: Long,
        authors: List<String> = emptyList(),
        series: String? = null,
        publisher: String? = null,
        language: String? = null,
        published: String? = null,
        categories: List<String> = emptyList(),
        extension: String? = "epub",
        sizeKb: Long? = null,
        status: String? = null,
        percent: Double? = null,
    ) = GrimmoryBook(
        id = id,
        readStatus = status,
        metadata = GrimmoryMetadata(
            authors = authors,
            seriesName = series,
            publisher = publisher,
            language = language,
            publishedDate = published,
            categories = categories,
        ),
        primaryFile = GrimmoryFile(id = id, extension = extension, fileSizeKb = sizeKb),
        epubProgress = percent?.let { GrimmoryEpubProgress(percentage = it) },
    )

    @Test
    fun `Grimmory library stats are added up from its books`() {
        val books = listOf(
            book(1, authors = listOf("Isaac Asimov"), series = "Foundation", publisher = "Gnome", language = "en", published = "1951-05-01", categories = listOf("Science Fiction"), sizeKb = 1000),
            book(2, authors = listOf("isaac asimov ", "Robert Silverberg"), series = "foundation", published = "1951", categories = listOf("science fiction", "Fiction"), extension = "PDF", sizeKb = 500),
            book(3, authors = listOf("John Scalzi"), publisher = "Tor", language = "en", published = "2005-01-01T00:00:00Z", extension = "m4b"),
            book(4, extension = "cbz", published = "unknown"),
        )
        val stats = tallyGrimmoryLibrary(books)
        assertThat(stats.books).isEqualTo(4)
        assertThat(stats.authors).isEqualTo(3)
        assertThat(stats.series).isEqualTo(1)
        assertThat(stats.publishers).isEqualTo(2)
        assertThat(stats.languages).isEqualTo(1)
        assertThat(stats.storageBytes).isEqualTo(1500L * 1024)
        assertThat(stats.topAuthors.first()).isEqualTo(NameCount("Isaac Asimov", 2))
        assertThat(stats.genres.first()).isEqualTo(NameCount("Science Fiction", 2))
        assertThat(stats.formats.map { it.name }).containsExactly("epub", "pdf", "m4b", "cbz")
        assertThat(stats.publicationYears.map { it.year to it.count }).containsExactly(1951 to 2, 2005 to 1).inOrder()
    }

    @Test
    fun `an author listed twice on one book counts once`() {
        val stats = tallyGrimmoryLibrary(listOf(book(1, authors = listOf("Ann Leckie", "ann leckie"))))
        assertThat(stats.topAuthors).containsExactly(NameCount("Ann Leckie", 1))
    }

    @Test
    fun `a Grimmory library without file sizes has no storage figure`() {
        assertThat(tallyGrimmoryLibrary(listOf(book(1))).storageBytes).isNull()
    }

    @Test
    fun `Grimmory reading counts read status and progress alike`() {
        val stats = tallyGrimmoryReading(
            listOf(
                book(1, status = "READ"),
                book(2, percent = 100.0),
                book(3, status = "READING", percent = 40.0),
                book(4, percent = 20.0),
                book(5, status = "PAUSED"),
                book(6, status = "UNREAD"),
                book(7),
            ),
        )
        assertThat(stats.finished).isEqualTo(2)
        assertThat(stats.inProgress).isEqualTo(3)
        assertThat(stats.started).isEqualTo(5)
        // (100 + 100 + 40 + 20 + 0) / 5
        assertThat(stats.averageProgress).isWithin(0.001).of(52.0)
    }

    @Test
    fun `nothing started has no average`() {
        assertThat(tallyGrimmoryReading(listOf(book(1))).averageProgress).isNull()
    }

    @Test
    fun `Grimmory's book list is downloaded once until a refresh`() = runBlocking<Unit> {
        val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val routes = mapOf(
            "/api/v1/books" to """[{"id":1,"readStatus":"READ","metadata":{"authors":["A"]},"primaryFile":{"id":1,"extension":"epub"}}]""",
            "/api/v1/user-stats/reading/completion-timeline" to """[{"year":2026,"month":3,"finishedBooks":1}]""",
        )
        val source = GrimmoryStatsSource(GrimmoryStatsApi(client(routes, requests)))
        source.library(grimmory, refresh = false)
        val reading = (source.reading(grimmory, 2026, refresh = false) as Outcome.Success).value
        assertThat(requests.count { "/api/v1/books?" in it }).isEqualTo(1)
        assertThat(requests.first()).isEqualTo("https://grimmory.example.test/api/v1/books?stripForListView=false")
        assertThat(requests.last()).endsWith("completion-timeline?year=2026")
        assertThat(reading.finished).isEqualTo(1)
        assertThat(reading.finishedByMonth).containsExactly(MonthCount(2026, 3, 1))
        source.library(grimmory, refresh = true)
        assertThat(requests.count { "/api/v1/books?" in it }).isEqualTo(2)
    }

    @Test
    fun `month counts are read from either server's shape and bad entries skipped`() {
        val wrapped = json.parseToJsonElement("""{"items":[{"year":2026,"month":9,"count":14}]}""")
        val bare = json.parseToJsonElement(
            """[{"year":2026,"month":1,"completedBooks":2},{"year":2026,"month":13,"count":1},{"month":2,"count":1},{"year":2026,"month":4}]""",
        )
        assertThat(monthCounts(wrapped).map { Triple(it.year, it.month, it.count) }).containsExactly(Triple(2026, 9, 14))
        assertThat(monthCounts(bare).map { Triple(it.year, it.month, it.count) }).containsExactly(Triple(2026, 1, 2))
    }

    @Test
    fun `reading on several servers adds up with a weighted average`() {
        val a = ReadingStats(50, 30, 20, 40.0, listOf(MonthCount(2026, 9, 10), MonthCount(2026, 10, 1)))
        val b = ReadingStats(10, 5, 5, 100.0, listOf(MonthCount(2026, 9, 4), MonthCount(2025, 12, 2)))
        val both = ReadingStats.combine(listOf(a, b))
        assertThat(both.started).isEqualTo(60)
        assertThat(both.inProgress).isEqualTo(35)
        assertThat(both.finished).isEqualTo(25)
        assertThat(both.averageProgress).isWithin(0.001).of(50.0)
        assertThat(both.finishedByMonth).containsExactly(
            MonthCount(2025, 12, 2), MonthCount(2026, 9, 14), MonthCount(2026, 10, 1),
        ).inOrder()
        assertThat(both.finishedIn(2026)).isEqualTo(15)
        assertThat(both.bestMonth).isEqualTo(MonthCount(2026, 9, 14))
    }

    @Test
    fun `combining nothing is empty`() {
        assertThat(ReadingStats.combine(emptyList())).isEqualTo(ReadingStats.EMPTY)
    }

    @Test
    fun `formats group into ebooks, comics and audiobooks`() {
        val groups = groupFormats(
            listOf(NameCount("cbz", 65), NameCount("epub", 129), NameCount("m4b", 54), NameCount("cbr", 53), NameCount("mp3", 6), NameCount("xyz", 1)),
        )
        assertThat(groups.map { it.group to it.count }).containsExactly(
            FormatGroup.EBOOKS to 129, FormatGroup.COMICS to 118, FormatGroup.AUDIOBOOKS to 60, FormatGroup.OTHER to 1,
        ).inOrder()
        assertThat(groups[1].formats.map { it.name }).containsExactly("cbz", "cbr").inOrder()
    }

    @Test
    fun `a year is read from the usual date shapes`() {
        assertThat(yearOf("2011-05-03")).isEqualTo(2011)
        assertThat(yearOf("2011")).isEqualTo(2011)
        assertThat(yearOf(" 1999-01-01T00:00:00Z")).isEqualTo(1999)
        assertThat(yearOf("May 2011")).isNull()
        assertThat(yearOf("20110503")).isNull()
        assertThat(yearOf(null)).isNull()
    }
}
