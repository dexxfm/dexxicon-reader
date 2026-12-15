package net.dexxicon.reader.core.serverapi.browse

import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import io.ktor.http.encodeURLPathPart
import net.dexxicon.reader.core.network.NO_AUTH_HEADER

/**
 * issue #354 — Storyteller (2.x, its `/api/v2`; checked against the 2.14.23 source and server).
 * Storyteller turns an ebook and its audiobook into a read-along EPUB; each "book" can hold any of
 * the three files.
 *
 *   GET  /opds/auth/auth.json             the OPDS sign-in document, no sign-in needed (Add server's check)
 *   POST /api/v2/token                    the sign-in (NativeAuthApi.storytellerToken)
 *   GET  /api/v2/books                    every book the account can see, with its files, status
 *                                         and position (no paging, no search)
 *   GET  /api/v2/books/{uuid}             one book, the same shape
 *   GET  /api/v2/books/{uuid}/cover       its cover
 *   GET  /api/v2/books/{uuid}/files?format=ebook|readaloud|audiobook   a file, with range requests
 *   GET  /api/v2/books/{uuid}/listen/manifest.json   an audiobook's Readium manifest: its tracks
 *                                         (durations) and chapters (`track#t=seconds`), as the web player
 *   GET  /api/v2/books/{uuid}/listen/{track}          one track, with range requests (issue #529)
 *   GET/POST /api/v2/books/{uuid}/positions   `{locator, timestamp}`: a Readium locator and epoch ms
 *   PUT  /api/v2/books/{uuid}/status      `{status: <status uuid>}`
 *   GET  /api/v2/statuses                 the statuses: "To read" (every book's default), "Reading", "Read"
 *   GET  /api/v2/collections              the collections the account can see
 *   POST /api/v2/collections              a new one (`collectionCreate`)
 *   POST/DELETE /api/v2/collections/books   `{collections, books}`: add, take out (`bookUpdate`)
 *   GET/PUT/DELETE /api/v2/collections/{uuid}   one collection with its `users`; change; delete
 *                                         (`bookUpdate`, issue #743)
 *   GET  /api/v2/user                     the account and its permissions
 *
 * Traps:
 *  - The token is a session id that lasts 30 days. There is no refresh; the app signs in again.
 *    `expires_in` is miscalculated by the server (milliseconds times 1000), so it's not used.
 *  - A position write older than the stored one is a 409; the server's is newer, so a pull
 *    takes it. A write also moves the status: "To read" becomes "Reading", and 98% makes it "Read".
 *  - The positions route takes only a bearer token; HTTP Basic (which OPDS uses) gets a 401.
 *  - SQLite booleans come back as 0 or 1, and a nested locator may come back as a JSON string.
 *  - `files?format=audiobook` is a zip of every track when there's more than one, built anew for
 *    each request: no good to stream from. `listen/` serves the tracks one by one instead; a lone
 *    m4b is cut into its chapters there (on first ask).
 */
class StorytellerApi(private val client: HttpClient) {

    /** The OPDS sign-in document, asked without credentials: anything that isn't Storyteller fails here. */
    suspend fun authDocument(url: String): StorytellerAuthDocument =
        LENIENT.decodeFromString(
            StorytellerAuthDocument.serializer(),
            client.get(url) { header(NO_AUTH_HEADER, "1") }.bodyAsText(),
        )

    suspend fun books(url: String): List<StorytellerBook> = get(url, ListSerializer(StorytellerBook.serializer()))

    suspend fun book(url: String): StorytellerBook = get(url, StorytellerBook.serializer())

    suspend fun collections(url: String): List<StorytellerCollection> =
        get(url, ListSerializer(StorytellerCollection.serializer()))

    /** issue #732 — the signed-in account, for what it may change. */
    suspend fun user(url: String): StorytellerUser = get(url, StorytellerUser.serializer())

