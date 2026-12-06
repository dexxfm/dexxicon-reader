package net.dexxicon.reader.core.serverapi.review

import io.ktor.client.HttpClient
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.network.apiResponse

/**
 * issue #553 — your review and rating of a Kavita series (Kavita reviews series and chapters,
 * not files; the app only does series). Kavita keeps both in one record per user and series.
 *
 *   GET    /api/Review/my-series?seriesId=   {rating (0–5, may be a half), review, hasBeenRated};
 *                                            a Read Only account gets a 400 here
 *   POST   /api/Review/series                {seriesId, body}: writes or replaces the review
 *   DELETE /api/Review/series?seriesId=      removes the review, and the rating with it
 *   POST   /api/Rating/series                {seriesId, userRating}: sets the rating
 *
 * Kavita turns a Read Only account away with a 400 (its `DisallowRole`), not a 401/403, so it
 * doesn't sign the user out.
 */
class KavitaReviewApi(private val client: HttpClient) {

    suspend fun mySeries(url: String): ApiResponse<KavitaMyReview> = client.apiResponse(url)

    suspend fun saveSeriesReview(url: String, seriesId: Int, body: String): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(KavitaReviewUpdate(seriesId, body))
        }

    suspend fun deleteSeriesReview(url: String): ApiResponse<Unit> =
        client.apiResponse(url) { method = HttpMethod.Delete }

    suspend fun rateSeries(url: String, seriesId: Int, rating: Float): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(KavitaRatingUpdate(seriesId, rating))
        }
}

/** Kavita's `UserRatingAndReviewDto`: your rating and review of one series. */
@Serializable
data class KavitaMyReview(
    val rating: Float = 0f,
    val review: String? = null,
    val hasBeenRated: Boolean = false,
)

/** Kavita's `UpdateUserReviewDto`, for a series (no chapter). */
@Serializable
data class KavitaReviewUpdate(val seriesId: Int, val body: String)

/** Kavita's `UpdateRatingDto`, for a series. */
@Serializable
data class KavitaRatingUpdate(val seriesId: Int, val userRating: Float)
