package net.dexxicon.reader.core.serverapi.stats

import io.ktor.client.HttpClient
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.network.apiResponse
import net.dexxicon.reader.core.serverapi.review.BookOrbitAppInfo
import net.dexxicon.reader.core.serverapi.review.BookOrbitCawpile
import net.dexxicon.reader.core.serverapi.review.BookOrbitCawpileSave

/**
 * issues #798, #799 — BookOrbit's reading history (3.13.0 and later, feature `reading-history`
 * in `app-info`). Shapes from its `packages/types/src/reading-history.ts`.
 *
 *   GET    /api/v1/reading-history?year=&quarter=&outcomes=&search=&sort=&offset=&limit=   a page of reads
 *   GET    /api/v1/reading-history/summary?year=&quarter=                                    the period's figures
 *   GET    /api/v1/reading-history/{id}/marks                                               highlights made during it
 *   PATCH  /api/v1/reading-history/{id}/rating        {rating}: half stars 0.5–5
 *   PUT    /api/v1/reading-history/{id}/cawpile       {variant, scores}
 *   DELETE /api/v1/reading-history/{id}/cawpile
 *   DELETE /api/v1/reading-history/{id}               only a read whose book was deleted
 *   DELETE /api/v1/books/{bookId}/reading-attempts/{id}   any other read
 */
class BookOrbitReadingHistoryApi(private val client: HttpClient) {
    suspend fun appInfo(url: String): ApiResponse<BookOrbitAppInfo> = client.apiResponse(url)

    suspend fun page(url: String): ApiResponse<BookOrbitHistoryPage> = client.apiResponse(url)

    suspend fun summary(url: String): ApiResponse<BookOrbitHistorySummary> = client.apiResponse(url)

    suspend fun marks(url: String): ApiResponse<BookOrbitHistoryMarks> = client.apiResponse(url)

    suspend fun setRating(url: String, rating: Double): ApiResponse<BookOrbitReadRating> =
        client.apiResponse(url) {
            method = HttpMethod.Patch
            contentType(ContentType.Application.Json)
            setBody(BookOrbitReadRatingRequest(rating))
        }

    suspend fun saveCawpile(url: String, body: BookOrbitCawpileSave): ApiResponse<BookOrbitReadRating> =
        client.apiResponse(url) {
            method = HttpMethod.Put
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    suspend fun removeCawpile(url: String): ApiResponse<BookOrbitReadRating> =
        client.apiResponse(url) { method = HttpMethod.Delete }

    suspend fun delete(url: String): ApiResponse<Unit> = client.apiResponse(url) { method = HttpMethod.Delete }
}

/** `ReadingHistoryItem`. */
@Serializable
data class BookOrbitHistoryItem(
    val id: Long = 0,
    val bookId: Long? = null,
    val title: String? = null,
    val authors: List<String> = emptyList(),
    val seriesName: String? = null,
    val format: String? = null,
    val pageCount: Int? = null,
    val startedOn: String? = null,
    val endedOn: String? = null,
    val outcome: String? = null,
    val readNumber: Int? = null,
    val completedReads: Int = 0,
    val progressPercent: Double? = null,
    val sessions: Int = 0,
    val seconds: Long = 0,
    val sources: List<String> = emptyList(),
    val rating: Double? = null,
    val ratingExact: Double? = null,
    val cawpile: BookOrbitCawpile? = null,
    val highlightCount: Int = 0,
    val journalCount: Int = 0,
    val removedAt: String? = null,
)

/** `ReadingHistoryMonth`. */
@Serializable
data class BookOrbitHistoryMonth(
    val month: String = "",
    val reads: Int = 0,
    val completed: Int = 0,
    val rereads: Int = 0,
    val pages: Long = 0,
    val seconds: Long = 0,
)

/** `ReadingHistoryPage`: [months] comes with the first page only. */
@Serializable
data class BookOrbitHistoryPage(
    val items: List<BookOrbitHistoryItem> = emptyList(),
    val offset: Int = 0,
    val limit: Int = 0,
    val total: Int = 0,
    val months: List<BookOrbitHistoryMonth>? = null,
)

@Serializable
data class BookOrbitHistoryRecordItem(
    val id: Long = 0,
    val bookId: Long? = null,
    val title: String? = null,
    val coverVersion: String? = null,
    val removedAt: String? = null,
)

/** `ReadingHistoryRecord`: what [value] counts depends on the record. */
@Serializable
data class BookOrbitHistoryRecord(val item: BookOrbitHistoryRecordItem = BookOrbitHistoryRecordItem(), val value: Double = 0.0)

@Serializable
data class BookOrbitHistoryRecords(
    val longestBook: BookOrbitHistoryRecord? = null,
    val mostReread: BookOrbitHistoryRecord? = null,
    val longestRead: BookOrbitHistoryRecord? = null,
    val fastest: BookOrbitHistoryRecord? = null,
)

@Serializable
data class BookOrbitHistoryYear(val year: Int = 0, val reads: Int = 0)

@Serializable
data class BookOrbitHistorySummaryMonth(val month: Int = 0, val reads: Int = 0, val rereads: Int = 0, val seconds: Long = 0)

@Serializable
data class BookOrbitHistorySource(val source: String = "", val reads: Int = 0)

@Serializable
data class BookOrbitHistoryGoal(val target: Int = 0, val reached: Int = 0, val metOn: String? = null)

/** `ReadingHistorySummary`. [outcomes] maps `completed`, `skimmed` and `abandoned` to counts. */
@Serializable
data class BookOrbitHistorySummary(
    val year: Int? = null,
    val quarter: Int? = null,
    val years: List<BookOrbitHistoryYear> = emptyList(),
    val undatedReads: Int = 0,
    val reads: Int = 0,
    val books: Int = 0,
    val rereads: Int = 0,
    val pages: Long = 0,
    val seconds: Long = 0,
    val daysRead: Int = 0,
    val averageRating: Double? = null,
    val ratedReads: Int = 0,
    val notCounted: Int = 0,
    val outcomes: Map<String, Int> = emptyMap(),
    val months: List<BookOrbitHistorySummaryMonth> = emptyList(),
    val records: BookOrbitHistoryRecords = BookOrbitHistoryRecords(),
    val sources: List<BookOrbitHistorySource> = emptyList(),
    val goal: BookOrbitHistoryGoal? = null,
)

@Serializable
data class BookOrbitHistoryMark(
    val id: Long = 0,
    val text: String = "",
    val note: String? = null,
    val color: String = "",
)

@Serializable
data class BookOrbitHistoryJournalEntry(val id: Long = 0, val body: String = "")

/** `ReadingHistoryMarks`. */
@Serializable
data class BookOrbitHistoryMarks(
    val highlights: List<BookOrbitHistoryMark> = emptyList(),
    val highlightCount: Int = 0,
    val journal: List<BookOrbitHistoryJournalEntry> = emptyList(),
    val journalCount: Int = 0,
)

@Serializable
data class BookOrbitReadRatingRequest(val rating: Double)

/** `ReadingHistoryRatingResponse`: the read's stars and CAWPILE scores after the change. */
@Serializable
data class BookOrbitReadRating(
    val rating: Double? = null,
    val ratingExact: Double? = null,
    val bookRatingChanged: Boolean = false,
    val cawpile: BookOrbitCawpile? = null,
)
