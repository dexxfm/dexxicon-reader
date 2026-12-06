package net.dexxicon.reader.core.serverapi.hardcover

import io.ktor.client.HttpClient
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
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
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.dexxicon.reader.core.network.apiResponse

/**
 * issue #568 — Hardcover's GraphQL API (Hasura), signed in as the user with their OAuth token.
 *
 * Limits: 60 requests a minute (burst 10) and 5,000 a day, where **each top-level field
 * counts as one** — so every query here asks for one top-level field. Search times out after
 * 2 s on Hardcover's side.
 *
 * Status ids: 1 Want to Read, 2 Currently Reading, 3 Read, 4 Paused, 5 Did Not Finish,
 * 6 Ignored. Ratings are numbers in half stars (4.5).
 */
class HardcoverApi(
    private val client: HttpClient,
    private val url: String = HardcoverOAuth.GRAPHQL_URL,
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    /** The signed-in user. */
    suspend fun me(token: String): HardcoverUser {
        val data = query(token, "query { me { id username name image { url } } }")
        return json.decodeFromJsonElement(data.getValue("me").jsonArray.first())
    }

    /** Editions with one of these ISBNs (13 or 10 digits), with their book. */
    suspend fun editionsByIsbn(token: String, isbns: List<String>): List<HardcoverEdition> {
        if (isbns.isEmpty()) return emptyList()
        val data = query(
            token,
            """
            query(${'$'}isbns: [String!]) {
              editions(where: {_or: [{isbn_13: {_in: ${'$'}isbns}}, {isbn_10: {_in: ${'$'}isbns}}]}, limit: 5) {
                id book_id pages audio_seconds
                book { id slug title users_count }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("isbns", JsonArray(isbns.map(::JsonPrimitive))) },
        )
        return json.decodeFromJsonElement(data.getValue("editions"))
    }

    /** Hardcover's book search (Typesense under the hood). */
    suspend fun searchBooks(token: String, text: String, perPage: Int = 10): List<HardcoverSearchHit> {
        val data = query(
            token,
            """
            query(${'$'}q: String!, ${'$'}n: Int!) {
              search(query: ${'$'}q, query_type: "Book", per_page: ${'$'}n, page: 1) { results }
            }
            """.trimIndent(),
            buildJsonObject { put("q", text); put("n", perPage) },
        )
        val hits = (data["search"] as? JsonObject)?.get("results")?.let { it as? JsonObject }
            ?.get("hits") as? JsonArray ?: return emptyList()
        return hits.mapNotNull { hit ->
            val doc = (hit as? JsonObject)?.get("document") as? JsonObject ?: return@mapNotNull null
            val id = doc["id"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: return@mapNotNull null
            HardcoverSearchHit(
                bookId = id,
                title = doc.string("title").orEmpty(),
                authors = (doc["author_names"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
                slug = doc.string("slug"),
                releaseYear = (doc["release_year"] as? JsonPrimitive)?.intOrNull,
                pages = (doc["pages"] as? JsonPrimitive)?.intOrNull,
                usersCount = (doc["users_count"] as? JsonPrimitive)?.intOrNull ?: 0,
                imageUrl = (doc["image"] as? JsonObject)?.string("url"),
            )
        }
    }

    /** One book's catalogue entry. */
    suspend fun book(token: String, bookId: Int): HardcoverBook? {
        val data = query(
            token,
            """
            query(${'$'}id: Int!) {
              books(where: {id: {_eq: ${'$'}id}}, limit: 1) {
                id slug title pages rating ratings_count users_count reviews_count
                default_audio_edition { id audio_seconds }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("id", bookId) },
        )
        return json.decodeFromJsonElement<List<HardcoverBook>>(data.getValue("books")).firstOrNull()
    }

    /** Your entry for [bookId] in your Hardcover library, if any, with your reads. */
    suspend fun myUserBook(token: String, bookId: Int): HardcoverUserBook? {
        val data = query(
            token,
            """
            query(${'$'}b: Int!) {
              me {
                user_books(where: {book_id: {_eq: ${'$'}b}}, limit: 1) {
                  id book_id edition_id status_id rating review_raw has_review
                  user_book_reads(order_by: {id: desc}, limit: 1) {
                    id started_at finished_at progress progress_pages progress_seconds edition_id
                  }
                }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("b", bookId) },
        )
        val me = data.getValue("me").jsonArray.firstOrNull()?.jsonObject ?: return null
        return json.decodeFromJsonElement<List<HardcoverUserBook>>(me.getValue("user_books")).firstOrNull()
    }

    /** Adds [bookId] to your library. [fields] are `UserBookCreateInput` fields. Returns its id. */
    suspend fun insertUserBook(token: String, bookId: Int, fields: JsonObject): Int {
        val data = query(
            token,
            """
            mutation(${'$'}o: UserBookCreateInput!) { insert_user_book(object: ${'$'}o) { id error } }
            """.trimIndent(),
            buildJsonObject { put("o", JsonObject(fields + ("book_id" to JsonPrimitive(bookId)))) },
        )
        return idOf(data, "insert_user_book")
    }

    /** Changes your library entry [userBookId]. [fields] are `UserBookUpdateInput` fields. */
    suspend fun updateUserBook(token: String, userBookId: Int, fields: JsonObject) {
        val data = query(
            token,
            """
            mutation(${'$'}id: Int!, ${'$'}o: UserBookUpdateInput!) { update_user_book(id: ${'$'}id, object: ${'$'}o) { id error } }
            """.trimIndent(),
            buildJsonObject { put("id", userBookId); put("o", fields) },
        )
        idOf(data, "update_user_book")
    }

    /** Adds a read (a "dates read" row) to [userBookId]. [fields] are `DatesReadInput` fields. */
    suspend fun insertRead(token: String, userBookId: Int, fields: JsonObject) {
        val data = query(
            token,
            """
            mutation(${'$'}id: Int!, ${'$'}r: DatesReadInput!) { insert_user_book_read(user_book_id: ${'$'}id, user_book_read: ${'$'}r) { id error } }
            """.trimIndent(),
            buildJsonObject { put("id", userBookId); put("r", fields) },
        )
        idOf(data, "insert_user_book_read")
    }

    /** Changes the read [readId]. */
    suspend fun updateRead(token: String, readId: Int, fields: JsonObject) {
        val data = query(
            token,
            """
            mutation(${'$'}id: Int!, ${'$'}r: DatesReadInput!) { update_user_book_read(id: ${'$'}id, object: ${'$'}r) { id error } }
            """.trimIndent(),
            buildJsonObject { put("id", readId); put("r", fields) },
        )
        idOf(data, "update_user_book_read")
    }

    /** Removes your library entry [userBookId] (only used to put a test book back). */
    suspend fun deleteUserBook(token: String, userBookId: Int) {
        query(
            token,
            "mutation(${'$'}id: Int!) { delete_user_book(id: ${'$'}id) { id } }",
            buildJsonObject { put("id", userBookId) },
        )
    }

    /** The [limit] most-liked reviews of [bookId], by anyone. */
    suspend fun topReviews(token: String, bookId: Int, limit: Int = 5): List<HardcoverReview> {
        val data = query(
            token,
            """
            query(${'$'}b: Int!, ${'$'}n: Int!) {
              user_books(
                where: {book_id: {_eq: ${'$'}b}, has_review: {_eq: true}}
                order_by: {likes_count: desc}
                limit: ${'$'}n
              ) {
                id rating likes_count reviewed_at review_has_spoilers review_raw
                user { username name image { url } }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("b", bookId); put("n", limit) },
        )
        return json.decodeFromJsonElement(data.getValue("user_books"))
    }

    /** Your reading goals, newest first. */
    suspend fun goals(token: String): List<HardcoverGoal> {
        val data = query(
            token,
            """
            query {
              me {
                goals(where: {archived: {_eq: false}}, order_by: {end_date: asc}, limit: 10) {
                  id goal metric conditions description start_date end_date progress state
                }
              }
            }
            """.trimIndent(),
        )
        val me = data.getValue("me").jsonArray.firstOrNull()?.jsonObject ?: return emptyList()
        return json.decodeFromJsonElement(me.getValue("goals"))
    }

    private fun idOf(data: JsonObject, field: String): Int {
        val result = data[field] as? JsonObject ?: throw HardcoverApiException("$field returned nothing")
        result.string("error")?.let { throw HardcoverApiException(it) }
        return (result["id"] as? JsonPrimitive)?.intOrNull ?: throw HardcoverApiException("$field returned no id")
    }

    /** Runs one GraphQL operation; returns its `data`, or throws on `errors`. */
    suspend fun query(token: String, query: String, variables: JsonObject? = null): JsonObject {
        val response = client.apiResponse<JsonObject>(url) {
            method = HttpMethod.Post
            headers.append("Authorization", "Bearer $token")
            headers.append("User-Agent", USER_AGENT_VALUE)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("query", query)
                if (variables != null) put("variables", variables)
            })
        }
        if (response.code() == 401 || response.code() == 403) throw HardcoverAuthException("Hardcover sign-in expired")
        if (response.code() == 429) throw HardcoverApiException("Hardcover is busy — try again in a minute", status = 429)
        val body = response.body() ?: throw HardcoverApiException("Hardcover didn't answer (HTTP ${response.code()})", status = response.code())
        (body["errors"] as? JsonArray)?.takeIf { it.isNotEmpty() }?.let { errors ->
            val first = errors.first() as? JsonObject
            val message = first?.string("message") ?: "Hardcover error"
            val code = ((first?.get("extensions") as? JsonObject)?.string("code")).orEmpty()
            if (code == "invalid-jwt" || code == "access-denied" || "JWT" in message) {
                throw HardcoverAuthException(message)
            }
            throw HardcoverApiException(message)
        }
        return body["data"] as? JsonObject ?: throw HardcoverApiException("Hardcover sent no data")
    }

    companion object {
        /** Hardcover asks API clients to say who they are. */
        const val USER_AGENT_VALUE = "DexxiconReader (+https://dexxfm.app)"
    }
}

