package net.dexxicon.reader.core.serverapi.stats

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBook

/**
 * issue #455 — BookOrbit's own statistics, one small JSON endpoint per chart (checked against
 * BookOrbit 3.11.0). Library-wide under `/api/v1/statistics/`, the signed-in user's under
 * `/api/v1/user-statistics/`.
 */
class BookOrbitStatsApi(private val client: HttpClient) {
    suspend fun summary(url: String): BookOrbitStatsSummary = client.get(url).body()
    suspend fun formats(url: String): BookOrbitItems<BookOrbitFormatCount> = client.get(url).body()
    suspend fun topAuthors(url: String): BookOrbitItems<BookOrbitAuthorCount> = client.get(url).body()
    suspend fun genres(url: String): BookOrbitItems<BookOrbitGenreCount> = client.get(url).body()
    suspend fun publicationYears(url: String): BookOrbitItems<BookOrbitYearCount> = client.get(url).body()
    suspend fun readingSummary(url: String): BookOrbitReadingSummary = client.get(url).body()
    suspend fun completionTimeline(url: String): JsonElement = client.get(url).body()

    // issue #506 — Year in Review. Each takes `?days=`, a look-back ending today.
    suspend fun dailyReading(url: String): List<BookOrbitDailyReading> = lenientList(client.get(url).body())
    suspend fun peakHours(url: String): List<BookOrbitHourStat> = lenientList(client.get(url).body())
    suspend fun favoriteDays(url: String): List<BookOrbitWeekdayStat> = lenientList(client.get(url).body())
    suspend fun sessionArchetypes(url: String): List<BookOrbitSessionPoint> = lenientList(client.get(url).body())

    // issue #535 — more of the user's own stats on Me.
    /** `activity-overview`: only its yearly goal and streaks are read. */
    suspend fun activityOverview(url: String): BookOrbitActivityOverview = lenientObject(client.get(url).body())

    /** `progress-funnel?days=&comparePrevious=true` */
    suspend fun progressFunnel(url: String): BookOrbitFunnelComparison = lenientObject(client.get(url).body())

    /** `completion-latency?days=` */
    suspend fun completionLatency(url: String): BookOrbitCompletionLatency = lenientObject(client.get(url).body())

    /** `genre-reading-time?days=` */
    suspend fun genreReadingTime(url: String): List<BookOrbitGenreTime> = lenientList(client.get(url).body())

    /** `session-timeline?year=&week=`: one ISO week's sessions (UTC weeks). */
    suspend fun sessionTimeline(url: String): List<BookOrbitTimelineSession> = lenientList(client.get(url).body())

    // issue #782 — BookOrbit 3.13.0 removed most of the routes above and rebuilt its stats as the
    // web's Library Stats (`/api/v1/statistics/library-*`) and My Reading (`/api/v1/user-statistics/…`,
    // each taking `period`: a year or `last-12-months`) pages. Shapes from its
    // `packages/types/src/library-statistics.ts` and `my-reading-statistics.ts`.
    suspend fun libraryOverview(url: String): BookOrbitLibraryOverview = lenientObject(client.get(url).body())
    suspend fun libraryLanguages(url: String): BookOrbitLibraryLanguages = lenientObject(client.get(url).body())
    suspend fun libraryFormats(url: String): BookOrbitLibraryFormats = lenientObject(client.get(url).body())
    suspend fun libraryAuthors(url: String): BookOrbitLibraryAuthors = lenientObject(client.get(url).body())
    suspend fun libraryGenres(url: String): BookOrbitLibraryGenres = lenientObject(client.get(url).body())
    suspend fun libraryPublished(url: String): BookOrbitLibraryPublished = lenientObject(client.get(url).body())
    suspend fun readingYear(url: String): BookOrbitReadingYear = lenientObject(client.get(url).body())
    suspend fun readingCalendar(url: String): BookOrbitReadingCalendar = lenientObject(client.get(url).body())
    suspend fun readingRhythm(url: String): BookOrbitReadingRhythm = lenientObject(client.get(url).body())
    suspend fun finishedBooks(url: String): BookOrbitFinishedBooks = lenientObject(client.get(url).body())
    suspend fun genreHours(url: String): BookOrbitGenreHours = lenientObject(client.get(url).body())
    suspend fun whereYouStop(url: String): BookOrbitWhereYouStop = lenientObject(client.get(url).body())
}

