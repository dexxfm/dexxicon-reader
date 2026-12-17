package net.dexxicon.reader.core.serverapi.browse

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * BookOrbit native browse endpoints (JWT bearer). Discovered from the web client:
 *   GET  /api/v1/libraries                       → [BookOrbitLibrary]
 *   POST /api/v1/books/query                     → BookOrbitBookPage  (whole catalogue)
 *   POST /api/v1/libraries/{id}/books            → BookOrbitBookPage  (one library)
 *   GET  /api/v1/books/{id}                      → BookOrbitBook      (detail)
 * Covers:    GET /api/v1/books/{id}/cover        (image, bearer header)
 * Streaming: GET /api/v1/books/files/{fileId}/serve     (range-capable, non-audio only —
 *            see [audiobookManifest] below for audio)
 * Download:  GET /api/v1/books/files/{fileId}/download  (whole file)
 *
 * Audiobooks (server 2.10.0+, issue #192): `files/{fileId}/serve` now 404s for audio
 * formats — streaming moved to a dedicated controller keyed by `assetId`, not `fileId`:
 *   GET /api/v1/audiobooks/{bookId}/manifest                    → [BookOrbitAudiobookManifest]
 *   GET /api/v1/audiobooks/{bookId}/assets/{assetId}/content    → the stream (range-capable)
 * Servers older than 2.10 don't have this controller at all — [audiobookManifestOrNull] is how
 * callers detect that and fall back to the pre-2.10 `files/{fileId}/serve` /
 * `books/{bookId}/audio-progress` routes instead.
 */
class BookOrbitBrowseApi(private val client: HttpClient) {
    /** Decodes [dashboardScroller]'s cards — same settings as the HTTP client's own JSON. */
    private val scrollerJson = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }


    suspend fun libraries(url: String): List<BookOrbitLibrary> = client.get(url).body()

    suspend fun booksQuery(url: String, body: BookOrbitQuery): BookOrbitBookPage =
        client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }.body()

    suspend fun book(url: String): BookOrbitBook = client.get(url).body()

    /** `GET /api/v1/series/{id}/books` (issue #256) — a `BooksPage` plus `seriesInfo`, which
     *  [BookOrbitBookPage] simply ignores. */
    suspend fun booksPage(url: String): BookOrbitBookPage = client.get(url).body()

    /** `GET /api/v1/series?q=&page=&size=&sort=name` (issue #256). */
    suspend fun series(url: String): BookOrbitSeriesPage = client.get(url).body()

    /** `GET /api/v1/collections` (issue #254) — book *and* podcast collections; callers keep
     *  [BookOrbitCollection.isBooks] ones only. */
    suspend fun collections(url: String): List<BookOrbitCollection> = client.get(url).body()

    /** issue #732 — `POST` / `DELETE /api/v1/collections/{id}/books`: puts a book in, or takes it out. */
    suspend fun addToCollection(url: String, bookId: Long) {
        client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(BookOrbitBookIds(listOf(bookId)))
        }
    }

    suspend fun removeFromCollection(url: String, bookId: Long) {
        client.delete(url) {
            contentType(ContentType.Application.Json)
            setBody(BookOrbitBookIds(listOf(bookId)))
        }
    }

    /** issue #731 — `POST /api/v1/collections`; a name already used is a 409. */
    suspend fun createCollection(url: String, body: BookOrbitNewCollection): BookOrbitCollection =
        client.post(url) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }.body()

    /** issue #743 — `PATCH /api/v1/collections/{id}` `{name}`: the owner's (or a superuser's); a name already used is a 409. */
    suspend fun renameCollection(url: String, name: String) {
        client.patch(url) {
            contentType(ContentType.Application.Json)
            setBody(BookOrbitCollectionName(name))
        }
    }

    /** issue #743 — `DELETE /api/v1/collections/{id}` (a 204): the books in it stay. */
    suspend fun deleteCollection(url: String) {
        client.delete(url)
    }

    /** `GET /api/v1/smart-scopes` (issue #254) — same book/podcast split as [collections]. */
    suspend fun smartScopes(url: String): List<BookOrbitSmartScope> = client.get(url).body()

    /**
     * `GET /api/v1/dashboard/scrollers/{continue-reading|continue-listening|want-to-read}` →
     * book cards. issue #283 — BookOrbit 3.0 wraps them in a `DashboardScrollerResponse`
     * (`{ books, total }`); older servers return the bare array. Both are accepted — the bare
     * array alone made every sync on a 3.0 server fail ("didn't respond properly" on Home).
     */
    suspend fun dashboardScroller(url: String): List<BookOrbitBook> {
        val books = when (val body: JsonElement = client.get(url).body()) {
            is JsonArray -> body
            is JsonObject -> body["books"] as? JsonArray ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        return scrollerJson.decodeFromJsonElement(ListSerializer(BookOrbitBook.serializer()), books)
    }

    /** Null on a server older than 2.10 (the whole `/audiobooks` controller 404s — there's no
     * per-endpoint way to tell "no manifest for this book" apart from "no such controller",
     * but a book already confirmed as an audiobook always has one on a 2.10+ server, so 404
     * unambiguously means the pre-2.10 API is what's there instead). Any other failure
     * (network, 401/403, a genuine 5xx) rethrows rather than being mistaken for that. */
    suspend fun audiobookManifestOrNull(url: String): BookOrbitAudiobookManifest? = try {
        client.get(url).body()
    } catch (e: ResponseException) {
        if (e.response.status.value == 404) null else throw e
    }
}

