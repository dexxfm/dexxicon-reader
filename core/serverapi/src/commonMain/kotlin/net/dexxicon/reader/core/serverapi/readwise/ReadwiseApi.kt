package net.dexxicon.reader.core.serverapi.readwise

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlin.math.ceil
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

/**
 * issue #796 — Readwise (readwise.io), which gathers highlights from everywhere and brings them
 * back in a daily review, with each reader's own access token.
 *
 * Checked against Readwise's API page (readwise.io/api_deets, Dec 2026): the token goes in
 * `Authorization: Token <token>`; `GET auth/` answers 204 when it's good. Highlights are made in
 * batches (`POST highlights/`), which answers with the books touched and the ids of the
 * highlights made or changed, but not which id is which, so a book's highlights are listed
 * afterwards (`GET highlights/?book_id=`) to pair them up. Colour can't be set when making a
 * highlight, only by `PATCH highlights/<id>/`.
 *
 * Limits: 240 requests a minute per token, 20 a minute for the list calls; a 429 carries
 * `Retry-After` in seconds.
 */
class ReadwiseApi(
    private val client: HttpClient,
    /** Where the API is; a debug build can point it at a local stand-in. */
    private val baseUrl: () -> String = { Readwise.API_URL },
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    /** True when Readwise takes [token]; [ReadwiseAuthException] when it turns it down. */
    suspend fun checkToken(token: String): Boolean {
        send(token, url("auth/"))
        return true
    }

    /**
     * Makes (or, for one Readwise already has, updates) [highlights]. Returns the books they
     * went to, each with the ids of the highlights this made or changed.
     */
    suspend fun createHighlights(token: String, highlights: List<RwNewHighlight>): List<RwBookResult> {
        if (highlights.isEmpty()) return emptyList()
        val body = buildJsonObject { put("highlights", json.encodeToJsonElement(ListSerializer, highlights)) }
        val answer = send(token, url("highlights/"), HttpMethod.Post, body) ?: return emptyList()
        val list = answer as? JsonArray ?: return emptyList()
        return list.mapNotNull { runCatching { json.decodeFromJsonElement<RwBookResult>(it) }.getOrNull() }
    }

    /** Every highlight in Readwise's book [bookId] (pages of 1,000, at most [MAX_PAGES]). */
    suspend fun bookHighlights(token: String, bookId: Long): List<RwHighlight> {
        val out = mutableListOf<RwHighlight>()
        var next: String? = url("highlights/?book_id=$bookId&page_size=1000")
        var pages = 0
        while (next != null && pages < MAX_PAGES) {
            val page = send(token, next) as? JsonObject ?: break
            (page["results"] as? JsonArray)?.forEach { row ->
                runCatching { json.decodeFromJsonElement<RwHighlight>(row) }.getOrNull()?.let(out::add)
            }
            next = (page["next"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
            pages++
        }
        return out
    }

    /** Changes a highlight Readwise already has. [note] "" clears it. */
    suspend fun updateHighlight(token: String, id: Long, patch: RwHighlightPatch) {
        val body = buildJsonObject {
            patch.text?.let { put("text", it) }
            patch.note?.let { put("note", it) }
            patch.location?.let { put("location", it) }
            patch.color?.let { put("color", it) }
        }
        send(token, url("highlights/$id/"), HttpMethod.Patch, body)
    }

    /** Deletes a highlight; one Readwise no longer has counts as deleted. */
    suspend fun deleteHighlight(token: String, id: Long) {
        try {
            send(token, url("highlights/$id/"), HttpMethod.Delete)
        } catch (e: ReadwiseApiException) {
            if (e.status != 404) throw e
        }
    }

    /** Sets a book's cover from a picture as a data URI (`data:image/jpeg;base64,…`). */
    suspend fun setBookCover(token: String, bookId: Long, dataUri: String) {
        send(token, url("books/$bookId/"), HttpMethod.Patch, buildJsonObject { put("cover_image", dataUri) })
    }

    private fun url(path: String): String = baseUrl().trimEnd('/') + "/" + path

    /**
     * One request. Returns the JSON body (null for an empty answer, like a 204). Turns 401/403
     * into [ReadwiseAuthException] and anything else that failed into [ReadwiseApiException],
     * with `Retry-After` for a 429.
     */
    private suspend fun send(token: String, url: String, method: HttpMethod = HttpMethod.Get, body: JsonObject? = null): JsonElement? {
        val response = client.request(url) {
            expectSuccess = false
            this.method = method
            headers.append(HttpHeaders.Authorization, "Token $token")
            headers.append(HttpHeaders.Accept, "application/json")
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }
        val status = response.status.value
        val text = runCatching { response.bodyAsText() }.getOrNull()
        if (response.status.isSuccess()) {
            return text?.takeIf { it.isNotBlank() }?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
        }
        val detail = text?.let(::detailOf)
        when (status) {
            401, 403 -> throw ReadwiseAuthException(detail ?: "Readwise turned down the token")
            429 -> throw ReadwiseApiException(
                429,
                "Readwise is busy: try again in a minute",
                retryAfterSeconds = readwiseRetryAfter(response.headers[HttpHeaders.RetryAfter]),
            )
            else -> throw ReadwiseApiException(status, detail ?: "Readwise didn't answer (HTTP $status)")
        }
    }

    private fun detailOf(text: String): String? =
        (runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject)?.get("detail")
            ?.let { it as? JsonPrimitive }?.takeUnless { it is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }

    private companion object {
        /** A book's list stops after this many pages of 1,000. */
        const val MAX_PAGES = 10
        val ListSerializer = kotlinx.serialization.builtins.ListSerializer(RwNewHighlight.serializer())
    }
}

object Readwise {
    const val API_URL = "https://readwise.io/api/v2/"

    /** Where a signed-in reader finds their access token. */
    const val TOKEN_URL = "https://readwise.io/access_token"

    /** Your books in Readwise. */
    const val BOOKS_URL = "https://readwise.io/books"

    /** How Readwise names where highlights came from: 3 to 64 characters, no spaces. */
    const val SOURCE_TYPE = "dexxicon_reader"

    /** Readwise's own colours for highlights. */
    val COLORS = setOf("yellow", "blue", "pink", "orange", "green", "purple")

    const val MAX_TEXT = 8191
    const val MAX_NOTE = 8191
    const val MAX_TITLE = 511
    const val MAX_AUTHOR = 1024

    /** A book's page in Readwise. */
    fun bookUrl(id: Long): String = "https://readwise.io/bookreview/$id"
}

/** Readwise turned the token down (401 or 403): it was changed or removed on readwise.io. */
class ReadwiseAuthException(message: String) : Exception(message)

/** Readwise answered with an error. [status] is the HTTP status. */
class ReadwiseApiException(val status: Int?, message: String, val retryAfterSeconds: Int? = null) : Exception(message)

/** One highlight to make, as `POST highlights/` takes it. */
@Serializable
data class RwNewHighlight(
    val text: String,
    val title: String? = null,
    val author: String? = null,
    @SerialName("source_type") val sourceType: String? = null,
    val category: String? = null,
    val note: String? = null,
    val location: Int? = null,
    @SerialName("location_type") val locationType: String? = null,
    @SerialName("highlighted_at") val highlightedAt: String? = null,
    @SerialName("highlight_url") val highlightUrl: String? = null,
)

/** A book in `POST highlights/`'s answer: its id, and the highlights made or changed in it. */
@Serializable
data class RwBookResult(
    val id: Long = 0,
    val title: String? = null,
    val author: String? = null,
    @SerialName("modified_highlights") val modifiedHighlights: List<Long> = emptyList(),
)

/** A highlight as `GET highlights/` lists it. [url] is the `highlight_url` it was made with. */
@Serializable
data class RwHighlight(
    val id: Long = 0,
    val text: String = "",
    val note: String? = null,
    val url: String? = null,
    @SerialName("book_id") val bookId: Long? = null,
)

/** What `PATCH highlights/<id>/` changes; nulls are left as they are. */
data class RwHighlightPatch(
    val text: String? = null,
    val note: String? = null,
    val location: Int? = null,
    val color: String? = null,
)

/** Seconds from `Retry-After`; a fraction rounds up. */
internal fun readwiseRetryAfter(value: String?): Int? =
    value?.trim()?.toDoubleOrNull()?.takeIf { it >= 0 }?.let { ceil(it).toInt() }