/** `LibraryStatsOverviewResponse`, trimmed. */
@Serializable
data class BookOrbitLibraryOverview(
    val books: Int = 0,
    val authors: Int = 0,
    val series: Int = 0,
    val publishers: Int = 0,
    val storageBytes: Long? = null,
)

/** `LibraryStatsLanguagesResponse`: [languageTotal] counts every language, listed or not. */
@Serializable
data class BookOrbitLibraryLanguages(val languageTotal: Int = 0)

/** `LibraryStatsFormatsResponse`: books per lower-case format. */
@Serializable
data class BookOrbitLibraryFormats(val formats: List<BookOrbitLibraryCount> = emptyList())

@Serializable
data class BookOrbitLibraryAuthors(val authors: List<BookOrbitLibraryCount> = emptyList())

@Serializable
data class BookOrbitLibraryGenres(val genres: List<BookOrbitLibraryCount> = emptyList())

/** One row of a Library Stats card: a format (in [format]) or a name, and its books. */
@Serializable
data class BookOrbitLibraryCount(val format: String = "", val name: String = "", val books: Int = 0)

/** `LibraryStatsPublishedResponse`: only years with books. */
@Serializable
data class BookOrbitLibraryPublished(val years: List<BookOrbitLibraryYear> = emptyList())

@Serializable
data class BookOrbitLibraryYear(val year: Int = 0, val books: Int = 0)

/** `ReadingYearResponse`, trimmed: the goal and the streaks, which run to today whatever the period. */
@Serializable
data class BookOrbitReadingYear(
    val finishedCount: Int = 0,
    val goalBooks: Int? = null,
    val currentStreak: Int = 0,
    val longestStreak: Int = 0,
)

/** `ReadingCalendarResponse`: only days with reading, [BookOrbitCalendarDay.day] `2026-03-14`. */
@Serializable
data class BookOrbitReadingCalendar(val days: List<BookOrbitCalendarDay> = emptyList())

@Serializable
data class BookOrbitCalendarDay(val day: String = "", val readingSeconds: Long = 0, val listeningSeconds: Long = 0)

/** `ReadingRhythmResponse`: only cells with reading; [BookOrbitRhythmCell.dayOfWeek] 0 = Sunday. */
@Serializable
data class BookOrbitReadingRhythm(val cells: List<BookOrbitRhythmCell> = emptyList())

@Serializable
data class BookOrbitRhythmCell(
    val dayOfWeek: Int = 0,
    val hour: Int = 0,
    val readingSeconds: Long = 0,
    val listeningSeconds: Long = 0,
)

/** `FinishedBooksResponse`: the period's books, and [months] with a finished book, all time. */
@Serializable
data class BookOrbitFinishedBooks(
    val books: List<BookOrbitFinishedBook> = emptyList(),
    val months: List<BookOrbitFinishedMonth> = emptyList(),
)

/** Days are `2026-03-14`; [startedOn] is null when the start isn't known. */
@Serializable
data class BookOrbitFinishedBook(val startedOn: String? = null, val endedOn: String = "")

@Serializable
data class BookOrbitFinishedMonth(val year: Int = 0, val month: Int = 0, val count: Int = 0)

/** `GenreHoursResponse`: the six genres with the most time; a null [BookOrbitGenreHour.name] is "no genre". */
@Serializable
data class BookOrbitGenreHours(val genres: List<BookOrbitGenreHour> = emptyList())

@Serializable
data class BookOrbitGenreHour(val name: String? = null, val seconds: Long = 0)

/** `WhereYouStopResponse`: books with a session in the period, by the furthest they got, and the period before. */
@Serializable
data class BookOrbitWhereYouStop(
    val current: BookOrbitStopFunnels = BookOrbitStopFunnels(),
    val previous: BookOrbitStopFunnels? = null,
)

/** `StopFunnels`: only [all] (reading and listening together) is read. */
@Serializable
data class BookOrbitStopFunnels(val all: BookOrbitStopFunnel = BookOrbitStopFunnel())

@Serializable
data class BookOrbitStopFunnel(
    val started: Int = 0,
    val reached25: Int = 0,
    val reached50: Int = 0,
    val reached75: Int = 0,
    val finished: Int = 0,
)

