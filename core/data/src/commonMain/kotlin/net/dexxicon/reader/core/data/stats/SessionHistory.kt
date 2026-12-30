package net.dexxicon.reader.core.data.stats

import io.ktor.client.plugins.ResponseException
import io.ktor.http.URLBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.BookReading
import net.dexxicon.reader.core.model.stats.ReadingSession
import net.dexxicon.reader.core.serverapi.sessions.BookOrbitBookSession
import net.dexxicon.reader.core.serverapi.sessions.BookOrbitSessionHistoryApi
import net.dexxicon.reader.core.serverapi.sessions.GrimmoryBookSession
import net.dexxicon.reader.core.serverapi.sessions.GrimmorySessionHistoryApi
import net.dexxicon.reader.core.serverapi.stats.BookOrbitStatsApi
import net.dexxicon.reader.core.serverapi.stats.BookOrbitTimelineSession
import net.dexxicon.reader.core.serverapi.stats.GrimmoryStatsApi
import kotlin.time.ExperimentalTime

/**
 * issue #535 — one server family's reading sessions, read back: every session of one book, and
 * the latest sessions across the user's books.
 */
interface SessionHistorySource {
    /** Every session of [bookId], newest first, with the book's totals. */
    suspend fun forBook(server: Server, bookId: String): BookReading

    /**
     * Sessions started on or after [since], newest first, from at most [maxBooks] of the books
     * read most recently.
     */
    suspend fun recent(server: Server, since: LocalDate, today: LocalDate, maxBooks: Int): List<ReadingSession>
}

/** Pages read before giving up on a book with an unusually long history. */
private const val MAX_PAGES = 20
private const val PAGE_SIZE = 100

/** Where a BookOrbit session was read, from its `source` (or a timeline's `bookSource`). */
fun bookOrbitSourceLabel(source: String?): String? = when (source?.trim()?.lowercase()) {
    null, "" -> null
    "web", "bookorbit" -> "Web reader"
    "manual" -> "Added by hand"
    "koreader" -> "KOReader"
    "kobo" -> "Kobo"
    "android" -> "Android app"
    "ios" -> "iOS app"
    "watchos" -> "Apple Watch"
    else -> source.trim().replaceFirstChar { it.uppercase() }
}

/** A BookOrbit session row as the app's own. Its start is its end less what it gained. */
fun BookOrbitBookSession.toSession(server: Server, bookId: String, title: String?): ReadingSession? {
    val started = parseInstantMillis(startedAt) ?: return null
    val end = endProgress?.coerceIn(0.0, 100.0)
    val delta = progressDelta
    return ReadingSession(
        serverId = server.id,
        bookId = bookId,
        title = title,
        coverUrl = server.resolve("/api/v1/books/${AudiobookHalf.serverBookId(bookId)}/cover"),
        startedAt = started,
        durationSeconds = durationSeconds.coerceAtLeast(0),
        startProgress = if (end != null && delta != null) (end - delta).coerceIn(0.0, 100.0) else null,
        endProgress = end,
        source = bookOrbitSourceLabel(source),
    )
}

/** A BookOrbit timeline row, for a book whose own list couldn't be read: no progress. */
fun BookOrbitTimelineSession.toSession(server: Server): ReadingSession? {
    val started = parseInstantMillis(startedAt) ?: return null
    return ReadingSession(
        serverId = server.id,
        bookId = bookId.toString(),
        title = bookTitle?.takeIf { it.isNotBlank() },
        coverUrl = server.resolve("/api/v1/books/$bookId/cover"),
        startedAt = started,
        durationSeconds = durationSeconds.coerceAtLeast(0),
        startProgress = null,
        endProgress = null,
        source = bookOrbitSourceLabel(bookSource),
    )
}

/** A Grimmory session row as the app's own. Grimmory doesn't record where it was read. */
fun GrimmoryBookSession.toSession(server: Server, fallbackBookId: String): ReadingSession? {
    val started = parseInstantMillis(startTime) ?: return null
    val id = bookId.takeIf { it > 0 }?.toString() ?: fallbackBookId
    val end = endProgress?.coerceIn(0.0, 100.0)
    val delta = progressDelta
    val start = startProgress?.coerceIn(0.0, 100.0)
        ?: if (end != null && delta != null) (end - delta).coerceIn(0.0, 100.0) else null
    return ReadingSession(
        serverId = server.id,
        bookId = id,
        title = bookTitle?.takeIf { it.isNotBlank() },
        coverUrl = server.resolve("/api/v1/media/book/$id/cover"),
        startedAt = started,
        durationSeconds = durationSeconds.coerceAtLeast(0),
        startProgress = start,
        endProgress = end,
        source = null,
    )
}

/** The ISO week-year and week [date] falls in (weeks start on Monday; week 1 holds a Thursday). */
fun isoWeek(date: LocalDate): Pair<Int, Int> {
    val thursday = date.plus(DatePeriod(days = DayOfWeek.THURSDAY.isoDayNumber - date.dayOfWeek.isoDayNumber))
    val week = (thursday.dayOfYear - 1) / 7 + 1
    return thursday.year to week
}

