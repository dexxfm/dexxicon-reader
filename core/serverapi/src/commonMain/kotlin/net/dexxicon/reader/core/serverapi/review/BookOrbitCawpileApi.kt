package net.dexxicon.reader.core.serverapi.review

import io.ktor.client.HttpClient
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.network.apiResponse
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBook

/**
 * issue #783 — CAWPILE ratings on BookOrbit 3.13.0 and later.
 *
 *   GET    /api/v1/app-info               `features` holds `cawpile-ratings` on servers that have them
 *   GET    /api/v1/auth/me                `settings.cawpileRatings`: the reader's own switch (absent = off)
 *   PATCH  /api/v1/users/me/settings      {settings:{cawpileRatings}}: merged into the stored settings
 *   PUT    /api/v1/books/{id}/cawpile     {variant, scores:{c,a,w,p,i,l,e}}: saves them and sets the
 *                                         stars from their average; answers the book's detail
 *   DELETE /api/v1/books/{id}/cawpile     removes the scores (the stars stay); answers the detail
 */
class BookOrbitCawpileApi(private val client: HttpClient) {
    suspend fun appInfo(url: String): ApiResponse<BookOrbitAppInfo> = client.apiResponse(url)

    suspend fun me(url: String): ApiResponse<BookOrbitMe> = client.apiResponse(url)

    suspend fun setEnabled(url: String, on: Boolean): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Patch
            contentType(ContentType.Application.Json)
            setBody(BookOrbitSettingsPatch(BookOrbitCawpileSetting(on)))
        }

    suspend fun save(url: String, body: BookOrbitCawpileSave): ApiResponse<BookOrbitBook> =
        client.apiResponse(url) {
            method = HttpMethod.Put
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    suspend fun remove(url: String): ApiResponse<BookOrbitBook> =
        client.apiResponse(url) { method = HttpMethod.Delete }
}

/** `AppInfoResponse`, trimmed to the capabilities the server lists. */
@Serializable
data class BookOrbitAppInfo(val features: List<String> = emptyList())

/** `AuthUser`, trimmed to the one setting read here. */
@Serializable
data class BookOrbitMe(val settings: BookOrbitMeSettings? = null)

@Serializable
data class BookOrbitMeSettings(val cawpileRatings: Boolean? = null)

@Serializable
data class BookOrbitSettingsPatch(val settings: BookOrbitCawpileSetting)

@Serializable
data class BookOrbitCawpileSetting(val cawpileRatings: Boolean)

/** `SaveCawpileRequest`: [variant] is `fiction` or `nonfiction`; [scores] has all seven letters. */
@Serializable
data class BookOrbitCawpileSave(val variant: String, val scores: Map<String, Int>)

/** `CawpileRating` on a book's detail. */
@Serializable
data class BookOrbitCawpile(
    val variant: String? = null,
    val scores: Map<String, Int> = emptyMap(),
    val score: Double? = null,
)