/** `UserDailyReadingStat`: [day] is `2026-03-14`. */
@Serializable
data class BookOrbitDailyReading(val day: String = "", val readingSeconds: Long = 0)

/** `UserPeakHourStat`: [hour] 0–23 in the user's own time zone; [byFormat] is seconds per file format. */
@Serializable
data class BookOrbitHourStat(
    val hour: Int = 0,
    val readingSeconds: Long = 0,
    val byFormat: Map<String, Long> = emptyMap(),
)

/** `UserFavoriteDayStat`: [dayOfWeek] 0 = Sunday. */
@Serializable
data class BookOrbitWeekdayStat(val dayOfWeek: Int = 0, val readingSeconds: Long = 0)

/** `UserSessionArchetypePoint`: one reading session. */
@Serializable
data class BookOrbitSessionPoint(val hour: Double = 0.0, val durationMinutes: Double = 0.0, val dayOfWeek: Int = 0)

@Serializable
data class BookOrbitItems<T>(val items: List<T> = emptyList(), val unknownCount: Int = 0)

@Serializable
data class BookOrbitStatsSummary(
    val totalBooks: Int = 0,
    val totalAuthors: Int = 0,
    val totalSeries: Int = 0,
    val totalPublishers: Int = 0,
    val totalStorageBytes: Long? = null,
    val totalGenres: Int = 0,
    val totalLanguages: Int = 0,
)

@Serializable
data class BookOrbitFormatCount(val format: String = "", val count: Int = 0)

@Serializable
data class BookOrbitAuthorCount(val name: String = "", val count: Int = 0)

@Serializable
data class BookOrbitGenreCount(val genre: String = "", val count: Int = 0)

@Serializable
data class BookOrbitYearCount(val year: Int = 0, val count: Int = 0)

@Serializable
data class BookOrbitReadingSummary(
    val trackedBooks: Int = 0,
    val startedBooks: Int = 0,
    val inProgressBooks: Int = 0,
    val completedBooks: Int = 0,
    val meanProgressPercent: Double? = null,
)

/**
 * issue #455 — what Grimmory's stats need. It has no library-stats endpoint: its own web page
 * downloads every book and adds them up in the browser, so this does the same.
 */
class GrimmoryStatsApi(private val client: HttpClient) {
    /** `GET /api/v1/books?stripForListView=false` — every book the user can see, with metadata. */
    suspend fun allBooks(url: String): List<GrimmoryBook> = client.get(url).body()

    /** `GET /api/v1/user-stats/reading/completion-timeline?year=` — read with [monthCounts]. */
    suspend fun completionTimeline(url: String): JsonElement = client.get(url).body()

    // issue #506 — Year in Review, all under `/api/v1/user-stats/`. Reading routes leave
    // audiobooks out; the listening ones are audiobooks only.
    /** `reading/book-timeline?year=` */
    suspend fun bookTimeline(url: String): List<GrimmoryBookTimeline> = lenientList(client.get(url).body())

    /** `reading/heatmap?year=` */
    suspend fun readingDays(url: String): List<GrimmoryDayCount> = lenientList(client.get(url).body())

    /** `listening/heatmap/monthly?year=&month=` */
    suspend fun listeningDays(url: String): List<GrimmoryListeningDay> = lenientList(client.get(url).body())

    /** `reading/peak-hours?year=[&month=]` and `listening/peak-hours?year=` */
    suspend fun peakHours(url: String): List<GrimmoryHourStat> = lenientList(client.get(url).body())

    /** `reading/favorite-days?year=` and `listening/favorite-days?year=` */
    suspend fun favoriteDays(url: String): List<GrimmoryWeekdayStat> = lenientList(client.get(url).body())

    /** `reading/session-scatter?year=` */
    suspend fun sessionScatter(url: String): List<GrimmorySessionPoint> = lenientList(client.get(url).body())

    // issue #535 — more of the user's own stats on Me.
    /** `reading/streak`: streaks and the last 365 days. */
    suspend fun streak(url: String): GrimmoryStreak = lenientObject(client.get(url).body())

    /** `reading/genres`: all-time reading per genre. */
    suspend fun genres(url: String): List<GrimmoryGenreTime> = lenientList(client.get(url).body())