    /** issue #732 — `POST` / `DELETE /api/v2/collections/books`: puts a book in a collection, or takes it out. */
    suspend fun addToCollection(url: String, collectionUuid: String, bookUuid: String) {
        client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(membership(collectionUuid, bookUuid))
        }
    }

    suspend fun removeFromCollection(url: String, collectionUuid: String, bookUuid: String) {
        client.delete(url) {
            contentType(ContentType.Application.Json)
            setBody(membership(collectionUuid, bookUuid))
        }
    }

    private fun membership(collectionUuid: String, bookUuid: String): String = buildJsonObject {
        put("collections", buildJsonArray { add(collectionUuid) })
        put("books", buildJsonArray { add(bookUuid) })
    }.toString()

    /** issue #731 — a new collection only this account sees; a name already used is a 409. */
    suspend fun createCollection(url: String, name: String): StorytellerCollection {
        val response = client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("name", name)
                    put("description", "")
                    put("public", false)
                }.toString(),
            )
        }
        return LENIENT.decodeFromString(StorytellerCollection.serializer(), response.bodyAsText())
    }

    /** issue #743 — one collection, with the accounts it's shared with (`users`). */
    suspend fun collection(url: String): StorytellerCollection = get(url, StorytellerCollection.serializer())

    /**
     * issue #743 — `PUT /api/v2/collections/{uuid}`. The server sets who shares a private one to
     * [users] plus this account, so they're sent as they were; a public one is left alone.
     * A name already used is a 409 (2.14 doesn't catch it, and answers 500).
     */
    suspend fun renameCollection(url: String, name: String, users: List<String>?) {
        client.put(url) {
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("name", name)
                    users?.let { ids -> put("users", buildJsonArray { ids.forEach { add(it) } }) }
                }.toString(),
            )
        }
    }

    /** issue #743 — `DELETE /api/v2/collections/{uuid}` (a 204): the books stay. */
    suspend fun deleteCollection(url: String) {
        client.delete(url)
    }

    suspend fun statuses(url: String): List<StorytellerStatus> = get(url, ListSerializer(StorytellerStatus.serializer()))

    suspend fun setStatus(url: String, statusUuid: String) {
        client.put(url) {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("status", statusUuid) }.toString())
        }
    }

    /**
     * Stores [locator] as of [timestampMillis]. False when the server already holds a later one
     * (a 409): nothing was written, and the server's is the newer.
     */
    suspend fun savePosition(url: String, locator: JsonObject, timestampMillis: Long): Boolean = try {
        client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("locator", locator)
                    put("timestamp", timestampMillis)
                }.toString(),
            )
        }
        true
    } catch (e: ResponseException) {
        if (e.response.status == HttpStatusCode.Conflict) false else throw e
    }

    /** issue #529 — an audiobook's tracks and chapters (`listen/manifest.json`). */
    suspend fun audiobookManifest(url: String): StorytellerAudioManifest = get(url, StorytellerAudioManifest.serializer())

    private suspend fun <T> get(url: String, serializer: KSerializer<T>): T =
        LENIENT.decodeFromString(serializer, client.get(url).bodyAsText())

    companion object {
        const val AUTH_DOCUMENT_PATH = "/opds/auth/auth.json"
        const val BOOKS_PATH = "/api/v2/books"
        const val COLLECTIONS_PATH = "/api/v2/collections"
        const val COLLECTION_BOOKS_PATH = "/api/v2/collections/books"
        const val USER_PATH = "/api/v2/user"
        const val STATUSES_PATH = "/api/v2/statuses"

        /** The logo Storyteller's sign-in document links: what tells it apart from other OPDS servers. */
        const val LOGO_HREF = "/Storyteller_Logo.png"

        fun bookPath(uuid: String) = "$BOOKS_PATH/$uuid"
        fun positionsPath(uuid: String) = "$BOOKS_PATH/$uuid/positions"
        fun statusPath(uuid: String) = "$BOOKS_PATH/$uuid/status"
        fun coverPath(uuid: String) = "$BOOKS_PATH/$uuid/cover"
        fun filePath(uuid: String, format: String) = "$BOOKS_PATH/$uuid/files?format=$format"
        fun listenManifestPath(uuid: String) = "$BOOKS_PATH/$uuid/listen/manifest.json"

        /** One track of the audiobook, by its manifest `href` (a path in the book's folder). */
        fun listenTrackPath(uuid: String, href: String) =
            "$BOOKS_PATH/$uuid/listen/" + href.trimStart('/').split('/').joinToString("/") { it.encodeURLPathPart() }

        private val LENIENT = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true; isLenient = true }

        /** A locator that may have come back as an object or as JSON text (see the class doc). */
        fun locatorObject(element: JsonElement?): JsonObject? = when (element) {
            is JsonObject -> element
            is JsonPrimitive -> element.contentOrNull?.let { text ->
                runCatching { LENIENT.parseToJsonElement(text) as? JsonObject }.getOrNull()
            }
            else -> null
        }

        /** A SQLite boolean: `true`/`false`, or 1/0. */
        fun flag(element: JsonElement?): Boolean = (element as? JsonPrimitive)?.let {
            it.booleanOrNull ?: it.doubleOrNull?.let { n -> n != 0.0 }
        } ?: false
    }
}

