package net.dexxicon.reader.core.serverapi.browse

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import net.dexxicon.reader.core.serverapi.review.BookOrbitAppInfo

/**
 * issue #784 — magazines on BookOrbit 3.13.0 and later (server `packages/types/src/periodical.ts`
 * and `series.ts`). A magazine is a series of kind `periodical`; its books are issues.
 *
 *   GET /api/v1/app-info                       `features` holds `magazines` on servers that have them
 *   GET /api/v1/series/counts                  `{books, periodicals}`: series of each kind
 *   GET /api/v1/series?kind=periodical&sort=latestIssue&order=desc
 *                                              magazines, the newest issue first ([BookOrbitMagazinePage])
 *   GET /api/v1/series/{id}/years              the years, newest first, and the undated issues
 *   GET /api/v1/series/{id}/books?year=YYYY|none&sort=seriesIndex
 *                                              issues, in date order (`order=desc`: newest first)
 */
class BookOrbitMagazineApi(private val client: HttpClient) {
    /** `features` from `AppInfoResponse`, read into the same type the CAWPILE check (#783) uses. */
    suspend fun appInfo(url: String): BookOrbitAppInfo = client.get(url).body()

    suspend fun counts(url: String): BookOrbitSeriesCounts = client.get(url).body()

    suspend fun magazines(url: String): BookOrbitMagazinePage = client.get(url).body()

    suspend fun years(url: String): BookOrbitSeriesYears = client.get(url).body()

    /** A `SeriesBooksPage`: the issues, as [BookOrbitBook]s carrying their [BookOrbitIssue]. */
    suspend fun issues(url: String): BookOrbitBookPage = client.get(url).body()
}

/** `SeriesKindCounts`. */
@Serializable
data class BookOrbitSeriesCounts(val books: Int? = null, val periodicals: Int? = null)

/** `BookIssue`. Numbers are BookOrbit's decimals, sent as strings (taken as numbers too). */
@Serializable
data class BookOrbitIssue(
    val date: String? = null,
    val precision: String? = null,
    val endDate: String? = null,
    val number: JsonElement? = null,
    val numberEnd: JsonElement? = null,
    val volume: JsonElement? = null,
    val label: String? = null,
    val special: Boolean = false,
)

/** The text of a decimal BookOrbit sends as a string or a number; null when there's none. */
fun JsonElement?.decimalText(): String? =
    (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.trim()?.takeIf { it.isNotEmpty() }

/** `BookSeriesMembership`, trimmed: which series a book is in, and of what kind. */
@Serializable
data class BookOrbitSeriesMembership(
    val seriesId: Long? = null,
    val seriesName: String? = null,
    /** `books` or `periodical` (absent before 3.13.0). */
    val kind: String? = null,
)

/** `SeriesIssue`: an issue named on a magazine's row. */
@Serializable
data class BookOrbitSeriesIssue(
    val bookId: Long,
    val title: String? = null,
    val issue: BookOrbitIssue? = null,
    val status: String? = null,
    val progress: Double? = null,
    val hasCover: Boolean = false,
    val coverVersion: String? = null,
)

/** `SeriesPage` of magazines. */
@Serializable
data class BookOrbitMagazinePage(
    val items: List<BookOrbitMagazine> = emptyList(),
    val total: Int = 0,
    val page: Int = 0,
    val size: Int = 0,
)

/** `SeriesSummary`, with the fields a magazine's row carries. */
@Serializable
data class BookOrbitMagazine(
    val id: Long,
    val name: String,
    val bookCount: Int = 0,
    val readCount: Int = 0,
    /** Newest first, for a magazine. */
    val coverBookIds: List<Long> = emptyList(),
    val kind: String? = null,
    val latestIssue: BookOrbitSeriesIssue? = null,
    val firstYear: Int? = null,
    val lastYear: Int? = null,
    val lastAddedAt: String? = null,
)

/** `SeriesYears`. */
@Serializable
data class BookOrbitSeriesYears(
    /** Newest year first. */
    val years: List<BookOrbitIssueGroup> = emptyList(),
    /** Null when every issue has a date. */
    val undated: BookOrbitIssueGroup? = null,
)

/** `SeriesIssueGroup`: a year of a magazine, or its undated issues. */
@Serializable
data class BookOrbitIssueGroup(
    val year: Int? = null,
    val bookCount: Int = 0,
    val readCount: Int = 0,
    val specialCount: Int = 0,
    /** The newest covers, at most three. */
    val covers: List<BookOrbitIssueCover> = emptyList(),
)

@Serializable
data class BookOrbitIssueCover(val bookId: Long, val coverVersion: String? = null)
