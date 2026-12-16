package net.dexxicon.reader.core.serverapi.browse

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * issue #352 — Audiobookshelf's REST API (a bearer token, which the auth plugin adds for a
 * saved server). Shapes follow the server's own source at v2.38.0.
 *
 *   GET /status                                   signed-out: `{app: "audiobookshelf", …}`
 *   GET /api/libraries                            libraries (`mediaType` "book" or "podcast")
 *   GET /api/libraries/{id}/items?limit=&page=&sort=&desc=&filter=&minified=1
 *        `filter` is `<group>.<base64 value>`, e.g. `series.<id>` or `ebooks.<"ebook">`
 *   GET /api/libraries/{id}/search?q=&limit=      matches by book and by series, one page
 *   GET /api/libraries/{id}/series?limit=&page=&sort=name   series with their books
 *   GET /api/libraries/{id}/collections           collections of books
 *   GET /api/collections/{id}                     one collection
 *   POST /api/collections                         a new one, with its first book (issue #731)
 *   POST /api/collections/{id}/book, DELETE /api/collections/{id}/book/{itemId}   add, take out (issue #732)
 *   GET /api/items/{id}?expanded=1&include=progress   full detail: tracks, chapters, ebook file
 *   GET /api/me                                   the account, with all its media progress
 *   GET /api/me/items-in-progress?limit=          what "Continue" shows
 * Covers: /api/items/{id}/cover (no sign-in needed). The ebook is /api/items/{id}/ebook; each
 * audio file is the track's `contentUrl`. Both honour HTTP range requests.
 */
class AudiobookshelfBrowseApi(private val client: HttpClient) {

    suspend fun status(url: String): AbsStatus = client.get(url).body()

    suspend fun libraries(url: String): AbsLibraries = client.get(url).body()

    suspend fun items(url: String): AbsItemPage = client.get(url).body()

    suspend fun item(url: String): AbsItem = client.get(url).body()

    suspend fun search(url: String): AbsSearchResult = client.get(url).body()

    suspend fun seriesPage(url: String): AbsSeriesPage = client.get(url).body()

    suspend fun collections(url: String): AbsCollectionPage = client.get(url).body()

    suspend fun collection(url: String): AbsCollection = client.get(url).body()

    /** issue #732 — puts a library item in a collection (a 400 if it's there already). */
    suspend fun addToCollection(url: String, itemId: String) {
        client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("id", itemId) })
        }
    }

    suspend fun removeFromCollection(url: String) {
        client.delete(url)
    }

    /** issue #731 — a new collection in one library, with its first book: the server makes no empty one. */
    suspend fun createCollection(url: String, name: String, libraryId: String, itemId: String): AbsCollection =
        client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("name", name)
                    put("libraryId", libraryId)
                    put("books", buildJsonArray { add(itemId) })
                },
            )
        }.body()

    /** issue #743 — `PATCH /api/collections/{id}` `{name}`, with the "update" permission. */
    suspend fun renameCollection(url: String, name: String) {
        client.patch(url) {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("name", name) })
        }
    }

    /** issue #743 — `DELETE /api/collections/{id}`, with the "delete" permission: the items stay. */
    suspend fun deleteCollection(url: String) {
        client.delete(url)
    }

    suspend fun me(url: String): AbsMe = client.get(url).body()

    suspend fun itemsInProgress(url: String): AbsItemsInProgress = client.get(url).body()
}

@Serializable
data class AbsStatus(
    val app: String? = null,
    val serverVersion: String? = null,
    val isInit: Boolean = true,
    /** `local` (username and password) and/or `openid` (single sign-on). */
    val authMethods: List<String> = emptyList(),
)

@Serializable
data class AbsLibraries(val libraries: List<AbsLibrary> = emptyList())

@Serializable
data class AbsLibrary(
    val id: String,
    val name: String = "",
    val mediaType: String? = null,
)

@Serializable
data class AbsItemPage(
    val results: List<AbsItem> = emptyList(),
    val total: Int = 0,
    val limit: Int = 0,
    val page: Int = 0,
)

/** A library item, in either the list ("minified") or the detail ("expanded") shape. */
@Serializable
data class AbsItem(
    val id: String,
    val libraryId: String? = null,
    val mediaType: String? = null,
    val addedAt: Long? = null,
    val media: AbsMedia = AbsMedia(),
    val userMediaProgress: AbsMediaProgress? = null,
)

