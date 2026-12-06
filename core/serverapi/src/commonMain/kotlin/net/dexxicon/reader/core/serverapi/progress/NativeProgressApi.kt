package net.dexxicon.reader.core.serverapi.progress

import net.dexxicon.reader.core.serverapi.browse.AbsMediaProgress
import net.dexxicon.reader.core.serverapi.browse.KavitaSeries
import net.dexxicon.reader.core.serverapi.browse.KavitaChapter
import io.ktor.http.HttpHeaders
import io.ktor.client.request.header
import kotlinx.serialization.json.Json
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.dexxicon.reader.core.serverapi.browse.CalibreBook
import net.dexxicon.reader.core.serverapi.browse.KomgaBook
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.network.apiResponse

/**
 * Native reading-progress APIs — the ones the servers' own web readers use, so progress
 * round-trips with the website (unlike the KOReader `kosync` silo).
 *
 *  BookOrbit  file (epub/pdf/comic):  GET/POST `/api/v1/books/files/{fileId}/progress`
 *  BookOrbit  audiobook (<=2.9):      GET      `/api/v1/books/{bookId}/audio-progress`
 *                                     PATCH    `/api/v1/books/{bookId}/audio-progress`
 *  BookOrbit  audiobook (2.10+):      GET      `/api/v1/audiobooks/{bookId}/playback-state`
 *                                     PUT      `/api/v1/audiobooks/{bookId}/playback-state`
 *  Grimmory   read, all types:       GET      `/api/v1/books/{bookId}`  (the book's own
 *                                     epub/pdf/cbx/audiobookProgress, plus its file ids)
 *  Grimmory   write, all types:      POST     `/api/v1/books/progress`  {bookId, fileProgress}
 *  (issue #335 — Grimmory's supported web API; its `/api/v1/app/…` API is being removed.)
 *
 * Percentages are 0–100 on the wire.
 *
 * issue #192 — server 2.10.0 replaced the flat `GET/PATCH
 * /api/v1/books/{bookId}/audio-progress` with a revision-tracked `playback-state` route
 * (optimistic concurrency: every write echoes back the manifest's current `revision`, as
 * `manifestRevision` — see [net.dexxicon.reader.core.serverapi.browse.BookOrbitAudiobookManifest]
 * — and the last-seen `revision` of the playback-state row itself, as `baseRevision`; the
 * server 409s/412s a write that raced or targeted a stale manifest). The old route is still
 * used against servers older than 2.10 (detected by the new manifest endpoint 404ing — see
 * [net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi.audiobookManifestOrNull]), so
 * both sets of methods/DTOs below stay live rather than one replacing the other.
 */
class NativeProgressApi(private val client: HttpClient) {

    // GETs return ApiResponse<T>: the servers answer 200 with a literal `null` body when a
    // book has no progress yet — ApiResponse's own deserialize-failure tolerance turns that
    // into a null body(), same job NullableBodyConverterFactory did for Retrofit.

    suspend fun bookOrbitFileProgress(url: String): ApiResponse<BookOrbitFileProgress> =
        client.apiResponse(url) { method = HttpMethod.Get }

    suspend fun bookOrbitSaveFileProgress(url: String, body: BookOrbitFileProgress): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    /** <=2.9 only — see [NativeProgressApi]'s doc comment. */
    suspend fun bookOrbitAudioProgress(url: String): ApiResponse<BookOrbitAudioProgress> =
        client.apiResponse(url) { method = HttpMethod.Get }

    /** <=2.9 only — see [NativeProgressApi]'s doc comment. */
    suspend fun bookOrbitSaveAudioProgress(url: String, body: BookOrbitAudioProgressUpdate): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Patch
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    /** 2.10+ only — see [NativeProgressApi]'s doc comment. */
    suspend fun bookOrbitPlaybackState(url: String): ApiResponse<BookOrbitPlaybackState> =
        client.apiResponse(url) { method = HttpMethod.Get }