/** The OPDS authentication document: [title] is the library's name ("Storyteller" unless renamed). */
@Serializable
data class StorytellerAuthDocument(
    val id: String? = null,
    val title: String? = null,
    val links: List<StorytellerLink> = emptyList(),
) {
    val isStoryteller: Boolean
        get() = links.any { it.href.endsWith(StorytellerApi.LOGO_HREF) } ||
            (id == StorytellerApi.AUTH_DOCUMENT_PATH && title != null)
}

@Serializable
data class StorytellerLink(val rel: String? = null, val href: String = "")

@Serializable
data class StorytellerBook(
    val uuid: String,
    val title: String = "",
    val subtitle: String? = null,
    val description: String? = null,
    val language: String? = null,
    val publicationDate: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val authors: List<StorytellerCreator> = emptyList(),
    val narrators: List<StorytellerCreator> = emptyList(),
    val series: List<StorytellerSeriesRef> = emptyList(),
    val tags: List<StorytellerNamed> = emptyList(),
    val collections: List<StorytellerNamed> = emptyList(),
    val status: StorytellerStatus? = null,
    val position: StorytellerPosition? = null,
    val ebook: StorytellerFile? = null,
    val audiobook: StorytellerFile? = null,
    val readaloud: StorytellerFile? = null,
)

@Serializable
data class StorytellerCreator(val uuid: String? = null, val name: String = "")

@Serializable
data class StorytellerSeriesRef(
    val uuid: String,
    val name: String = "",
    val position: Double? = null,
    val featured: JsonElement? = null,
)

@Serializable
data class StorytellerNamed(val uuid: String, val name: String = "")

@Serializable
data class StorytellerCollection(
    val uuid: String,
    val name: String = "",
    val description: String? = null,
    /** issue #743 — seen by every account; SQLite sends it as 0 or 1. */
    @SerialName("public") val publicFlag: JsonPrimitive? = null,
    /** issue #743 — who it's shared with, in the answer about one collection. */
    val users: List<StorytellerUserRef> = emptyList(),
) {
    val isPublic: Boolean get() = publicFlag?.contentOrNull.let { it == "true" || it == "1" }
}

@Serializable
data class StorytellerUserRef(val id: String)

@Serializable
data class StorytellerUser(
    /** issue #743 — the account's own id, left out of a collection's `users` (the server adds it). */
    val id: String? = null,
    val permissions: Map<String, JsonElement> = emptyMap(),
) {
    /** Whether the account has [permission]; true and false may come as 1 and 0. */
    fun may(permission: String): Boolean =
        (permissions[permission] as? JsonPrimitive)?.contentOrNull.let { it == "true" || it == "1" }
}

@Serializable
data class StorytellerStatus(val uuid: String, val name: String = "")

@Serializable
data class StorytellerPosition(
    val locator: JsonElement? = null,
    /** Epoch millis. */
    val timestamp: Double? = null,
)

/** One of a book's files. A readaloud has no [filepath] until it has been aligned. */
@Serializable
data class StorytellerFile(
    val uuid: String? = null,
    val filepath: String? = null,
    val missing: JsonElement? = null,
    val fileSize: Long? = null,
    val pageCount: Int? = null,
    /** Seconds, for an audiobook or a readaloud. */
    val duration: Double? = null,
    /** A readaloud's alignment state, e.g. `ALIGNED`. */
    val status: String? = null,
) {
    /** There, and openable: on disk (not flagged missing) and, for a readaloud, aligned. */
    val usable: Boolean get() = !filepath.isNullOrBlank() && !StorytellerApi.flag(missing)
}

/** issue #529 — a Readium audiobook manifest as Storyteller's `listen/manifest.json` writes it. */
@Serializable
data class StorytellerAudioManifest(
    val metadata: StorytellerAudioMetadata = StorytellerAudioMetadata(),
    val readingOrder: List<StorytellerAudioLink> = emptyList(),
    val toc: List<StorytellerAudioLink> = emptyList(),
)

@Serializable
data class StorytellerAudioMetadata(val duration: Double? = null)

@Serializable
data class StorytellerAudioLink(
    val href: String,
    val type: String? = null,
    /** Seconds. */
    val duration: Double? = null,
    val title: String? = null,
    val children: List<StorytellerAudioLink> = emptyList(),
)