@Serializable
data class AbsMedia(
    val metadata: AbsMetadata = AbsMetadata(),
    val duration: Double? = null,
    val size: Long? = null,
    /** List shape only: how many audio files play. */
    val numTracks: Int? = null,
    /** List shape only. */
    val ebookFormat: String? = null,
    /** Detail shape only. */
    val tracks: List<AbsTrack> = emptyList(),
    val chapters: List<AbsChapter> = emptyList(),
    val ebookFile: AbsEbookFile? = null,
)

@Serializable
data class AbsMetadata(
    val title: String? = null,
    /** Detail shape: `[{id, name}]`. */
    val authors: List<AbsNamed> = emptyList(),
    /** Both shapes: every author, comma-separated. */
    val authorName: String? = null,
    val narrators: List<String> = emptyList(),
    val narratorName: String? = null,
    /**
     * Detail shape: `[{id, name, sequence}]`. A list filtered by a series sends that one series
     * as a single object; other lists leave it out.
     */
    val series: JsonElement? = null,
    /** Both shapes: `"Name #2, Other"`. */
    val seriesName: String? = null,
    val description: String? = null,
    val descriptionPlain: String? = null,
    val publisher: String? = null,
    val publishedYear: String? = null,
    val publishedDate: String? = null,
    val language: String? = null,
    val isbn: String? = null,
    val genres: List<String> = emptyList(),
)

@Serializable
data class AbsNamed(val id: String? = null, val name: String = "")

@Serializable
data class AbsTrack(
    val ino: String? = null,
    val index: Int? = null,
    val startOffset: Double = 0.0,
    val duration: Double = 0.0,
    /** Relative to the server, e.g. `/api/items/{item}/file/{ino}`. */
    val contentUrl: String? = null,
    val mimeType: String? = null,
    val metadata: AbsFileMetadata? = null,
)

@Serializable
data class AbsFileMetadata(
    val filename: String? = null,
    val ext: String? = null,
    val size: Long? = null,
)

@Serializable
data class AbsChapter(
    val title: String? = null,
    /** Seconds from the start of the whole book. */
    val start: Double = 0.0,
)

@Serializable
data class AbsEbookFile(
    val ino: String? = null,
    val ebookFormat: String? = null,
    val metadata: AbsFileMetadata? = null,
)

/** One user's place in one item: listening and reading are kept side by side. */
@Serializable
data class AbsMediaProgress(
    val id: String? = null,
    val libraryItemId: String? = null,
    val episodeId: String? = null,
    val duration: Double? = null,
    /** Listening: share of the book, 0–1. */
    val progress: Double? = null,
    /** Listening: seconds from the start of the whole book. */
    val currentTime: Double? = null,
    val isFinished: Boolean = false,
    /** Reading: an EPUB CFI, or a PDF/comic page number (a string or a number). */
    val ebookLocation: JsonPrimitive? = null,
    /** Reading: share of the book, 0–1. */
    val ebookProgress: Double? = null,
    /** Epoch millis. */
    val lastUpdate: Long? = null,
)

@Serializable
data class AbsSearchResult(
    val book: List<AbsBookMatch> = emptyList(),
    val series: List<AbsSeriesMatch> = emptyList(),
)

@Serializable
data class AbsBookMatch(val libraryItem: AbsItem)

@Serializable
data class AbsSeriesMatch(
    val series: AbsNamed,
    val books: List<AbsItem> = emptyList(),
)

@Serializable
data class AbsSeriesPage(
    val results: List<AbsSeries> = emptyList(),
    val total: Int = 0,
)

@Serializable
data class AbsSeries(
    val id: String,
    val name: String = "",
    val books: List<AbsItem> = emptyList(),
)

@Serializable
data class AbsCollectionPage(val results: List<AbsCollection> = emptyList())

@Serializable
data class AbsCollection(
    val id: String,
    val name: String = "",
    val books: List<AbsItem> = emptyList(),
)

@Serializable
data class AbsMe(
    val username: String? = null,
    val permissions: AbsPermissions = AbsPermissions(),
    val mediaProgress: List<AbsMediaProgress> = emptyList(),
)

/** What the account may do; [update] covers changing collections, which everyone in a library shares. */
@Serializable
data class AbsPermissions(
    val update: Boolean = false,
    /** issue #743 — what deleting a collection takes. */
    val delete: Boolean = false,
)

@Serializable
data class AbsItemsInProgress(val libraryItems: List<AbsItem> = emptyList())