    /** 2.10+ only — see [NativeProgressApi]'s doc comment. */
    suspend fun bookOrbitSavePlaybackState(url: String, body: BookOrbitPlaybackStateUpdate): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Put
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    /** `GET /api/v1/books/{bookId}` — the book carries the current user's progress. */
    suspend fun grimmoryProgress(url: String): ApiResponse<GrimmoryProgressResponse> =
        client.apiResponse(url) { method = HttpMethod.Get }

    /** `POST /api/v1/books/progress` (204). */
    suspend fun grimmorySaveProgress(url: String, body: GrimmoryUpdateProgress): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    /** `GET /api/v1/books/{bookId}` — for the id of the file a progress write is keyed by. */
    suspend fun grimmoryBookFiles(url: String): GrimmoryBookFiles = client.get(url).body()

    // ---- Komga (issue #327) ----
    //  GET    /api/v1/books/{id}                 the book, carrying `readProgress {page, completed}`
    //  PATCH  /api/v1/books/{id}/read-progress   {page} or {completed:true}  (204)
    //  DELETE /api/v1/books/{id}/read-progress   back to unread                (204)

    suspend fun komgaBook(url: String): ApiResponse<KomgaBook> =
        client.apiResponse(url) { method = HttpMethod.Get }

    suspend fun komgaSaveReadProgress(url: String, body: KomgaReadProgressUpdate): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Patch
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    suspend fun komgaDeleteReadProgress(url: String): ApiResponse<Unit> =
        client.apiResponse(url) { method = HttpMethod.Delete }

    //  EPUBs don't take a page: their position is a Readium locator.
    //  GET /api/v1/books/{id}/positions     every position, each a ready locator with totalProgression
    //  GET /api/v1/books/{id}/progression   the saved locator (204 when there's none)
    //  PUT /api/v1/books/{id}/progression   {modified, device, locator}; Komga sets the page from it

    /**
     * Komga labels these `application/vnd.readium.position-list+json` / `…progression+json`,
     * which the client's JSON negotiation doesn't claim, so they're read as text and decoded
     * here. Null when there's none (a 204) or it can't be read.
     */
    suspend fun komgaPositions(url: String): KomgaPositions? = readiumJson(url)

    suspend fun komgaProgression(url: String): KomgaProgression? = readiumJson(url)

