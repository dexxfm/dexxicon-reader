package net.dexxicon.reader.core.data.stats

import io.ktor.client.plugins.ResponseException
import io.ktor.http.URLBuilder
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.stats.LibraryStats
import net.dexxicon.reader.core.model.stats.MonthCount
import net.dexxicon.reader.core.model.stats.NameCount
import net.dexxicon.reader.core.model.stats.ReadingStats
import net.dexxicon.reader.core.model.stats.YearCount
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBook
import net.dexxicon.reader.core.serverapi.stats.BookOrbitStatsApi
import net.dexxicon.reader.core.serverapi.stats.GrimmoryStatsApi
import net.dexxicon.reader.core.serverapi.stats.RawMonthCount
import net.dexxicon.reader.core.serverapi.stats.monthCounts

/** issue #455 — one server family's statistics. */
interface StatsSource {
    suspend fun library(server: Server, refresh: Boolean): Outcome<LibraryStats>

    /** [year] is the one whose finished-per-month counts are wanted, where the server asks. */
    suspend fun reading(server: Server, year: Int, refresh: Boolean): Outcome<ReadingStats>
}

/** BookOrbit works its statistics out itself, so every number is one small request away. */
class BookOrbitStatsSource(private val api: BookOrbitStatsApi) : StatsSource {

    override suspend fun library(server: Server, refresh: Boolean): Outcome<LibraryStats> = statsCall {
        oldOrNew(old = { oldLibrary(server) }, new = { newLibrary(server) })
    }

    /** Up to BookOrbit 3.12: the routes 3.13.0 removed. */
    private suspend fun oldLibrary(server: Server): LibraryStats =
        coroutineScope {
            fun path(name: String) = server.resolve("/api/v1/statistics/$name")
            // issue #841 — the summary alone decides old or new server. The other four run alongside it,
            // but their failures are held until the summary has answered: otherwise a 404 from one of
            // them could land first and turn the summary's own server error into "a newer server".
            val formats = async { runCatching { api.formats(path("format-distribution")) } }
            val authors = async { runCatching { api.topAuthors(path("top-authors")) } }
            val genres = async { runCatching { api.genres(path("genre-distribution")) } }
            val years = async { runCatching { api.publicationYears(path("publication-year-timeline")) } }
            val s = api.summary(path("summary"))
            LibraryStats(
                books = s.totalBooks,
                authors = s.totalAuthors,
                series = s.totalSeries,
                publishers = s.totalPublishers,
                languages = s.totalLanguages,
                storageBytes = s.totalStorageBytes,
                formats = formats.await().getOrThrow().items.filter { it.format.isNotBlank() }
                    .map { NameCount(it.format.lowercase(), it.count) }
                    .sortedByDescending { it.count },
                topAuthors = authors.await().getOrThrow().items.map { NameCount(it.name, it.count) },
                genres = genres.await().getOrThrow().items.map { NameCount(it.genre, it.count) },
                publicationYears = years.await().getOrThrow().items.map { YearCount(it.year, it.count) }.sortedBy { it.year },
            )
        }

    /** issue #782 — BookOrbit 3.13.0's Library Stats cards. */
    private suspend fun newLibrary(server: Server): LibraryStats =
        coroutineScope {
            fun path(name: String) = server.resolve("/api/v1/statistics/$name")
            val overview = async { api.libraryOverview(path("library-overview")) }
            val languages = async { api.libraryLanguages(path("library-languages")) }
            val formats = async { api.libraryFormats(path("library-formats")) }
            val authors = async { api.libraryAuthors(path("library-authors")) }
            val genres = async { api.libraryGenres(path("library-genres")) }
            val years = async { api.libraryPublished(path("library-published")) }
            val o = overview.await()
            LibraryStats(
                books = o.books,
                authors = o.authors,
                series = o.series,
                publishers = o.publishers,
                languages = languages.await().languageTotal,
                storageBytes = o.storageBytes,
                formats = formats.await().formats.filter { it.format.isNotBlank() }
                    .map { NameCount(it.format.lowercase(), it.books) }
                    .sortedByDescending { it.count },
                topAuthors = authors.await().authors.map { NameCount(it.name, it.books) },
                genres = genres.await().genres.map { NameCount(it.name, it.books) },
                publicationYears = years.await().years.map { YearCount(it.year, it.books) }.sortedBy { it.year },
            )
        }