/** Hardcover answered but didn't do it: [status] is the HTTP status when that was the trouble
 *  (429 for its request limit), null for a GraphQL error in an HTTP 200. */
class HardcoverApiException(message: String, val status: Int? = null) : Exception(message)

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

@Serializable
data class HardcoverImage(val url: String? = null)

@Serializable
data class HardcoverUser(
    val id: Int,
    val username: String,
    val name: String? = null,
    val image: HardcoverImage? = null,
)

@Serializable
data class HardcoverBookRef(
    val id: Int,
    val slug: String? = null,
    val title: String? = null,
    @SerialName("users_count") val usersCount: Int? = null,
)

@Serializable
data class HardcoverEdition(
    val id: Int,
    @SerialName("book_id") val bookId: Int,
    val pages: Int? = null,
    @SerialName("audio_seconds") val audioSeconds: Int? = null,
    val book: HardcoverBookRef? = null,
)

@Serializable
data class HardcoverAudioEdition(
    val id: Int,
    @SerialName("audio_seconds") val audioSeconds: Int? = null,
)

@Serializable
data class HardcoverBook(
    val id: Int,
    val slug: String? = null,
    val title: String? = null,
    val pages: Int? = null,
    val rating: Double? = null,
    @SerialName("ratings_count") val ratingsCount: Int? = null,
    @SerialName("users_count") val usersCount: Int? = null,
    @SerialName("reviews_count") val reviewsCount: Int? = null,
    @SerialName("default_audio_edition") val defaultAudioEdition: HardcoverAudioEdition? = null,
)

