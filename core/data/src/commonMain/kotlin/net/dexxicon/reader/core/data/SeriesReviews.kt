package net.dexxicon.reader.core.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import net.dexxicon.reader.core.model.BookReview
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.serverapi.review.KavitaMyReview
import net.dexxicon.reader.core.serverapi.review.KavitaReviewApi
import kotlin.math.roundToInt

/** issue #553 — your review and rating of a whole series (Kavita). */
data class SeriesReview(val review: BookReview?, val rating: Int?)

/**
 * Kavita's answer as the app shows it. Kavita gives no date for a review, and rates 0–5 in
 * halves: a half rounds up to the app's whole stars, and an unrated series has no stars.
 */
fun kavitaSeriesReview(mine: KavitaMyReview): SeriesReview = SeriesReview(
    review = mine.review?.takeIf { it.isNotBlank() }?.let { BookReview(it, updatedAt = null) },
    rating = mine.rating.takeIf { mine.hasBeenRated && it > 0f }?.roundToInt()?.coerceIn(1, 5),
)

/**
 * issue #639 — the series whose review goes on this book's details: Kavita shows a series of
 * one book as that book, with no series screen, so the series review is shown with the book.
 * Such a book has the series' id but no series name or number (it stands for the series).
 * Null for every other book, and on servers that don't review series.
 */
fun loneBookSeriesId(type: ServerType, summary: BookSummary): String? =
    summary.seriesId?.takeIf {
        type.hasSeriesReviews && summary.series.isNullOrBlank() && summary.seriesIndex == null && summary.opensGroup == null
    }

/**
 * issue #553 — your review of a series, on the servers that review series rather than books
 * ([net.dexxicon.reader.core.model.ServerType.hasSeriesReviews]: Kavita). Kavita shares reviews
 * with the server's other readers.
 *
 * What was last saved here is kept and laid over what the server sends ([edit]), so the series
 * screen and the review screen show it straight away.
 */
class SeriesReviews(
    private val api: KavitaReviewApi,
    private val serverOf: suspend (String) -> Server?,
    private val scope: CoroutineScope,
) {
    private val edits = MutableStateFlow<Map<String, SeriesReview>>(emptyMap())

    /** The review last saved here for this series, or null before any. */
    fun edit(serverId: String, seriesId: String): Flow<SeriesReview?> =
        edits.map { it[reviewKey(serverId, seriesId)] }.distinctUntilChanged()

    /**
     * Your review and rating of the series. Null inside the result means this account can't
     * review here (Kavita refuses a Read Only account), so the section stays hidden.
     */
    suspend fun load(serverId: String, seriesId: String): Result<SeriesReview?> = runCatching {
        val server = requireNotNull(serverOf(serverId)) { "No server $serverId" }
        val response = api.mySeries(server.resolve("/api/Review/my-series?seriesId=$seriesId"))
        when {
            response.isSuccessful -> edits.value[reviewKey(serverId, seriesId)]
                ?: kavitaSeriesReview(response.body() ?: KavitaMyReview())
            response.code() == READ_ONLY_REFUSAL -> null
            else -> throw failure("load", response)
        }
    }

    /**
     * Saves [text] as your review (null deletes it) and [rating] (null leaves it), given what
     * the series had [before]. Deleting a Kavita review deletes its rating too, so a rating
     * the series had is written back afterwards.
     */
    suspend fun save(serverId: String, seriesId: String, text: String?, rating: Int?, before: SeriesReview): Result<Unit> =
        scope.async {
            runCatching {
                val server = requireNotNull(serverOf(serverId)) { "No server $serverId" }
                val id = seriesId.toInt()
                when {
                    text != null -> check(api.saveSeriesReview(server.resolve("/api/Review/series"), id, text), "save")
                    before.review != null -> check(api.deleteSeriesReview(server.resolve("/api/Review/series?seriesId=$id")), "delete")
                }
                val stars = rating ?: before.rating.takeIf { text == null && before.review != null }
                if (stars != null) check(api.rateSeries(server.resolve("/api/Rating/series"), id, stars.toFloat()), "rate")
                edits.update {
                    it + (reviewKey(serverId, seriesId) to SeriesReview(text?.let { t -> BookReview(t, null) }, rating ?: before.rating))
                }
                Unit
            }
        }.await()

    private fun check(response: ApiResponse<Unit>, what: String) {
        if (!response.isSuccessful) throw failure(what, response)
    }

    private fun failure(what: String, response: ApiResponse<*>) =
        IllegalStateException("Kavita review $what failed: HTTP ${response.code()}")

    private companion object {
        /** Kavita's `DisallowRole` answer to a Read Only account. */
        const val READ_ONLY_REFUSAL = 400
    }
}