    override suspend fun reading(server: Server, year: Int, refresh: Boolean): Outcome<ReadingStats> = statsCall {
        coroutineScope {
            fun path(name: String) = server.resolve("/api/v1/user-statistics/$name")
            val summary = async { api.readingSummary(path("summary")) }
            // The chart is extra: a server without it still has the summary to show.
            val timeline = async {
                runCatching { monthCounts(api.completionTimeline(path("completion-timeline"))) }.getOrNull()
                    // issue #782 — 3.13.0 has the months on its finished-books card instead.
                    ?: runCatching {
                        api.finishedBooks(server.readingStatsUrl("finished-books", year.toString())).months
                            .filter { it.month in 1..12 }
                            .map { RawMonthCount(it.year, it.month, it.count) }
                    }.getOrNull()
            }
            val s = summary.await()
            ReadingStats(
                started = s.startedBooks,
                inProgress = s.inProgressBooks,
                finished = s.completedBooks,
                averageProgress = s.meanProgressPercent?.takeIf { s.startedBooks > 0 },
                finishedByMonth = timeline.await().orEmpty()
                    .map { MonthCount(it.year, it.month, it.count) },
            )
        }
    }
}

/**
 * Grimmory has no library-stats endpoint, so both tabs are worked out from its full book list
 * (about 2.7 KB a book). That list is kept per server until [refresh] asks for it again, so
 * switching tabs or servers doesn't download it twice.
 */
class GrimmoryStatsSource(private val api: GrimmoryStatsApi) : StatsSource {
    private val lock = Mutex()
    private val books = HashMap<String, List<GrimmoryBook>>()

    internal suspend fun books(server: Server, refresh: Boolean): List<GrimmoryBook> = lock.withLock {
        if (!refresh) books[server.id]?.let { return it }
        val url = URLBuilder(server.resolve("/api/v1/books")).apply {
            parameters.append("stripForListView", "false")
        }.buildString()
        api.allBooks(url).also { books[server.id] = it }
    }

    override suspend fun library(server: Server, refresh: Boolean): Outcome<LibraryStats> = statsCall {
        tallyGrimmoryLibrary(books(server, refresh))
    }

    override suspend fun reading(server: Server, year: Int, refresh: Boolean): Outcome<ReadingStats> = statsCall {
        val tally = tallyGrimmoryReading(books(server, refresh))
        val url = URLBuilder(server.resolve("/api/v1/user-stats/reading/completion-timeline")).apply {
            parameters.append("year", year.toString())
        }.buildString()
        val months = runCatching { monthCounts(api.completionTimeline(url)) }.getOrNull().orEmpty()
        tally.copy(finishedByMonth = months.map { MonthCount(it.year, it.month, it.count) })
    }
}

internal suspend inline fun <T> statsCall(block: () -> T): Outcome<T> = try {
    Outcome.Success(block())
} catch (e: ResponseException) {
    when (val status = e.response.status.value) {
        401, 403 -> Outcome.Failure(DexxiconError.Unauthorized("Session expired — reopen the server"))
        404 -> Outcome.Failure(DexxiconError.Unsupported("This server version has no statistics"))
        else -> Outcome.Failure(DexxiconError.Network("Server returned HTTP $status"))
    }
} catch (e: IOException) {
    Outcome.Failure(DexxiconError.Network(e.message ?: "Network error", cause = e))
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    Outcome.Failure(DexxiconError.Unknown(e.message, e))
}