    /** `reading/book-distributions`: ratings, statuses and progress buckets. */
    suspend fun bookDistributions(url: String): GrimmoryBookDistributions = lenientObject(client.get(url).body())

    /** `reading/page-turner-scores`: finished books, best grip first. */
    suspend fun pageTurners(url: String): List<GrimmoryPageTurner> = lenientList(client.get(url).body())
}

/** `BookTimelineResponse`: one book's sessions in the year; the dates are `2026-03-14`. */
@Serializable
data class GrimmoryBookTimeline(
    val bookId: Long = 0,
    val title: String? = null,
    val firstSessionDate: String? = null,
    val lastSessionDate: String? = null,
    val totalSessions: Int = 0,
    val totalDurationSeconds: Long = 0,
    val readStatus: String? = null,
)

/** `ReadingSessionHeatmapResponse`: sessions started that day. */
@Serializable
data class GrimmoryDayCount(val date: String = "", val count: Long = 0)

/** `ListeningHeatmapResponse` */
@Serializable
data class GrimmoryListeningDay(val date: String = "", val sessions: Long = 0, val durationMinutes: Long = 0)

/** `PeakHoursResponse` */
@Serializable
data class GrimmoryHourStat(val hourOfDay: Int = 0, val sessionCount: Long = 0, val totalDurationSeconds: Long = 0)

/** `FavoriteReadingDaysResponse`: [dayOfWeek] 1 = Sunday … 7 = Saturday. */
@Serializable
data class GrimmoryWeekdayStat(val dayOfWeek: Int = 0, val sessionCount: Long = 0, val totalDurationSeconds: Long = 0)

/** `SessionScatterResponse`: one reading session. */
@Serializable
data class GrimmorySessionPoint(val hourOfDay: Double = 0.0, val durationMinutes: Double = 0.0, val dayOfWeek: Int = 0)

/** A month's count, as read by [monthCounts]. */
data class RawMonthCount(val year: Int, val month: Int, val count: Int)

private val COUNT_KEYS = listOf("count", "completedBooks", "finishedBooks", "booksCompleted", "completed", "totalBooks")

/**
 * Month counts from a completion timeline, kept loose on purpose: BookOrbit wraps them in
 * `{ items: [...] }`, Grimmory answers with a bare array, and the count's name differs between
 * servers and versions. Each entry needs a `year`, a `month` (1–12) and one of [COUNT_KEYS];
 * anything else is skipped rather than failing the whole screen.
 */
fun monthCounts(body: JsonElement): List<RawMonthCount> {
    val entries = when (body) {
        is JsonArray -> body
        is JsonObject -> body["items"] as? JsonArray ?: body["content"] as? JsonArray ?: JsonArray(emptyList())
        else -> JsonArray(emptyList())
    }
    return entries.mapNotNull { entry ->
        val obj = entry as? JsonObject ?: return@mapNotNull null
        fun int(key: String) = (obj[key] as? JsonPrimitive)?.intOrNull
        val year = int("year") ?: return@mapNotNull null
        val month = int("month")?.takeIf { it in 1..12 } ?: return@mapNotNull null
        val count = COUNT_KEYS.firstNotNullOfOrNull { int(it) } ?: return@mapNotNull null
        RawMonthCount(year, month, count)
    }
}

@PublishedApi
internal val statsJson = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false; coerceInputValues = true }

/**
 * issue #506 — a list from a stats route, whether it comes bare or wrapped in `{ items: [...] }`
 * (see [monthCounts]); entries that don't decode are dropped rather than failing the whole list.
 */
@PublishedApi
internal inline fun <reified T> lenientList(body: JsonElement): List<T> {
    val entries = when (body) {
        is JsonArray -> body
        is JsonObject -> body["items"] as? JsonArray ?: body["content"] as? JsonArray ?: JsonArray(emptyList())
        else -> JsonArray(emptyList())
    }
    return entries.mapNotNull { runCatching { statsJson.decodeFromJsonElement<T>(it) }.getOrNull() }
}

/**
 * issue #535 — one object from a stats route, decoded loosely ([statsJson]): missing fields take
 * their defaults and unknown ones are ignored, so a server version that adds or drops a field
 * still answers.
 */
@PublishedApi
internal inline fun <reified T> lenientObject(body: JsonElement): T = statsJson.decodeFromJsonElement(body)