    /** Komga answers 406 unless the request accepts the Readium type it serves. */
    private suspend inline fun <reified T> readiumJson(url: String): T? =
        client.apiResponse<String>(url) {
            method = HttpMethod.Get
            header(HttpHeaders.Accept, READIUM_ACCEPT)
        }.body()
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { readium.decodeFromString<T>(it) }.getOrNull() }

    private val readium = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private companion object {
        const val READIUM_ACCEPT =
            "application/vnd.readium.position-list+json, application/vnd.readium.progression+json, application/json"
    }

    suspend fun komgaSaveProgression(url: String, body: KomgaProgression): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Put
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    // ---- Calibre (issue #329) ----
    //  GET  /book-get-last-read-position/{lib}/{id}-{FMT}   each device's last position
    //  POST /book-set-last-read-position/{lib}/{id}/{FMT}   {device, cfi, pos_frac}
    //  GET  /book-manifest/{id}/{FMT}?library_id={lib}      the book as the web reader lays it out
    //  A position without a CFI isn't kept, and a read-only account may not save one.

    suspend fun calibreLastRead(url: String): ApiResponse<Map<String, List<CalibreLastRead>>> =
        client.apiResponse(url) { method = HttpMethod.Get }

    suspend fun calibreSaveLastRead(url: String, body: CalibreLastReadUpdate): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    suspend fun calibreBook(url: String): ApiResponse<CalibreBook> =
        client.apiResponse(url) { method = HttpMethod.Get }

    suspend fun calibreManifest(url: String): ApiResponse<CalibreManifest> =
        client.apiResponse(url) { method = HttpMethod.Get }

    // ---- Audiobookshelf (issue #352) ----
    //  GET    /api/me/progress/{itemId}      this user's place in the item (404 when there's none)
    //  PATCH  /api/me/progress/{itemId}      listening {currentTime, duration, progress},
    //                                        reading {ebookProgress, ebookLocation}, isFinished
    //  DELETE /api/me/progress/{progressId}  forget it (marks the item unread)

    suspend fun audiobookshelfProgress(url: String): ApiResponse<AbsMediaProgress> =
        client.apiResponse(url) { method = HttpMethod.Get }

    suspend fun audiobookshelfSaveProgress(url: String, body: AbsProgressUpdate): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Patch
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    suspend fun audiobookshelfDeleteProgress(url: String): ApiResponse<Unit> =
        client.apiResponse(url) { method = HttpMethod.Delete }

    // ---- Kavita (issue #328) ----
    //  GET  /api/Chapter?chapterId=                      the chapter: its volume and page count
    //  GET  /api/Search/series-for-chapter?chapterId=    its series (and library)
    //  GET  /api/Reader/get-progress?chapterId=          {pageNum, lastModifiedUtc…}
    //  POST /api/Reader/progress                         {libraryId, seriesId, volumeId, chapterId, pageNum}
    //  POST /api/Reader/mark-multiple-read / -unread     {seriesId, volumeIds, chapterIds}
    //  `pageNum` counts the pages read: 0 is untouched, the page count means read.

    suspend fun kavitaChapter(url: String): ApiResponse<KavitaChapter> =
        client.apiResponse(url) { method = HttpMethod.Get }

    suspend fun kavitaSeriesForChapter(url: String): ApiResponse<KavitaSeries> =
        client.apiResponse(url) { method = HttpMethod.Get }

    suspend fun kavitaProgress(url: String): ApiResponse<KavitaProgress> =
        client.apiResponse(url) { method = HttpMethod.Get }

    suspend fun kavitaSaveProgress(url: String, body: KavitaProgressUpdate): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    suspend fun kavitaMarkChapters(url: String, body: KavitaMarkChapters): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    // ---- reading status ----
    //  BookOrbit  PATCH  /api/v1/books/{id}/status        {status:"reading"}  (lower_snake)
    //  Grimmory   POST   /api/v1/books/status             {bookIds:[id],status:"READING"}

    suspend fun bookOrbitSetStatus(url: String, body: ServerStatusUpdate): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Patch
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    suspend fun grimmorySetStatus(url: String, body: GrimmoryStatusUpdate): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Post
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    // ---- personal rating (issue #264) ----
    //  BookOrbit  PATCH  /api/v1/books/{id}/metadata      {rating:1-5}     (part of the general
    //                                                                      metadata-update body)
    //  Grimmory   PUT    /api/v1/books/personal-rating    {ids:[id],rating:1-5}

    suspend fun bookOrbitSetRating(url: String, body: BookOrbitRatingUpdate): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Patch
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    suspend fun grimmorySetRating(url: String, body: GrimmoryRatingUpdate): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Put
            contentType(ContentType.Application.Json)
            setBody(body)
        }

    // ---- your review (issue #551) ----
    //  BookOrbit  PATCH  /api/v1/books/{id}/personal-note  {note: string | null}
    //  Up to 10,000 characters; `null` clears it (a missing key would change nothing, so the
    //  null is written out rather than left to the shared JSON config, which drops nulls).

    suspend fun bookOrbitSetPersonalNote(url: String, note: String?): ApiResponse<Unit> =
        client.apiResponse(url) {
            method = HttpMethod.Patch
            contentType(ContentType.Application.Json)
            setBody(personalNoteBody(note))
        }
}

@Serializable
data class ServerStatusUpdate(val status: String)