/** Every ISO week touching [from]–[to], newest first. */
fun isoWeeksBetween(from: LocalDate, to: LocalDate): List<Pair<Int, Int>> {
    val weeks = LinkedHashSet<Pair<Int, Int>>()
    var day = to
    while (day >= from) {
        weeks += isoWeek(day)
        day = day.minus(DatePeriod(days = 1))
    }
    return weeks.toList()
}

/**
 * BookOrbit: a book's sessions from `books/{id}/sessions`, which gathers every file of the book.
 * Recent sessions find their books in the weekly `session-timeline` (UTC weeks, so a day either
 * side is asked for too), then read each book's own list for progress and source.
 */
class BookOrbitSessionHistory(
    private val api: BookOrbitSessionHistoryApi,
    private val stats: BookOrbitStatsApi,
) : SessionHistorySource {

    override suspend fun forBook(server: Server, bookId: String): BookReading {
        val sessions = ArrayList<ReadingSession>()
        var totalSeconds = 0L
        var sittings = 0
        var firstAt: Long? = null
        for (page in 1..MAX_PAGES) {
            // issue #755 — a merged book's audiobook half is the same server book: one list for both.
            val response = api.bookSessions(page(server, AudiobookHalf.serverBookId(bookId), page, PAGE_SIZE, since = null))
            if (page == 1) {
                totalSeconds = response.stats.totalSeconds
                sittings = maxOf(response.stats.totalSessions, response.total)
                firstAt = parseInstantMillis(response.stats.firstSessionAt)
            }
            response.items.mapNotNullTo(sessions) { it.toSession(server, bookId, title = null) }
            if (response.items.size < PAGE_SIZE || sessions.size >= response.total) break
        }
        return bookReading(sessions, totalSeconds, sittings, firstAt)
    }

    override suspend fun recent(server: Server, since: LocalDate, today: LocalDate, maxBooks: Int): List<ReadingSession> = coroutineScope {
        val weeks = isoWeeksBetween(since.minus(DatePeriod(days = 1)), today.plus(DatePeriod(days = 1)))
        val timeline = weeks.map { (year, week) ->
            async {
                val url = URLBuilder(server.resolve("/api/v1/user-statistics/session-timeline")).apply {
                    parameters.append("year", year.toString())
                    parameters.append("week", week.toString())
                }.buildString()
                stats.sessionTimeline(url)
            }
        }.awaitAll().flatten()
            .mapNotNull { row -> parseInstantMillis(row.startedAt)?.let { row to it } }
            .sortedByDescending { it.second }
            .map { it.first }
        val titles = timeline.associate { it.bookId to it.bookTitle }
        val books = timeline.map { it.bookId }.distinct().take(maxBooks)
        books.map { bookId ->
            async {
                val title = titles[bookId]?.takeIf { it.isNotBlank() }
                try {
                    api.bookSessions(page(server, bookId.toString(), 1, PAGE_SIZE, since)).items
                        .mapNotNull { it.toSession(server, bookId.toString(), title) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The timeline still says when and how long, just not how far.
                    timeline.filter { it.bookId == bookId }.mapNotNull { it.toSession(server) }
                }
            }
        }.awaitAll().flatten().sortedByDescending { it.startedAt }
    }

    private fun page(server: Server, bookId: String, page: Int, size: Int, since: LocalDate?) =
        URLBuilder(server.resolve("/api/v1/books/$bookId/sessions")).apply {
            parameters.append("page", page.toString())
            parameters.append("pageSize", size.toString())
            since?.let { parameters.append("dateFrom", it.toString()) }
        }.buildString()
}

/**
 * Grimmory: a book's sessions from `reading-sessions/book/{id}`. Recent sessions find their books
 * in `user-stats/reading/book-timeline` (by each book's last session day), so they need the
 * stats permission; a book's own list doesn't.
 */
class GrimmorySessionHistory(
    private val api: GrimmorySessionHistoryApi,
    private val stats: GrimmoryStatsApi,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : SessionHistorySource {

    override suspend fun forBook(server: Server, bookId: String): BookReading {
        val sessions = ArrayList<ReadingSession>()
        var total = 0L
        for (page in 0 until MAX_PAGES) {
            val response = api.bookSessions(page(server, bookId, page))
            if (page == 0) total = response.total
            response.items.mapNotNullTo(sessions) { it.toSession(server, bookId) }
            if (response.last || response.items.size < PAGE_SIZE) break
        }
        return bookReading(
            sessions = sessions,
            totalSeconds = sessions.sumOf { it.durationSeconds },
            sittings = maxOf(total.toInt(), sessions.size),
            firstAt = null,
        )
    }

    @OptIn(ExperimentalTime::class)
    override suspend fun recent(server: Server, since: LocalDate, today: LocalDate, maxBooks: Int): List<ReadingSession> = coroutineScope {
        val tz = zone()
        val years = (since.year..today.year).toList()
        val books = years.map { year ->
            async {
                val url = URLBuilder(server.resolve("/api/v1/user-stats/reading/book-timeline")).apply {
                    parameters.append("year", year.toString())
                }.buildString()
                stats.bookTimeline(url)
            }
        }.awaitAll().flatten()
            .mapNotNull { b -> YearInReview.parseDay(b.lastSessionDate, tz)?.takeIf { it >= since }?.let { b to it } }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinctBy { it.bookId }
            .take(maxBooks)
        val from = since.atStartOfDayIn(tz).toEpochMilliseconds()
        books.map { book ->
            async {
                try {
                    api.bookSessions(page(server, book.bookId.toString(), 0)).items
                        .mapNotNull { it.toSession(server, book.bookId.toString()) }
                        .map { if (it.title == null) it.copy(title = book.title) else it }
                        .filter { it.startedAt >= from }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
            }
        }.awaitAll().flatten().sortedByDescending { it.startedAt }
    }

    private fun page(server: Server, bookId: String, page: Int) =
        URLBuilder(server.resolve("/api/v1/reading-sessions/book/${FormatCopy.wholeId(bookId)}")).apply {
            parameters.append("page", page.toString())
            parameters.append("size", PAGE_SIZE.toString())
        }.buildString()
}

/** A book's sessions with its totals; the start is the earliest session's where not given. */
internal fun bookReading(sessions: List<ReadingSession>, totalSeconds: Long, sittings: Int, firstAt: Long?): BookReading {
    val sorted = sessions.sortedByDescending { it.startedAt }
    return BookReading(
        totalSeconds = maxOf(totalSeconds, 0L).takeIf { it > 0 } ?: sorted.sumOf { it.durationSeconds },
        sittings = maxOf(sittings, sorted.size),
        startedAt = firstAt ?: sorted.lastOrNull()?.startedAt,
        sessions = sorted,
    )
}

/** issue #535 — what came back for the sessions of the last few weeks. */
data class SessionsEverywhere(
    /** Each server family's sessions, newest first. */
    val byType: List<Pair<ServerType, List<ReadingSession>>>,
    /** Servers where the account may not see its reading stats. */
    val noPermission: List<Server>,
    /** Servers that couldn't be asked this time. */
    val failed: List<Server>,
) {
    val sessions: List<ReadingSession> get() = byType.flatMap { it.second }.sortedByDescending { it.startedAt }
}

/**
 * issue #535 — reading sessions read back from BookOrbit and Grimmory: a book's for its "Your
 * reading" section and Sessions screen, and the latest ones for Stats › Me. A book's list is kept
 * until [forBook] is asked to refresh, so the details and the Sessions screen share one download.
 */
class ReadingSessionsRepository(
    private val servers: Flow<List<Server>>,
    private val bookOrbit: SessionHistorySource,
    private val grimmory: SessionHistorySource,
    private val io: CoroutineDispatcher,
) {
    private val lock = Mutex()
    private val books = HashMap<String, BookReading>()

    private fun sourceFor(type: ServerType): SessionHistorySource? = when (type) {
        ServerType.BOOKORBIT -> bookOrbit
        ServerType.GRIMMORY -> grimmory
        else -> null
    }

    /**
     * [bookId]'s sessions on [serverId]; null for a server family without a sessions API, or
     * when the server couldn't be asked.
     */
    suspend fun forBook(serverId: String, bookId: String, refresh: Boolean = false): BookReading? = withContext(io) {
        val key = "$serverId/$bookId"
        if (!refresh) lock.withLock { books[key] }?.let { return@withContext it }
        val server = servers.first().firstOrNull { it.id == serverId } ?: return@withContext null
        val source = sourceFor(server.type) ?: return@withContext null
        val reading = try {
            source.forBook(server, bookId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext null
        }
        lock.withLock { books[key] = reading }
        reading
    }

    /** Sessions since [since] on every BookOrbit and Grimmory server, from up to [maxBooks] books each. */
    suspend fun since(since: LocalDate, today: LocalDate, maxBooks: Int): SessionsEverywhere = withContext(io) {
        val withSessions = servers.first().filter { hasSessions(it.type) }
        val results = coroutineScope {
            withSessions.map { server ->
                async {
                    server to try {
                        Result.success(sourceFor(server.type)!!.recent(server, since, today, maxBooks))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
            }.awaitAll()
        }
        SessionsEverywhere(
            byType = results.mapNotNull { (server, r) -> r.getOrNull()?.let { server.type to it } },
            noPermission = results.filter { (_, r) -> (r.exceptionOrNull() as? ResponseException)?.response?.status?.value == 403 }.map { it.first },
            failed = results.filter { (_, r) ->
                r.isFailure && (r.exceptionOrNull() as? ResponseException)?.response?.status?.value != 403
            }.map { it.first },
        )
    }

    companion object {
        fun hasSessions(type: ServerType): Boolean = type == ServerType.BOOKORBIT || type == ServerType.GRIMMORY
    }
}