@Serializable
data class BookOrbitLibrary(
    val id: Long,
    val name: String,
    val bookCount: Int? = null,
)

@Serializable
data class BookOrbitQuery(
    val sort: List<BookOrbitSort> = emptyList(),
    val q: String? = null,
    val pagination: BookOrbitPagination,
    /** issue #287 — narrows the query server-side (e.g. to comics); omitted when null. */
    val filter: BookOrbitFilterGroup? = null,
)

/** A `BookQuery` `GroupRule` (server `packages/types/src/query.ts`). No defaults on purpose:
 *  the client's JSON doesn't encode default values, and the server needs `type`/`join`. */
@Serializable
data class BookOrbitFilterGroup(
    val type: String,
    val join: String,
    val rules: List<BookOrbitFilterRule>,
)

/** A `StandardRule` whose value is a list, e.g. `format includesAny [cbz, cbr]`. */
@Serializable
data class BookOrbitFilterRule(
    val type: String,
    val field: String,
    val operator: String,
    val value: List<String>,
)

@Serializable
data class BookOrbitSort(val field: String, val dir: String)

@Serializable
data class BookOrbitPagination(val page: Int, val size: Int)

@Serializable
data class BookOrbitBookPage(
    val items: List<BookOrbitBook> = emptyList(),
    val total: Int = 0,
    val page: Int = 0,
    val size: Int = 0,
)