/** issue #328 — Kavita's saved position for one chapter (`ProgressDto`, as read back). */
@Serializable
data class KavitaProgress(
    val chapterId: Int = 0,
    val pageNum: Int = 0,
    val lastModifiedUtc: String? = null,
)

/**
 * issue #328 — the position Kavita is sent. No defaults: the shared JSON config leaves default
 * values out, and a `pageNum` of 0 has to be sent like any other.
 */
@Serializable
data class KavitaProgressUpdate(
    val libraryId: Int,
    val seriesId: Int,
    val volumeId: Int,
    val chapterId: Int,
    val pageNum: Int,
)

/** issue #328 — chapters to mark read or unread (`MarkVolumesReadDto`). */
@Serializable
data class KavitaMarkChapters(
    val seriesId: Int,
    val volumeIds: List<Int>,
    val chapterIds: List<Int>,
)

/** Grimmory's `ReadStatusUpdateRequest` is bulk-shaped even for a single book. */
@Serializable
data class GrimmoryStatusUpdate(val bookIds: List<Long>, val status: String)

/** Sent as a partial body to BookOrbit's general `PATCH .../metadata` route (every field of
 *  the server's own `UpdateBookMetadataDto` is optional) — omitting every field but `rating`
 *  leaves the rest of the book's metadata untouched. */
@Serializable
data class BookOrbitRatingUpdate(val rating: Int)

/** issue #551 — BookOrbit's personal-note body; a null [note] clears the review. */
fun personalNoteBody(note: String?): JsonObject =
    JsonObject(mapOf("note" to (note?.let(::JsonPrimitive) ?: JsonNull)))

/** Grimmory's rating route is bulk-shaped even for a single book. */
@Serializable
data class GrimmoryRatingUpdate(val ids: List<Long>, val rating: Int)

// ---- BookOrbit ----

@Serializable
data class BookOrbitFileProgress(
    val cfi: String? = null,
    val pageNumber: Int? = null,
    val percentage: Double? = null,
    val koreaderProgress: String? = null,
)

/** <=2.9 servers only (issue #192) — the route this backs was removed in 2.10. */
@Serializable
data class BookOrbitAudioProgress(
    val currentFileId: Long? = null,
    val positionSeconds: Double? = null,
    val percentage: Double? = null,
)

/** <=2.9 servers only (issue #192) — the route this backs was removed in 2.10. */
@Serializable
data class BookOrbitAudioProgressUpdate(
    val percentage: Double,
    val currentFileId: Long,
    val positionSeconds: Double,
)

/** `GET /api/v1/audiobooks/{bookId}/playback-state` response (2.10+, issue #192) —
 * `revision`/`manifestRevision` must be echoed back on the next write (see
 * [NativeProgressApi]'s doc comment). */
@Serializable
data class BookOrbitPlaybackState(
    val assetId: String? = null,
    val positionMs: Long? = null,
    val percentage: Double? = null,
    val revision: Int? = null,
    val manifestRevision: String? = null,
)

@Serializable
data class BookOrbitPlaybackStateUpdate(
    val assetId: String,
    val positionMs: Long,
    val capturedAt: String,
    val operationId: String,
    val baseRevision: Int,
    val manifestRevision: String,
)

// ---- Grimmory / BookLore ----

/** The progress fields of Grimmory's `Book` (issue #335: read from `GET /api/v1/books/{id}`). */
@Serializable
data class GrimmoryProgressResponse(
    /** Only the old `/app` progress endpoint had this top-level %; kept for that shape. */
    val readProgress: Double? = null,
    val readStatus: String? = null,
    val lastReadTime: String? = null,
    val epubProgress: GrimmoryEpubProgress? = null,
    val pdfProgress: GrimmoryPagedProgress? = null,
    val cbxProgress: GrimmoryPagedProgress? = null,
    val audiobookProgress: GrimmoryAudiobookProgress? = null,
)

@Serializable
data class GrimmoryEpubProgress(
    val cfi: String? = null,
    val href: String? = null,
    val percentage: Double? = null,
    val updatedAt: String? = null,
)