data class HardcoverSearchHit(
    val bookId: Int,
    val title: String,
    val authors: List<String>,
    val slug: String?,
    val releaseYear: Int?,
    val pages: Int?,
    val usersCount: Int,
    val imageUrl: String?,
)

@Serializable
data class HardcoverRead(
    val id: Int,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("finished_at") val finishedAt: String? = null,
    val progress: Double? = null,
    @SerialName("progress_pages") val progressPages: Int? = null,
    @SerialName("progress_seconds") val progressSeconds: Int? = null,
    @SerialName("edition_id") val editionId: Int? = null,
)

@Serializable
data class HardcoverUserBook(
    val id: Int,
    @SerialName("book_id") val bookId: Int,
    @SerialName("edition_id") val editionId: Int? = null,
    @SerialName("status_id") val statusId: Int? = null,
    val rating: Double? = null,
    @SerialName("review_raw") val reviewRaw: String? = null,
    @SerialName("has_review") val hasReview: Boolean? = null,
    @SerialName("user_book_reads") val reads: List<HardcoverRead> = emptyList(),
)

@Serializable
data class HardcoverReviewer(
    val username: String? = null,
    val name: String? = null,
    val image: HardcoverImage? = null,
)

@Serializable
data class HardcoverReview(
    val id: Int,
    val rating: Double? = null,
    @SerialName("likes_count") val likesCount: Int = 0,
    @SerialName("reviewed_at") val reviewedAt: String? = null,
    @SerialName("review_has_spoilers") val hasSpoilers: Boolean = false,
    @SerialName("review_raw") val text: String? = null,
    val user: HardcoverReviewer? = null,
)

@Serializable
data class HardcoverGoal(
    val id: Int,
    val goal: Int = 0,
    val metric: String? = null,
    val conditions: JsonElement? = null,
    val description: String? = null,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    val progress: Double = 0.0,
    val state: String? = null,
) {
    /** 1 Read, 2 Listened, 3 Both, 4 Ebook — Hardcover's reading-format filter, if set. */
    val readingFormatId: Int?
        get() = ((conditions as? JsonObject)?.get("readingFormatId") as? JsonPrimitive)?.intOrNull
}

/** `numeric` fields may come back as numbers or strings. */
internal fun JsonPrimitive.asDouble(): Double? = doubleOrNull ?: contentOrNull?.toDoubleOrNull()