@Serializable
data class BookOrbitBook(
    val id: Long,
    val title: String? = null,
    val subtitle: String? = null,
    val description: String? = null,
    @Serializable(with = FlexibleStringListSerializer::class)
    val authors: List<String> = emptyList(),
    @Serializable(with = FlexibleStringListSerializer::class)
    val narrators: List<String> = emptyList(),
    @SerialName("seriesName") val seriesName: String? = null,
    @SerialName("seriesIndex") val seriesIndex: String? = null,
    /** issue #256 — what `/api/v1/series/{id}/books` is keyed by. */
    val seriesId: Long? = null,
    /** issue #784 — the issue this book is, when it's in a magazine (BookOrbit 3.13.0 and later). */
    val issue: BookOrbitIssue? = null,
    /** issue #784 — every series the book is in, and of what kind (books or a magazine). */
    val seriesMemberships: List<BookOrbitSeriesMembership> = emptyList(),
    val publisher: String? = null,
    val publishedYear: Int? = null,
    val publishedDate: String? = null,
    val language: String? = null,
    val pageCount: Int? = null,
    val isbn13: String? = null,
    val isbn10: String? = null,
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val hasCover: Boolean = false,
    /** `"2/3"` or `"1/1"` — the cover frame the book's library (or medium) calls for. */
    val coverAspectRatio: String? = null,
    val libraryId: Long? = null,
    val libraryName: String? = null,
    val readStatus: BookOrbitReadStatus? = null,
    /** Overall progression 0–1, present on dashboard scroller cards. */
    val readingProgress: Double? = null,
    /** The current user's own 1–5 rating (issue #264) — distinct from `communityRatings`
     *  (external providers' aggregate scores), which this app doesn't surface. */
    val rating: Int? = null,
    /** issue #551 — your own review of the book ("Personal review" in BookOrbit's web app; the
     *  API calls it a personal note). Only on the book detail, and only yours. */
    val personalNote: String? = null,
    val personalNoteUpdatedAt: String? = null,
    /** issue #783 — your CAWPILE scores (BookOrbit 3.13.0 and later); null when there are none. */
    val cawpile: net.dexxicon.reader.core.serverapi.review.BookOrbitCawpile? = null,
    val files: List<BookOrbitFile> = emptyList(),
    val audioMetadata: BookOrbitAudioMeta? = null,
) {
    /** The file the readers/downloader should use. */
    val primaryFile: BookOrbitFile?
        get() = files.firstOrNull { it.role.equals("primary", ignoreCase = true) }
            ?: files.firstOrNull()

    /**
     * issue #620 — the file the app reads: the primary one, unless that's a MOBI, AZW3 or FB2
     * (which the app converts) and the book has an EPUB too.
     */
    val readerFile: BookOrbitFile?
        get() {
            val primary = primaryFile ?: return null
            if (primary.format?.trim()?.lowercase() !in CONVERTED_FORMATS) return primary
            return files.firstOrNull { it.format?.trim()?.lowercase() in EPUB_FORMATS } ?: primary
        }

}

/** issue #620 — file formats the app converts to an EPUB, and the EPUB ones (see [BookOrbitBook.readerFile]). */
private val CONVERTED_FORMATS = setOf("mobi", "prc", "azw3", "azw", "fb2")
private val EPUB_FORMATS = setOf("epub", "kepub")

/** `SeriesPage` (server `packages/types/src/series.ts`), trimmed to what the Series tab shows. */
@Serializable
data class BookOrbitSeriesPage(
    val items: List<BookOrbitSeries> = emptyList(),
    val total: Int = 0,
    val page: Int = 0,
    val size: Int = 0,
)

@Serializable
data class BookOrbitSeries(
    val id: Long,
    val name: String,
    val bookCount: Int? = null,
    val authors: List<String> = emptyList(),
    /** Books whose covers represent the series, first volume first. */
    val coverBookIds: List<Long> = emptyList(),
)

/** `Collection` (server `packages/types/src/collection.ts`). */
@Serializable
data class BookOrbitCollection(
    val id: Long,
    val name: String,
    val mediaType: String? = null,
    val bookCount: Int? = null,
    /** Whether it's this account's own; the others are shared with it. */
    val isOwner: Boolean? = null,
    /** Asked with `?bookIds=`: how many of those books are in it. */
    val memberCount: Int? = null,
    /** issue #743 — every account on the server sees it. */
    val isPublic: Boolean? = null,
) {
    val isBooks: Boolean get() = mediaType == null || mediaType.equals("books", ignoreCase = true)
}

@Serializable
data class BookOrbitBookIds(val bookIds: List<Long>)

/** issue #743 — `UpdateCollectionDto`: only what's sent changes. */
@Serializable
data class BookOrbitCollectionName(val name: String)

/** Private unless `isPublic` is sent. The server refuses one without an icon. */
@Serializable
data class BookOrbitNewCollection(val name: String, val icon: String)

/** `SmartScope` (server `packages/types/src/smart-scope.ts`). `bookCount` is null when the
 *  scope's saved filter failed to validate server-side. */
@Serializable
data class BookOrbitSmartScope(
    val id: Long,
    val name: String,
    val mediaType: String? = null,
    val bookCount: Int? = null,
) {
    val isBooks: Boolean get() = mediaType == null || mediaType.equals("books", ignoreCase = true)
}

@Serializable
data class BookOrbitAudioMeta(
    val durationSeconds: Long? = null,
    val chapters: List<BookOrbitChapter> = emptyList(),
)