@Serializable
data class GrimmoryPagedProgress(
    val page: Int? = null,
    val percentage: Double? = null,
    val updatedAt: String? = null,
)

@Serializable
data class GrimmoryAudiobookProgress(
    val positionMs: Long? = null,
    val trackIndex: Int? = null,
    val percentage: Double? = null,
    val updatedAt: String? = null,
)

/** `ReadProgressRequest` — we always use the non-deprecated `fileProgress` field. */
@Serializable
data class GrimmoryUpdateProgress(
    val bookId: Long,
    val fileProgress: GrimmoryFileProgress,
)

@Serializable
data class GrimmoryFileProgress(
    val bookFileId: Long,
    val positionData: String? = null,
    val positionHref: String? = null,
    val progressPercent: Double,
    val ttsPositionCfi: String? = null,
    val contentSourceProgressPercent: Double? = null,
)

/** The file ids of Grimmory's `Book`: its primary file, then its other formats. */
@Serializable
data class GrimmoryBookFiles(
    val id: Long? = null,
    val primaryFile: GrimmoryBookFileRef? = null,
    val alternativeFormats: List<GrimmoryBookFileRef> = emptyList(),
) {
    val files: List<GrimmoryBookFileRef> get() = listOfNotNull(primaryFile) + alternativeFormats

    /** The file of [bookType] (EPUB/PDF/CBX/AUDIOBOOK), else the primary file. */
    fun fileIdFor(bookType: String): Long? =
        (files.firstOrNull { it.bookType.equals(bookType, ignoreCase = true) } ?: files.firstOrNull())?.id
}

@Serializable
data class GrimmoryBookFileRef(
    val id: Long,
    val bookType: String? = null,
)

/** issue #327 — Komga's read-progress write: a 1-based [page], or [completed] to mark it read. */
@Serializable
data class KomgaReadProgressUpdate(
    val page: Int? = null,
    val completed: Boolean? = null,
)

/** issue #327 — an EPUB's Readium positions, as Komga lists them. */
@Serializable
data class KomgaPositions(
    val total: Int = 0,
    /** Each a complete locator (`href`, `type`, `locations.totalProgression`, …), sent back as-is. */
    val positions: List<JsonObject> = emptyList(),
)

/** issue #327 — Komga's saved EPUB position (Readium's R2Progression). */
@Serializable
data class KomgaProgression(
    val modified: String,
    val device: KomgaDevice = KomgaDevice(),
    val locator: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class KomgaDevice(
    val id: String = "",
    val name: String = "",
)

/** issue #352 — what changes in an Audiobookshelf progress record; a null is left alone. */
@Serializable
data class AbsProgressUpdate(
    val currentTime: Double? = null,
    val duration: Double? = null,
    val progress: Double? = null,
    val ebookProgress: Double? = null,
    val ebookLocation: String? = null,
    val isFinished: Boolean? = null,
)

/** One device's last position in a Calibre book (issue #329). */
@Serializable
data class CalibreLastRead(
    val device: String? = null,
    val cfi: String? = null,
    /** When it was saved, in seconds. */
    val epoch: Double = 0.0,
    /** How far through the whole book, 0.0–1.0. */
    @SerialName("pos_frac") val fraction: Double = 0.0,
)

@Serializable
data class CalibreLastReadUpdate(
    val device: String,
    val cfi: String,
    @SerialName("pos_frac") val fraction: Double,
)

/**
 * The parts of a Calibre book manifest that place a position: the files in reading order and
 * how long each is. While the server is still preparing the book, only [jobStatus] is set.
 */
@Serializable
data class CalibreManifest(
    @SerialName("job_status") val jobStatus: String? = null,
    val spine: List<String> = emptyList(),
    val files: Map<String, CalibreManifestFile> = emptyMap(),
)

@Serializable
data class CalibreManifestFile(val length: Long = 0)
