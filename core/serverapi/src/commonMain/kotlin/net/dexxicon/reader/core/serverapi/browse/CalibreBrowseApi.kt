package net.dexxicon.reader.core.serverapi.browse

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.dexxicon.reader.core.network.NO_AUTH_HEADER

/**
 * issue #329 — the Calibre desktop content server's JSON API, the one its own web interface
 * uses. Signed in with Digest (or Basic), which the auth plugin adds for a saved server.
 *
 *   GET /ajax/library-info                    the libraries and which is the default
 *   GET /ajax/search/{lib}?query=&num=&offset=&sort=&sort_order=   matching book ids
 *   GET /ajax/books/{lib}?ids=1,2             those books (all of them if `ids` is empty)
 *   GET /ajax/book/{id}/{lib}                 one book
 *   GET /ajax/category/{series}/{lib}?num=&offset=   the series, with how many books each holds
 * Covers: /get/thumb/{id}/{lib}?sz=WxH. A book's file: /get/{format}/{id}/{lib}.
 */
class CalibreBrowseApi(private val client: HttpClient) {

    /**
     * What the server answers to a request without credentials: its status, its sign-in
     * challenge if it wants one, and the body.
     */
    suspend fun unsigned(url: String): CalibreReply {
        val response = client.get(url) {
            expectSuccess = false
            header(NO_AUTH_HEADER, "1")
        }
        return CalibreReply(response.status.value, response.headers[HttpHeaders.WWWAuthenticate], response.bodyAsText())
    }

    /** [url] with this `Authorization`, for Add server's check before anything is saved. */
    suspend fun signed(url: String, authorization: String): CalibreReply {
        val response = client.get(url) {
            expectSuccess = false
            header(HttpHeaders.Authorization, authorization)
        }
        return CalibreReply(response.status.value, response.headers[HttpHeaders.WWWAuthenticate], response.bodyAsText())
    }

    suspend fun libraries(url: String): CalibreLibraries = client.get(url).body()

    suspend fun search(url: String): CalibreSearch = client.get(url).body()

    /** Books by id; one the account may not see comes back null. */
    suspend fun books(url: String): Map<String, CalibreBook?> = client.get(url).body()

    suspend fun book(url: String): CalibreBook = client.get(url).body()

    suspend fun category(url: String): CalibreCategory = client.get(url).body()
}

class CalibreReply(val status: Int, val challenge: String?, val body: String)

@Serializable
data class CalibreLibraries(
    /** Library id -> its name. */
    @SerialName("library_map") val libraries: Map<String, String> = emptyMap(),
    @SerialName("default_library") val defaultLibrary: String? = null,
)

@Serializable
data class CalibreSearch(
    @SerialName("total_num") val total: Int = 0,
    @SerialName("book_ids") val bookIds: List<Int> = emptyList(),
)

@Serializable
data class CalibreBook(
    val title: String = "",
    @SerialName("title_sort") val titleSort: String? = null,
    val authors: List<String> = emptyList(),
    val series: String? = null,
    @SerialName("series_index") val seriesIndex: Double? = null,
    val tags: List<String> = emptyList(),
    /** The description, as HTML. */
    val comments: String? = null,
    val publisher: String? = null,
    /** ISO date; "None" or a year-101 date when unknown. */
    val pubdate: String? = null,
    /** When the book was added to the library (ISO). */
    val timestamp: String? = null,
    val languages: List<String> = emptyList(),
    val identifiers: Map<String, String> = emptyMap(),
    /** Lower-case format names, e.g. `epub`. */
    val formats: List<String> = emptyList(),
    @SerialName("format_metadata") val formatMetadata: Map<String, CalibreFormatInfo> = emptyMap(),
    val pages: Int? = null,
)

@Serializable
data class CalibreFormatInfo(val size: Long? = null)

@Serializable
data class CalibreCategory(
    @SerialName("total_num") val total: Int = 0,
    val items: List<CalibreCategoryItem> = emptyList(),
)

@Serializable
data class CalibreCategoryItem(val name: String = "", val count: Int = 0)
