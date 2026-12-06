package net.dexxicon.reader.core.serverapi.review

import io.ktor.client.HttpClient
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.network.apiResponse

/**
 * issue #569 — what Kavita shares between a server's readers (0.9.1.4):
 *
 *   GET  /api/Account/refresh-account          you: id, username, roles ("Admin")
 *   GET  /api/Users                            every reader — admins only
 *   GET  /api/Review/all?userId=               one reader's series reviews; empty unless
 *                                              that reader turned on Share reviews
 *   GET  /api/Series/{id}, /api/Library/libraries   a series' library, and that library's type
 *   GET  /api/Metadata/series-detail-plus      a series' reviews by the readers who share them
 *        ?seriesId=&libraryType=               (what Kavita's own series page asks, type and all)
 *   GET  /api/Users/get-preferences            your preferences, Share reviews among them
 *   POST /api/Users/update-preferences         saves them all (a Read Only account gets a 400)
 *
 * Kavita has no follows: whom you follow is kept in the app.
 */
class KavitaSocialApi(private val client: HttpClient) {

    suspend fun me(url: String): ApiResponse<KavitaMe> = client.apiResponse(url)

    suspend fun members(url: String): ApiResponse<List<KavitaMember>> = client.apiResponse(url)

    suspend fun reviewsBy(url: String): ApiResponse<List<KavitaReaderReview>> = client.apiResponse(url)

    suspend fun series(url: String): ApiResponse<KavitaSeriesRef> = client.apiResponse(url)

    suspend fun libraries(url: String): ApiResponse<List<KavitaLibraryRef>> = client.apiResponse(url)

    suspend fun seriesDetailPlus(url: String): ApiResponse<KavitaSeriesDetailPlus> = client.apiResponse(url)

    suspend fun preferences(url: String): ApiResponse<JsonObject> = client.apiResponse(url)

    /** Saves [preferences] — the whole object [preferences] read, with one value changed. */
    suspend fun savePreferences(url: String, preferences: JsonObject): ApiResponse<JsonObject> =
        client.apiResponse(url) {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(preferences)
        }
}

/** Kavita's `UserDto`, the parts Social needs. */
@Serializable
data class KavitaMe(
    val id: Int = 0,
    val username: String? = null,
    val roles: List<String> = emptyList(),
) {
    val isAdmin: Boolean get() = roles.any { it.equals("Admin", ignoreCase = true) }
}

/** Kavita's `MemberDto`. */
@Serializable
data class KavitaMember(
    val id: Int,
    val username: String? = null,
    val isPending: Boolean = false,
)

@Serializable
data class KavitaSeriesRef(
    val id: Int = 0,
    val name: String? = null,
    val libraryId: Int = 0,
)

@Serializable
data class KavitaLibraryRef(val id: Int = 0, val type: Int = 0)

@Serializable
data class KavitaWriter(val name: String? = null)

/** Kavita's `UserReviewExtendedDto`: one of a reader's reviews, with its series. */
@Serializable
data class KavitaReaderReview(
    val id: Int = 0,
    val body: String? = null,
    val seriesId: Int = 0,
    val chapterId: Int? = null,
    val libraryId: Int = 0,
    val username: String? = null,
    val rating: Float = 0f,
    val series: KavitaSeriesRef? = null,
    val createdUtc: String? = null,
    val writers: List<KavitaWriter> = emptyList(),
)

/** Kavita's `UserReviewDto`, as series-detail-plus lists it. */
@Serializable
data class KavitaSeriesReview(
    val body: String? = null,
    val bodyJustText: String? = null,
    val seriesId: Int = 0,
    val chapterId: Int? = null,
    val username: String? = null,
    val userId: Int = 0,
    val rating: Float = 0f,
    val isExternal: Boolean = false,
)

@Serializable
data class KavitaSeriesDetailPlus(val reviews: List<KavitaSeriesReview> = emptyList())
