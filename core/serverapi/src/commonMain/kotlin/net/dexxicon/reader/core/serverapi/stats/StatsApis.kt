package net.dexxicon.reader.core.serverapi.stats

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
}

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
}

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