@Serializable
data class BookOrbitChapter(
    val title: String? = null,
    val startMs: Long? = null,
)

/** `UserBookStatus`; the dates are ISO timestamps (issue #506 reads them for Year in Review). */
@Serializable
data class BookOrbitReadStatus(
    val status: String? = null,
    val startedAt: String? = null,
    val finishedAt: String? = null,
)

@Serializable
data class BookOrbitFile(
    val id: Long,
    val format: String? = null,
    val role: String? = null,
    val sizeBytes: Long? = null,
    val filename: String? = null,
    val durationSeconds: Long? = null,
    /** issue #495 — set on an EPUB that has narration (media overlays), BookOrbit 3.0+. */
    val mediaOverlay: BookOrbitMediaOverlayCapability? = null,
)

@Serializable
data class BookOrbitMediaOverlayCapability(
    val available: Boolean = false,
    val durationSeconds: Double? = null,
)

/** Only the fields Dexxicon needs from `AudiobookManifest` (server `packages/types`) —
 * `assets` to pick a streaming `assetId`, `revision` since every playback-state write must
 * echo it back as `manifestRevision`. `ignoreUnknownKeys` drops the rest (book/etc).
 *
 * issue #640 — a book made of several files has one asset per file, in [sequence] order, and
 * [chapters] on the whole book's timeline. A playback state is an asset plus a place *within
 * that asset*; [bookPositionMs] and [assetPositionAt] convert between that and the place in the
 * whole book that the app keeps. */
@Serializable
data class BookOrbitAudiobookManifest(
    val revision: String,
    val assets: List<BookOrbitAudiobookAsset> = emptyList(),
    val chapters: List<BookOrbitManifestChapter> = emptyList(),
    val totalDurationMs: Long? = null,
) {
    /** The assets in play order. */
    val orderedAssets: List<BookOrbitAudiobookAsset> get() = assets.sortedBy { it.sequence }

    /** Where each asset starts in the whole book; null once an earlier asset's length is unknown. */
    private fun startsMs(): List<Long?> {
        var elapsed: Long? = 0L
        return orderedAssets.map { asset ->
            val start = elapsed
            elapsed = if (start != null && asset.durationMs != null) start + asset.durationMs else null
            start
        }
    }

    /** The place in the whole book for [positionMs] into [assetId] (as the server's playback
     *  state gives it). An unknown asset, or one after an asset of unknown length, is taken as
     *  the first file, which is all a book with one file has. */
    fun bookPositionMs(assetId: String?, positionMs: Long): Long {
        val index = orderedAssets.indexOfFirst { it.assetId == assetId }
        val start = if (index < 0) 0L else startsMs()[index] ?: 0L
        return start + positionMs.coerceAtLeast(0L)
    }

    /** The asset holding [bookMs] and the place within it, for a playback-state write. A place
     *  past the end stays in the last asset; null when the book has no assets. While the
     *  lengths are unknown, everything is put in the first asset. */
    fun assetPositionAt(bookMs: Long): Pair<String, Long>? {
        val ordered = orderedAssets.ifEmpty { return null }
        val starts = startsMs()
        val ms = bookMs.coerceAtLeast(0L)
        val index = ordered.indices.lastOrNull { i -> starts[i]?.let { it <= ms } == true } ?: 0
        val offset = ms - (starts[index] ?: 0L)
        val length = ordered[index].durationMs
        return ordered[index].assetId to if (length != null && index == ordered.lastIndex) offset.coerceAtMost(length) else offset
    }
}

@Serializable
data class BookOrbitAudiobookAsset(
    val assetId: String,
    val sequence: Int = 0,
    /** The book file this asset streams (`BookOrbitBook.files[].id`). */
    val fileId: Long? = null,
    val format: String? = null,
    /** Null when the server could not measure the file. */
    val durationMs: Long? = null,
    val sizeBytes: Long? = null,
)

/** A chapter of the whole book; [startMs] is on the book's timeline, not the asset's. */
@Serializable
data class BookOrbitManifestChapter(
    val title: String? = null,
    val startMs: Long = 0L,
)
