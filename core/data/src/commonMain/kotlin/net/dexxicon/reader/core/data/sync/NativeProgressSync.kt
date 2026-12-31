package net.dexxicon.reader.core.data.sync

import net.dexxicon.reader.core.data.pagePercent
import net.dexxicon.reader.core.data.webdav.WebDavProgressFile
import net.dexxicon.reader.core.data.webdav.WebDavProgressStore
import net.dexxicon.reader.core.data.webdav.toNativeProgress
import net.dexxicon.reader.core.data.webdav.webDavPosition
import net.dexxicon.reader.core.data.webdav.webDavStatus

import net.dexxicon.reader.core.serverapi.progress.AbsProgressUpdate
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.serverapi.progress.KavitaProgressUpdate
import net.dexxicon.reader.core.serverapi.progress.KavitaMarkChapters
import net.dexxicon.reader.core.serverapi.progress.KomgaDevice
import net.dexxicon.reader.core.serverapi.progress.KomgaProgression
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonObject
import net.dexxicon.reader.core.serverapi.progress.KomgaReadProgressUpdate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import net.dexxicon.reader.core.data.catalog.CalibreCatalogSource
import net.dexxicon.reader.core.data.catalog.StumpCatalogSource
import net.dexxicon.reader.core.model.CalibreBookRef
import net.dexxicon.reader.core.serverapi.progress.CalibreLastReadUpdate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Instant
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.datastore.SyncStateStore
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitAudiobookManifest
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.StumpApi
import net.dexxicon.reader.core.serverapi.browse.CodexApi
import net.dexxicon.reader.core.serverapi.browse.StorytellerApi
import net.dexxicon.reader.core.data.catalog.StorytellerAudiobook
import net.dexxicon.reader.core.data.catalog.StorytellerCatalogSource
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.serverapi.progress.BookOrbitAudioProgressUpdate
import net.dexxicon.reader.core.serverapi.progress.BookOrbitFileProgress
import net.dexxicon.reader.core.serverapi.progress.BookOrbitPlaybackStateUpdate
import net.dexxicon.reader.core.serverapi.progress.BookOrbitRatingUpdate
import net.dexxicon.reader.core.serverapi.progress.GrimmoryFileProgress
import net.dexxicon.reader.core.serverapi.progress.GrimmoryRatingUpdate
import net.dexxicon.reader.core.serverapi.progress.GrimmoryStatusUpdate
import net.dexxicon.reader.core.serverapi.progress.GrimmoryUpdateProgress
import net.dexxicon.reader.core.serverapi.progress.NativeProgressApi
import net.dexxicon.reader.core.serverapi.progress.ServerStatusUpdate

/** A reading position from a server's native (web-reader) progress store. */
data class NativeProgress(
    /** 0.0–1.0 */
    val percent: Double,
    /** Audiobook position, if the store has one. */
    val positionMs: Long? = null,
    /** Comic / PDF 1-based page, if the store has one. */
    val page: Int? = null,
    /** When the server last updated it (epoch millis), if known. */
    val updatedAtMillis: Long? = null,
    /** EPUB position from the BookOrbit file being read. */
    val epubCfi: String? = null,
    /**
     * issue #354 — the server's own Readium locator for an EPUB (Storyteller stores the same kind
     * the app's reader saves), so the reader opens at the exact spot, not just the percentage.
     */
    val locator: String? = null,
)

/**
 * Two-way reading-progress sync against the servers' **native** progress APIs — the same
 * ones their web readers use — so a position set on the website shows up in the app and
 * vice-versa. This is separate from (and complementary to) KOReader `kosync`, which is a
 * device-app silo.
 *
 * Phase 4 restructure (issue #126) — moved to commonMain. `@Inject`/`@Singleton` dropped
 * (`javax.inject` isn't available on iOS); `:app`'s `ProgressSyncModule` now provides this
 * explicitly for Hilt, the same pattern `ServerAuthModule` already established for
 * `TokenManager`/`ServerProber`.
 */
@OptIn(ExperimentalTime::class, ExperimentalUuidApi::class)
class NativeProgressSync(
    private val api: NativeProgressApi,
    private val bookOrbitBrowseApi: BookOrbitBrowseApi,
    private val syncStateStore: SyncStateStore,
    private val io: CoroutineDispatcher,
    /** issue #353 */
    private val stump: StumpApi? = null,
    /** issue #511 */
    private val codex: CodexApi? = null,
    /** issue #354 */
    private val storyteller: StorytellerApi? = null,
    /** issue #616 — a WebDAV book's progress file. */
    private val webDav: WebDavProgressStore? = null,
) {
    /** Grimmory `bookFileId` per "serverId::bookId::format" — avoids re-fetching on every
     * push. A plain map guarded by [Mutex] rather than `ConcurrentHashMap` (JVM-only, not
     * available on Kotlin/Native) — this cache is a pure optimization, so a `Mutex` (cheap,
     * portable) is simpler than reaching for a lock-free structure. */
    private val bookFileIdCacheMutex = Mutex()
    private val bookFileIdCache = mutableMapOf<String, Long>()

    /** Whether a server has the 2.10+ `/audiobooks` controller at all, per `server.id` — a
     * pre-2.10 server always 404s [BookOrbitBrowseApi.audiobookManifestOrNull], so without this
     * every pull/push on an old server would re-probe (and re-404) forever. Same shape as
     * [bookFileIdCache] above. */
    private val audiobookApiSupportCacheMutex = Mutex()
    private val audiobookApiSupportCache = mutableMapOf<String, Boolean>()

    fun supports(server: Server): Boolean = hasOwnProgressSync(server)

    /** issue #328 — where each Kavita chapter sits, per "serverId::chapterId" (see [kavitaRef]). */
    private val kavitaRefsMutex = Mutex()
    private val kavitaRefs = mutableMapOf<String, KavitaChapterRef>()

    /** Komga's EPUB positions per "serverId::bookId" — see [komgaPositions]. */
    private val komgaPositionsMutex = Mutex()
    private val komgaPositionsCache = mutableMapOf<String, List<JsonObject>>()

    /** issue #329 — see [calibreChapterLengths]. */
    private val calibreMutex = Mutex()
    private val calibreLengths = mutableMapOf<String, List<Long>>()

    /** issue #354 — Storyteller's statuses per server: name -> uuid (see [storytellerStatusUuid]). */
    private val storytellerStatusesMutex = Mutex()
    private val storytellerStatuses = mutableMapOf<String, Map<String, String>>()
    private val storytellerAudiobooksMutex = Mutex()
    private val storytellerAudiobooks = mutableMapOf<String, StorytellerAudiobook>()

    /** issue #353 — Stump's EPUB positions per "serverId::bookId" (see [stumpPositions]). */
    private val stumpPositionsMutex = Mutex()
    private val stumpPositionsCache = mutableMapOf<String, List<JsonObject>>()

    /** Set the per-user reading status on the server (BookOrbit / Grimmory only). */
    suspend fun pushStatus(server: Server, bookId: String, status: ReadingStatus) = withContext(io) {
        runCatching {
            val response = when (server.type) {
                ServerType.BOOKORBIT -> api.bookOrbitSetStatus(
                    server.resolve("/api/v1/books/${AudiobookHalf.serverBookId(bookId)}/status"),
                    ServerStatusUpdate(status.toBookOrbit()),
                )
                ServerType.GRIMMORY -> api.grimmorySetStatus(
                    server.resolve("/api/v1/books/status"),
                    GrimmoryStatusUpdate(listOf(AudiobookHalf.serverBookId(bookId).toLongOrNull() ?: return@runCatching), status.toGrimmory()),
                )
                // issue #327 — Komga only knows read, in progress and unread.
                ServerType.KOMGA -> when (status) {
                    ReadingStatus.READ -> api.komgaSaveReadProgress(
                        server.resolve("/api/v1/books/$bookId/read-progress"),
                        KomgaReadProgressUpdate(completed = true),
                    )
                    ReadingStatus.UNREAD -> api.komgaDeleteReadProgress(server.resolve("/api/v1/books/$bookId/read-progress"))
                    else -> return@runCatching
                }
                // issue #328 — Kavita, too, knows read and unread only.
                ServerType.KAVITA -> {
                    val path = when (status) {
                        ReadingStatus.READ -> "/api/Reader/mark-multiple-read"
                        ReadingStatus.UNREAD -> "/api/Reader/mark-multiple-unread"
                        else -> return@runCatching
                    }
                    val ref = kavitaRef(server, bookId)
                    api.kavitaMarkChapters(server.resolve(path), KavitaMarkChapters(ref.seriesId, emptyList(), listOf(ref.chapterId)))
                }
                // issue #352 — finished or not; unread forgets the progress altogether.
                // issue #873 — an item's audiobook half is the item; it has one finished flag.
                ServerType.AUDIOBOOKSHELF -> when (status) {
                    ReadingStatus.READ -> api.audiobookshelfSaveProgress(
                        server.resolve("/api/me/progress/${AudiobookHalf.serverBookId(bookId)}"),
                        AbsProgressUpdate(isFinished = true),
                    )
                    ReadingStatus.UNREAD -> forgetAudiobookshelfProgress(server, AudiobookHalf.serverBookId(bookId)) ?: return@runCatching
                    else -> return@runCatching
                }
                // issue #353 — Stump finishes a read-through as read or as given up ("did not
                // finish"); unread drops the open one. Its GraphQL answers carry no HTTP status.
                ServerType.STUMP -> {
                    when (status) {
                        ReadingStatus.READ -> finishStump(server, bookId, dnf = false)
                        ReadingStatus.ABANDONED -> finishStump(server, bookId, dnf = true)
                        ReadingStatus.UNREAD -> stumpApi().markUnread(server.resolve(StumpApi.GRAPHQL_PATH), bookId)
                        else -> Unit
                    }
                    return@runCatching
                }
                // issue #354 — "To read", "Reading" or "Read". Unread leaves the position alone
                // (Storyteller can't drop one), and "To read" reads as the start of the book.
                ServerType.STORYTELLER -> {
                    val uuid = storytellerStatusUuid(server, status) ?: return@runCatching
                    // issue #617 — an audiobook half's status is its book's.
                    val book = AudiobookHalf.bookIdOf(bookId) ?: bookId
                    storytellerApi().setStatus(server.resolve(StorytellerApi.statusPath(book)), uuid)
                    return@runCatching
                }
                // issue #616 — read or unread, in the book's progress file.
                ServerType.WEBDAV -> {
                    if (!server.progressFile) return@runCatching
                    val value = webDavStatus(status) ?: return@runCatching
                    val now = Clock.System.now().toEpochMilliseconds()
                    webDavStore().update(server, bookId, WebDavProgressFile(book = bookFileName(bookId), status = WebDavProgressFile.Status(value, now)))
                    return@runCatching
                }
                // issue #511 — Codex's finished flag; unread also takes it back to the first page.
                ServerType.CODEX -> {
                    codexStatusBookmark(status)?.let { codexApi().writeBookmark(server, bookId, it) }
                    return@runCatching
                }
                else -> return@runCatching
            }
            if (!response.isSuccessful) {
                error("status ${server.type} $bookId -> HTTP ${response.code()}")
            }
        }.onSuccess {
            syncStateStore.markSynced(server.id)
            Logger.i(TAG, "pushStatus ${server.type} $bookId -> $status ok")
        }.onFailure { Logger.w(TAG, "pushStatus ${server.type} $bookId failed: ${it.message}") }
        Unit
    }

    /** Set the current user's own 1–5 rating on the server (issue #264, BookOrbit / Grimmory
     *  only). No "clear my rating" path yet — both servers' clear semantics differ enough from
     *  their set semantics (BookOrbit needs an explicit `null` the shared client's
     *  `explicitNulls = false` JSON config would drop; Grimmory has a wholly separate
     *  reset-personal-rating route) that it's better scoped as its own follow-up than bolted on
     *  here. [bookId] must parse as a `Long` for Grimmory's route, which addresses books by
     *  numeric id — every Grimmory book id already is one (see [net.dexxicon.reader.core.serverapi.browse.GrimmoryBook.id]); a
     *  non-numeric id here would only happen for a BookOrbit call, which never reaches this
     *  branch. */
    suspend fun pushRating(server: Server, bookId: String, rating: Int) = withContext(io) {
        runCatching {
            val response = when (server.type) {
                ServerType.BOOKORBIT -> api.bookOrbitSetRating(
                    server.resolve("/api/v1/books/${AudiobookHalf.serverBookId(bookId)}/metadata"),
                    BookOrbitRatingUpdate(rating),
                )
                ServerType.GRIMMORY -> api.grimmorySetRating(
                    server.resolve("/api/v1/books/personal-rating"),
                    GrimmoryRatingUpdate(ids = listOf(AudiobookHalf.serverBookId(bookId).toLong()), rating = rating),
                )
                else -> return@runCatching
            }
            if (!response.isSuccessful) {
                error("rating ${server.type} $bookId -> HTTP ${response.code()}")
            }
        }.onSuccess {
            syncStateStore.markSynced(server.id)
            Logger.i(TAG, "pushRating ${server.type} $bookId -> $rating ok")
        }.onFailure { Logger.w(TAG, "pushRating ${server.type} $bookId failed: ${it.message}") }
        Unit
    }

    /**
     * issue #551 — saves your review of a book, or clears it when [text] is null. Unlike the
     * pushes above it reports a failure, so the editor can stay open and say so.
     */
    suspend fun pushReview(server: Server, bookId: String, text: String?): Result<Unit> = withContext(io) {
        runCatching {
            val response = when (server.type) {
                ServerType.BOOKORBIT -> api.bookOrbitSetPersonalNote(
                    server.resolve("/api/v1/books/${AudiobookHalf.serverBookId(bookId)}/personal-note"),
                    text,
                )
                else -> error("${server.type} keeps no reviews")
            }
            if (!response.isSuccessful) {
                error("review ${server.type} $bookId -> HTTP ${response.code()}")
            }
            syncStateStore.markSynced(server.id)
            Logger.i(TAG, "pushReview ${server.type} $bookId ok")
        }.onFailure { Logger.w(TAG, "pushReview ${server.type} $bookId failed: ${it.message}") }
    }

    suspend fun pull(
        server: Server,
        bookId: String,
        format: ContentFormat,
        digestUrl: String?,
    ): NativeProgress? = withContext(io) {
        runCatching {
            when (server.type) {
                // issue #755 — a merged book's audiobook half is the book, on BookOrbit.
                ServerType.BOOKORBIT -> pullBookOrbit(server, AudiobookHalf.serverBookId(bookId), format, digestUrl)
                ServerType.GRIMMORY -> pullGrimmory(server, AudiobookHalf.serverBookId(bookId), format)
                ServerType.KOMGA -> pullKomga(server, bookId, format)
                ServerType.KAVITA -> pullKavita(server, bookId, format)
                // issue #873 — an item's audiobook half is the item, on Audiobookshelf.
                ServerType.AUDIOBOOKSHELF -> pullAudiobookshelf(server, AudiobookHalf.serverBookId(bookId), format)
                ServerType.CALIBRE -> pullCalibre(server, bookId, format, digestUrl)
                ServerType.STUMP -> pullStump(server, bookId, format)
                ServerType.CODEX -> codexApi().reader(server.resolve("/api/v4/reader/comics/$bookId"))?.toNativeProgress(format)
                ServerType.STORYTELLER -> pullStoryteller(server, bookId, format)
                ServerType.WEBDAV -> webDavStore().read(server, bookId)?.toNativeProgress(format)
                else -> null
            }
        }.onSuccess { syncStateStore.markSynced(server.id) }
            .onFailure { Logger.w(TAG, "pull ${server.type} $bookId $format failed: ${it.message}") }
            .getOrNull()
            ?.also { Logger.i(TAG, "pull ${server.type} $bookId $format -> $it") }
    }

    /** issue #214 — returns whether the push actually landed, so callers can clear a row's
     *  dirty flag only once the server has genuinely confirmed the write. */
    suspend fun push(
        server: Server,
        bookId: String,
        format: ContentFormat,
        digestUrl: String?,
        percent: Double,
        positionMs: Long?,
        position: String?,
    ): Boolean = withContext(io) {
        runCatching {
            when (server.type) {
                ServerType.BOOKORBIT -> pushBookOrbit(server, AudiobookHalf.serverBookId(bookId), format, digestUrl, percent, positionMs, position)
                ServerType.GRIMMORY -> pushGrimmory(server, AudiobookHalf.serverBookId(bookId), format, percent, positionMs, position)
                ServerType.KOMGA -> pushKomga(server, bookId, format, percent, position)
                ServerType.KAVITA -> pushKavita(server, bookId, format, percent, position)
                ServerType.AUDIOBOOKSHELF -> pushAudiobookshelf(server, AudiobookHalf.serverBookId(bookId), format, percent, positionMs, position)
                ServerType.CALIBRE -> pushCalibre(server, bookId, format, digestUrl, percent, position)
                ServerType.STUMP -> pushStump(server, bookId, format, percent, position)
                ServerType.CODEX -> pushCodex(server, bookId, format, percent, position)
                ServerType.STORYTELLER -> pushStoryteller(server, bookId, format, percent, positionMs, position)
                ServerType.WEBDAV -> {
                    val now = Clock.System.now().toEpochMilliseconds()
                    webDavStore().update(
                        server,
                        bookId,
                        WebDavProgressFile(book = bookFileName(bookId), position = webDavPosition(format, percent, positionMs, position, now)),
                    )
                }
                else -> {}
            }
        }.onSuccess {
            syncStateStore.markSynced(server.id)
            Logger.i(TAG, "push ${server.type} $bookId $format pct=$percent pos=${position ?: positionMs} ok")
        }.onFailure { Logger.w(TAG, "push ${server.type} $bookId $format failed: ${it.message}") }
            .isSuccess
    }

    // ---- BookOrbit ----

    private suspend fun pullBookOrbit(
        server: Server,
        bookId: String,
        format: ContentFormat,
        digestUrl: String?,
    ): NativeProgress? {
        if (format == ContentFormat.AUDIOBOOK) {
            val manifest = bookOrbitAudiobookManifest(server, bookId)
            return if (manifest != null) {
                val dto = api.bookOrbitPlaybackState(
                    server.resolve("/api/v1/audiobooks/$bookId/playback-state"),
                ).takeIf { it.isSuccessful }?.body() ?: return null
                val pct = dto.percentage ?: return null
                // issue #640 — the server's place is within one file; the app's is in the whole book.
                NativeProgress(
                    percent = (pct / 100.0).coerceIn(0.0, 1.0),
                    positionMs = dto.positionMs?.let { manifest.bookPositionMs(dto.assetId, it) },
                )
            } else {
                // <=2.9 — see NativeProgressApi's doc comment.
                val dto = api.bookOrbitAudioProgress(
                    server.resolve("/api/v1/books/$bookId/audio-progress"),
                ).takeIf { it.isSuccessful }?.body() ?: return null
                val pct = dto.percentage ?: return null
                NativeProgress(
                    percent = (pct / 100.0).coerceIn(0.0, 1.0),
                    positionMs = dto.positionSeconds?.let { (it * 1000).toLong() },
                )
            }
        }
        val fileId = fileIdFrom(digestUrl) ?: return null
        val dto = api.bookOrbitFileProgress(
            server.resolve("/api/v1/books/files/$fileId/progress"),
        ).takeIf { it.isSuccessful }?.body() ?: return null
        val pct = dto.percentage ?: return null
        return NativeProgress(
            percent = (pct / 100.0).coerceIn(0.0, 1.0),
            page = dto.pageNumber?.takeIf { it > 0 },
            epubCfi = dto.cfi?.takeIf {
                format == ContentFormat.EPUB && it.length <= 2000 &&
                    it.startsWith("epubcfi(") && it.endsWith(")")
            },
        )
    }

    private suspend fun pushBookOrbit(
        server: Server,
        bookId: String,
        format: ContentFormat,
        digestUrl: String?,
        percent: Double,
        positionMs: Long?,
        position: String?,
    ) {
        if (format == ContentFormat.AUDIOBOOK) {
            pushBookOrbitAudiobook(server, bookId, digestUrl, percent, positionMs ?: 0L)
            return
        }
        val fileId = fileIdFrom(digestUrl) ?: return
        val pct100 = (percent.coerceIn(0.0, 1.0) * 100.0)
        val response = api.bookOrbitSaveFileProgress(
            server.resolve("/api/v1/books/files/$fileId/progress"),
            BookOrbitFileProgress(
                cfi = position?.takeIf { format != ContentFormat.PDF && format != ContentFormat.COMIC },
                pageNumber = position?.toIntOrNull(),
                percentage = pct100,
            ),
        )
        if (!response.isSuccessful) {
            val err = response.errorBody()
            error("BookOrbit progress save HTTP ${response.code()}: $err")
        }
    }

    /** issue #192 — the new `playback-state` route is revision-tracked: every write must echo
     * the manifest's current `revision` (`manifestRevision`) and the row's last-seen `revision`
     * (`baseRevision`), and 409s/412s a write that raced another writer or targeted a manifest
     * that has since changed. One retry with freshly re-fetched state covers both — pushes are
     * infrequent (periodic progress saves, not per-frame), so the extra round-trip is cheap.
     * Falls back to the <=2.9 flat audio-progress route on a server without the new controller. */
    private suspend fun pushBookOrbitAudiobook(
        server: Server,
        bookId: String,
        digestUrl: String?,
        percent: Double,
        positionMs: Long,
    ) {
        var lastError = "no attempt made"
        repeat(2) {
            val manifest = bookOrbitAudiobookManifest(server, bookId)
            if (manifest == null) {
                if (it == 0) pushBookOrbitLegacyAudioProgress(server, bookId, digestUrl, percent, positionMs)
                return
            }
            val current = api.bookOrbitPlaybackState(
                server.resolve("/api/v1/audiobooks/$bookId/playback-state"),
            ).takeIf { r -> r.isSuccessful }?.body()
            // issue #640 — the app's place is in the whole book; the server takes the file that
            // holds it and the place within that file (which is also what #212 needed: a reset
            // to 0 lands on the first file, so the server's own progress really goes back).
            val (assetId, assetMs) = manifest.assetPositionAt(positionMs) ?: return
            val response = api.bookOrbitSavePlaybackState(
                server.resolve("/api/v1/audiobooks/$bookId/playback-state"),
                BookOrbitPlaybackStateUpdate(
                    assetId = assetId,
                    positionMs = assetMs,
                    capturedAt = Clock.System.now().toString(),
                    operationId = Uuid.random().toString(),
                    baseRevision = current?.revision ?: 0,
                    manifestRevision = manifest.revision,
                ),
            )
            if (response.isSuccessful) return
            lastError = "HTTP ${response.code()}: ${response.errorBody()}"
            if (response.code() != 409 && response.code() != 412) {
                error("BookOrbit playback-state save $lastError")
            }
        }
        error("BookOrbit playback-state save failed after retry: $lastError")
    }

    /** <=2.9 — see NativeProgressApi's doc comment. Unlike the 2.10+ route this needs the
     * underlying file's numeric id, parsed from the stream URL the same way the non-audiobook
     * branch below does — there's no dedicated "get the audio file id" endpoint on old servers. */
    private suspend fun pushBookOrbitLegacyAudioProgress(
        server: Server,
        bookId: String,
        digestUrl: String?,
        percent: Double,
        positionMs: Long,
    ) {
        val fileId = fileIdFrom(digestUrl) ?: return
        val response = api.bookOrbitSaveAudioProgress(
            server.resolve("/api/v1/books/$bookId/audio-progress"),
            BookOrbitAudioProgressUpdate(
                percentage = percent.coerceIn(0.0, 1.0) * 100.0,
                currentFileId = fileId,
                positionSeconds = positionMs / 1000.0,
            ),
        )
        if (!response.isSuccessful) {
            error("BookOrbit progress save HTTP ${response.code()}: ${response.errorBody()}")
        }
    }

    /** Null on a server without the 2.10+ `/audiobooks` controller — cached per [Server.id]
     * (see [audiobookApiSupportCache]) so an old server isn't re-probed on every call. A
     * "supported" answer is never cached as the manifest content itself (only as the boolean),
     * since callers need the manifest's current `revision`/`assets` fresh each time. */
    private suspend fun bookOrbitAudiobookManifest(server: Server, bookId: String): BookOrbitAudiobookManifest? {
        if (audiobookApiSupportCacheMutex.withLock { audiobookApiSupportCache[server.id] } == false) {
            return null
        }
        val manifest = bookOrbitBrowseApi.audiobookManifestOrNull(server.resolve("/api/v1/audiobooks/$bookId/manifest"))
        audiobookApiSupportCacheMutex.withLock { audiobookApiSupportCache[server.id] = manifest != null }
        return manifest
    }

    // ---- Grimmory / BookLore ----

    // ---- Komga (issue #327) ----

    /**
     * PDFs and comics: the book's read progress, a 1-based page of its page count. EPUBs: the
     * saved Readium locator's total progression, which Komga's own reader resumes by too (its
     * page for an EPUB is only a rounding of that).
     */
    private suspend fun pullKomga(server: Server, bookId: String, format: ContentFormat): NativeProgress? {
        val book = api.komgaBook(server.resolve("/api/v1/books/$bookId")).takeIf { it.isSuccessful }?.body() ?: return null
        val progress = book.readProgress ?: return null
        val updatedAt = isoToMillis(progress.lastModified) ?: isoToMillis(progress.readDate)
        if (progress.completed) return NativeProgress(1.0, updatedAtMillis = updatedAt)
        if (format == ContentFormat.EPUB) {
            val saved = api.komgaProgression(server.resolve("/api/v1/books/$bookId/progression"))
            saved?.locator?.totalProgression()?.let {
                return NativeProgress(it.coerceIn(0.0, 1.0), updatedAtMillis = isoToMillis(saved.modified) ?: updatedAt)
            }
        }
        val pages = book.media.pagesCount.takeIf { it > 0 } ?: return null
        return NativeProgress(
            // issue #656 — Komga's page is the one on screen: its place is the start of it.
            percent = pagePercent(progress.page, pages),
            page = progress.page.takeIf { it > 0 && (format == ContentFormat.PDF || format == ContentFormat.COMIC) },
            updatedAtMillis = updatedAt,
        )
    }

    /**
     * The end of a book marks it read. PDFs and comics send their exact page. Komga refuses a page
     * for an EPUB ("not Divina compatible"), so an EPUB sends the locator of its nearest Readium
     * position from Komga's own list instead, the same thing Komga's web reader saves.
     */
    private suspend fun pushKomga(server: Server, bookId: String, format: ContentFormat, percent: Double, position: String?) {
        val response = when {
            percent >= KOMGA_COMPLETE -> api.komgaSaveReadProgress(
                server.resolve("/api/v1/books/$bookId/read-progress"),
                KomgaReadProgressUpdate(completed = true),
            )
            // issue #328 — marked unread: the row keeps its last page beside the 0, and sending
            // that page would put the progress straight back. (Page 1 itself is a real 0.)
            percent <= 0.0 && format != ContentFormat.EPUB && (position?.toIntOrNull() ?: 1) > 1 ->
                api.komgaDeleteReadProgress(server.resolve("/api/v1/books/$bookId/read-progress"))
            format == ContentFormat.EPUB -> {
                // Never report success without having sent anything: the row stays dirty instead.
                val locator = komgaPositions(server, bookId)
                    .minByOrNull { kotlin.math.abs((it.totalProgression() ?: 0.0) - percent) }
                    ?: error("Komga has no Readium positions for EPUB $bookId")
                api.komgaSaveProgression(
                    server.resolve("/api/v1/books/$bookId/progression"),
                    KomgaProgression(Clock.System.now().toString(), KomgaDevice(KOMGA_DEVICE_ID, KOMGA_DEVICE_NAME), locator),
                )
            }
            else -> {
                val page = position?.toIntOrNull() ?: error("no page to send for $format $bookId")
                api.komgaSaveReadProgress(server.resolve("/api/v1/books/$bookId/read-progress"), KomgaReadProgressUpdate(page = page))
            }
        }
        if (!response.isSuccessful) error("Komga progress HTTP ${response.code()}: ${response.errorBody()}")
    }

    /** An EPUB's positions from Komga, kept per book: they only change if the file does. */
    private suspend fun komgaPositions(server: Server, bookId: String): List<JsonObject> {
        val key = "${server.id}::$bookId"
        komgaPositionsMutex.withLock { komgaPositionsCache[key] }?.let { return it }
        val positions = api.komgaPositions(server.resolve("/api/v1/books/$bookId/positions"))?.positions.orEmpty()
        if (positions.isNotEmpty()) komgaPositionsMutex.withLock { komgaPositionsCache[key] = positions }
        return positions
    }

    // ---- Codex (issue #511) ----

    private fun codexApi(): CodexApi = codex ?: error("Codex isn't available")

    /**
     * See [codexBookmark]. Codex has only comics and PDFs, both kept by page. A page short of the
     * end asks Codex how many pages there are, so the last one finishes the comic.
     */
    private suspend fun pushCodex(server: Server, bookId: String, format: ContentFormat, percent: Double, position: String?) {
        val api = codexApi()
        val pageCount = if (percent > 0.0 && percent < 1.0 && position?.toIntOrNull() != null) {
            runCatching { api.reader(server.resolve("/api/v4/reader/comics/$bookId"))?.maxPage?.plus(1) }.getOrNull()
        } else {
            null
        }
        val body = codexBookmark(percent, position, pageCount) ?: error("no page to send for $format $bookId")
        api.writeBookmark(server, bookId, body)
    }

    // ---- WebDAV (issue #616) ----

    private fun webDavStore(): WebDavProgressStore = webDav ?: error("WebDAV isn't available")

    private fun bookFileName(bookId: String): String = bookId.substringAfterLast('/')

    // ---- Storyteller (issue #354) ----

    private fun storytellerApi(): StorytellerApi = storyteller ?: error("Storyteller isn't available")

    /** One book's status and position come together; see [storytellerProgress]. */
    private suspend fun pullStoryteller(server: Server, bookId: String, format: ContentFormat): NativeProgress? {
        if (format != ContentFormat.EPUB && format != ContentFormat.AUDIOBOOK) return null
        val book = storytellerApi().book(server.resolve(StorytellerApi.bookPath(bookId)))
        if (format == ContentFormat.AUDIOBOOK) {
            return storytellerAudioProgress(
                StorytellerCatalogSource.readingStatusOf(book.status?.name),
                StorytellerApi.locatorObject(book.position?.locator),
                book.position?.timestamp?.toLong(),
                storytellerAudiobook(server, bookId),
            )
        }
        return storytellerProgress(
            StorytellerCatalogSource.readingStatusOf(book.status?.name),
            StorytellerApi.locatorObject(book.position?.locator),
            book.position?.timestamp?.toLong(),
        )
    }

    /**
     * The reader's own locator ([position]), stamped now. A 409 means the server holds a later
     * position (another device's): nothing to retry, and the next pull takes theirs. At 98%
     * Storyteller marks the book read by itself.
     */
    private suspend fun pushStoryteller(
        server: Server,
        bookId: String,
        format: ContentFormat,
        percent: Double,
        positionMs: Long?,
        position: String?,
    ) {
        val locator = when (format) {
            ContentFormat.EPUB -> storytellerLocatorToSend(position, percent)
            // issue #529 — where the audiobook player is, as the track and the time into it.
            ContentFormat.AUDIOBOOK -> positionMs?.takeIf { it > 0 && percent > 0.0 }
                ?.let { storytellerAudiobook(server, bookId).locatorAt(it) }
            else -> null
        } ?: return
        val now = Clock.System.now().toEpochMilliseconds()
        if (!storytellerApi().savePosition(server.resolve(StorytellerApi.positionsPath(bookId)), locator, now)) {
            Logger.i(TAG, "push STORYTELLER $bookId: the server holds a later position")
        }
    }

    /** issue #529 — an audiobook's tracks, asked once per book: they don't change while it's listened to. */
    private suspend fun storytellerAudiobook(server: Server, bookId: String): StorytellerAudiobook {
        val key = server.id + " " + bookId
        storytellerAudiobooksMutex.withLock { storytellerAudiobooks[key] }?.let { return it }
        val fetched = StorytellerAudiobook(
            storytellerApi().audiobookManifest(server.resolve(StorytellerApi.listenManifestPath(bookId))),
        )
        storytellerAudiobooksMutex.withLock { storytellerAudiobooks[key] = fetched }
        return fetched
    }

    /** The uuid of the server's status for [status], by name; asked once per server. */
    private suspend fun storytellerStatusUuid(server: Server, status: ReadingStatus): String? {
        val names = StorytellerCatalogSource.statusNamesFor(status).map { it.lowercase() }
        if (names.isEmpty()) return null
        val byName = storytellerStatusesMutex.withLock { storytellerStatuses[server.id] }
            ?: storytellerApi().statuses(server.resolve(StorytellerApi.STATUSES_PATH))
                .associate { it.name.trim().lowercase() to it.uuid }
                .also { fetched -> if (fetched.isNotEmpty()) storytellerStatusesMutex.withLock { storytellerStatuses[server.id] = fetched } }
        return names.firstNotNullOfOrNull { byName[it] }
    }

    // ---- Stump (issue #353) ----

    private fun stumpApi(): StumpApi = stump ?: error("Stump isn't available")

    /** See [toNativeProgress]. */
    private suspend fun pullStump(server: Server, bookId: String, format: ContentFormat): NativeProgress? =
        stumpApi().progress(server.resolve(StumpApi.GRAPHQL_PATH), bookId)?.toNativeProgress(format)

    /**
     * The end of a book finishes the read-through. PDFs and comics send their page; an EPUB sends
     * its nearest Readium position from Stump's own list, the locator Stump's web reader saves.
     */
    private suspend fun pushStump(server: Server, bookId: String, format: ContentFormat, percent: Double, position: String?) {
        val api = stumpApi()
        val graphql = server.resolve(StumpApi.GRAPHQL_PATH)
        when {
            percent >= KOMGA_COMPLETE -> finishStump(server, bookId, dnf = false)
            // Back at the start (or marked unread, which leaves an EPUB at 0 and keeps a comic's
            // last page beside the 0, see pushKomga): nothing open, as before it was opened.
            percent <= 0.0 && (format == ContentFormat.EPUB || (position?.toIntOrNull() ?: 1) > 1) ->
                api.clearProgress(graphql, bookId)
            format == ContentFormat.EPUB -> api.saveProgress(graphql, bookId, stumpEpubProgress(nearestStumpPosition(server, bookId, percent), percent))
            else -> {
                val page = position?.toIntOrNull()?.coerceAtLeast(1) ?: error("no page to send for $format $bookId")
                api.saveProgress(graphql, bookId, stumpPagedProgress(page))
            }
        }
    }

    private suspend fun nearestStumpPosition(server: Server, bookId: String, percent: Double): JsonObject =
        stumpPositions(server, bookId).minByOrNull { kotlin.math.abs((it.totalProgression() ?: 0.0) - percent) }
            ?: error("Stump has no Readium positions for EPUB $bookId")

    /**
     * Marks the book read, or given up ([dnf]). Stump only finishes an open read-through (or
     * records one for a book with no history), so a finished book changing its ending gets one
     * opened first: at its end when read, at its start when given up.
     */
    private suspend fun finishStump(server: Server, bookId: String, dnf: Boolean) {
        val api = stumpApi()
        val graphql = server.resolve(StumpApi.GRAPHQL_PATH)
        val book = api.progress(graphql, bookId) ?: error("Stump has no book $bookId")
        when (book.stumpFinishPlan(dnf)) {
            StumpFinish.ALREADY -> return
            StumpFinish.FINISH -> Unit
            StumpFinish.REOPEN_THEN_FINISH -> {
                val at = if (dnf) 0.0 else 1.0
                val input = if (StumpCatalogSource.formatOf(book.extension) == ContentFormat.EPUB) {
                    stumpEpubProgress(nearestStumpPosition(server, bookId, at), at)
                } else {
                    stumpPagedProgress(if (dnf) 1 else book.pages.coerceAtLeast(1))
                }
                api.saveProgress(graphql, bookId, input)
            }
        }
        api.finish(graphql, bookId, dnf)
    }

    /** An EPUB's positions from Stump, kept per book: they only change if the file does. */
    private suspend fun stumpPositions(server: Server, bookId: String): List<JsonObject> {
        val key = "${server.id}::$bookId"
        stumpPositionsMutex.withLock { stumpPositionsCache[key] }?.let { return it }
        val positions = stumpApi().epubPositions(server.resolve("/api/v2/epub/$bookId/positions.json")).positions
        if (positions.isNotEmpty()) stumpPositionsMutex.withLock { stumpPositionsCache[key] = positions }
        return positions
    }

    // ---- Calibre (issue #329) ----

    /** The newest position any device saved, the web reader's included. */
    private suspend fun pullCalibre(server: Server, bookId: String, format: ContentFormat, digestUrl: String?): NativeProgress? {
        val ref = CalibreBookRef.parse(bookId) ?: return null
        val file = calibreFormat(server, ref, format, digestUrl) ?: return null
        val url = server.resolve("/book-get-last-read-position/${ref.libraryId}/${ref.id}-$file")
        val saved = api.calibreLastRead(url).takeIf { it.isSuccessful }?.body()
            ?.values?.flatten()?.maxByOrNull { it.epoch } ?: return null
        return NativeProgress(
            percent = saved.fraction.coerceIn(0.0, 1.0),
            page = CalibrePosition.page(format, saved.cfi),
            updatedAtMillis = (saved.epoch * 1000).toLong().takeIf { it > 0 },
        )
    }

    private suspend fun pushCalibre(
        server: Server,
        bookId: String,
        format: ContentFormat,
        digestUrl: String?,
        percent: Double,
        position: String?,
    ) {
        val ref = CalibreBookRef.parse(bookId) ?: error("not a Calibre book: $bookId")
        val file = calibreFormat(server, ref, format, digestUrl) ?: error("no $format file in Calibre for $bookId")
        val lengths = if (format == ContentFormat.COMIC || format == ContentFormat.PDF) {
            emptyList()
        } else {
            calibreChapterLengths(server, ref, file)
        }
        val response = api.calibreSaveLastRead(
            server.resolve("/book-set-last-read-position/${ref.libraryId}/${ref.id}/$file"),
            CalibreLastReadUpdate(
                device = CALIBRE_DEVICE,
                cfi = CalibrePosition.cfi(format, percent, position?.toIntOrNull(), lengths),
                fraction = percent.coerceIn(0.0, 1.0),
            ),
        )
        if (!response.isSuccessful) error("Calibre position HTTP ${response.code()}: ${response.errorBody()}")
    }

    /**
     * Which of the book's files the app is reading, as Calibre names it (`EPUB`, `CBZ`…): the one
     * in the address it was opened from, else the book's own best one of this kind.
     */
    private suspend fun calibreFormat(server: Server, ref: CalibreBookRef, format: ContentFormat, digestUrl: String?): String? {
        digestUrl?.let { CALIBRE_FILE.find(it) }?.let { return it.groupValues[1].uppercase() }
        val book = api.calibreBook(server.resolve("/ajax/book/${ref.id}/${ref.libraryId}?category_urls=false"))
            .takeIf { it.isSuccessful }?.body() ?: return null
        return CalibreCatalogSource.readableFormats(book.formats)
            .firstOrNull { CalibreCatalogSource.formatOf(it) == format }?.uppercase()
    }

    /** How long each chapter is by Calibre's measure, kept per file. */
    private suspend fun calibreChapterLengths(server: Server, ref: CalibreBookRef, file: String): List<Long> {
        val key = "${server.id}::${ref.bookId}::$file"
        calibreMutex.withLock { calibreLengths[key] }?.let { return it }
        val url = server.resolve("/book-manifest/${ref.id}/$file?library_id=${ref.libraryId}")
        var manifest = api.calibreManifest(url).takeIf { it.isSuccessful }?.body()
        // The first request for a book sets the server preparing it, which takes a few seconds.
        var waits = 0
        while (manifest?.jobStatus != null && waits++ < CALIBRE_MANIFEST_WAITS) {
            delay(CALIBRE_MANIFEST_WAIT_MS)
            manifest = api.calibreManifest(url).takeIf { it.isSuccessful }?.body()
        }
        val lengths = manifest?.let { m -> m.spine.map { m.files[it]?.length ?: 0L } }.orEmpty()
        // Never save a position that would send the web reader to the start of the book.
        if (lengths.isEmpty()) error("Calibre hasn't prepared ${ref.bookId} yet")
        calibreMutex.withLock { calibreLengths[key] = lengths }
        return lengths
    }

    // ---- Audiobookshelf (issue #352) ----

    private suspend fun pullAudiobookshelf(server: Server, bookId: String, format: ContentFormat): NativeProgress? =
        api.audiobookshelfProgress(server.resolve("/api/me/progress/$bookId"))
            .takeIf { it.isSuccessful }?.body()?.toNativeProgress(format)

    private suspend fun pushAudiobookshelf(
        server: Server,
        bookId: String,
        format: ContentFormat,
        percent: Double,
        positionMs: Long?,
        position: String?,
    ) {
        val update = audiobookshelfUpdate(format, percent, positionMs, position)
        if (update == null) {
            val forgotten = forgetAudiobookshelfProgress(server, bookId) ?: return
            if (!forgotten.isSuccessful) error("Audiobookshelf progress HTTP ${forgotten.code()}")
            return
        }
        val response = api.audiobookshelfSaveProgress(server.resolve("/api/me/progress/$bookId"), update)
        if (!response.isSuccessful) error("Audiobookshelf progress HTTP ${response.code()}: ${response.errorBody()}")
    }

    /** Deletes the book's progress record; null when it has none. */
    private suspend fun forgetAudiobookshelfProgress(server: Server, bookId: String): ApiResponse<Unit>? {
        val saved = api.audiobookshelfProgress(server.resolve("/api/me/progress/$bookId"))
        if (saved.code() == 404) return null
        val id = saved.takeIf { it.isSuccessful }?.body()?.id ?: error("Audiobookshelf progress HTTP ${saved.code()}")
        return api.audiobookshelfDeleteProgress(server.resolve("/api/me/progress/$id"))
    }

    // ---- Kavita (issue #328) ----

    /**
     * Kavita keeps one number per chapter, `pageNum`: the pages read, so 0 is untouched and the
     * page count means read. For a PDF or comic that's the page before the one on screen; for an
     * EPUB, Kavita's "pages" are its sections, so the share of the book is all there is to go on.
     */
    private suspend fun pullKavita(server: Server, bookId: String, format: ContentFormat): NativeProgress? {
        val ref = kavitaRef(server, bookId)
        val progress = api.kavitaProgress(server.resolve("/api/Reader/get-progress?chapterId=${ref.chapterId}"))
            .takeIf { it.isSuccessful }?.body() ?: return null
        if (progress.pageNum <= 0 || ref.pages <= 0) return null
        val updatedAt = kavitaMillis(progress.lastModifiedUtc)
        if (progress.pageNum >= ref.pages) return NativeProgress(1.0, updatedAtMillis = updatedAt)
        return NativeProgress(
            percent = (progress.pageNum.toDouble() / ref.pages).coerceIn(0.0, 1.0),
            page = (progress.pageNum + 1).takeIf { format == ContentFormat.PDF || format == ContentFormat.COMIC },
            updatedAtMillis = updatedAt,
        )
    }

    private suspend fun pushKavita(server: Server, bookId: String, format: ContentFormat, percent: Double, position: String?) {
        val ref = kavitaRef(server, bookId)
        if (ref.pages <= 0) error("Kavita chapter $bookId has no pages")
        val pageNum = when {
            percent >= KOMGA_COMPLETE -> ref.pages
            // Page 1, or marked unread (the row keeps its last page beside the 0): nothing read.
            percent <= 0.0 -> 0
            format == ContentFormat.EPUB -> (percent * ref.pages).toInt().coerceIn(0, ref.pages - 1)
            else -> {
                // The page on screen, 1-based; the last one finishes the book, as in Kavita's reader.
                val page = position?.toIntOrNull() ?: error("no page to send for $format $bookId")
                if (page >= ref.pages) ref.pages else (page - 1).coerceAtLeast(0)
            }
        }
        val response = api.kavitaSaveProgress(
            server.resolve("/api/Reader/progress"),
            KavitaProgressUpdate(ref.libraryId, ref.seriesId, ref.volumeId, ref.chapterId, pageNum),
        )
        if (!response.isSuccessful) error("Kavita progress HTTP ${response.code()}: ${response.errorBody()}")
    }

    /** The chapter's series, library, volume and page count — fixed unless the file changes. */
    private suspend fun kavitaRef(server: Server, bookId: String): KavitaChapterRef {
        val chapterId = bookId.toIntOrNull() ?: error("not a Kavita chapter id: $bookId")
        val key = "${server.id}::$chapterId"
        kavitaRefsMutex.withLock { kavitaRefs[key] }?.let { return it }
        val chapter = api.kavitaChapter(server.resolve("/api/Chapter?chapterId=$chapterId")).takeIf { it.isSuccessful }?.body()
            ?: error("Kavita chapter $chapterId not found")
        val series = api.kavitaSeriesForChapter(server.resolve("/api/Search/series-for-chapter?chapterId=$chapterId"))
            .takeIf { it.isSuccessful }?.body() ?: error("no Kavita series for chapter $chapterId")
        val ref = KavitaChapterRef(series.libraryId, series.id, chapter.volumeId, chapterId, chapter.pages)
        kavitaRefsMutex.withLock { kavitaRefs[key] = ref }
        return ref
    }

    /** Kavita's `lastModifiedUtc` is UTC but written without a zone. */
    private fun kavitaMillis(iso: String?): Long? {
        val value = iso?.takeUnless { it.startsWith("0001") } ?: return null
        val zoned = if (value.endsWith("Z") || Regex("[+-]\\d\\d:\\d\\d$").containsMatchIn(value)) value else value + "Z"
        return isoToMillis(zoned)
    }

    private data class KavitaChapterRef(val libraryId: Int, val seriesId: Int, val volumeId: Int, val chapterId: Int, val pages: Int)

    private fun JsonObject.totalProgression(): Double? =
        (this["locations"] as? JsonObject)?.get("totalProgression")?.jsonPrimitive?.doubleOrNull

    private suspend fun pullGrimmory(
        server: Server,
        bookId: String,
        format: ContentFormat,
    ): NativeProgress? {
        // issue #335 — the book itself carries the current user's progress.
        val response = api.grimmoryProgress(server.resolve("/api/v1/books/$bookId"))
        val dto = response.takeIf { it.isSuccessful }?.body() ?: return null

        // Grimmory only fills the format sub-object (cbxProgress/pdfProgress/epubProgress)
        // when a *position* was stored — for a percent-only row it drops back to the
        // top-level `readProgress`. Fall through to it so the % still round-trips.
        val fallbackAt = isoToMillis(dto.lastReadTime)
        fun pct(sub: Double?): Double? = (sub ?: dto.readProgress)?.let { (it / 100.0).coerceIn(0.0, 1.0) }

        return when (format) {
            ContentFormat.AUDIOBOOK -> dto.audiobookProgress?.let {
                val p = it.percentage ?: return null
                NativeProgress((p / 100.0).coerceIn(0.0, 1.0), positionMs = it.positionMs, updatedAtMillis = isoToMillis(it.updatedAt))
            }
            ContentFormat.PDF -> pct(dto.pdfProgress?.percentage)?.let {
                NativeProgress(it, page = dto.pdfProgress?.page, updatedAtMillis = isoToMillis(dto.pdfProgress?.updatedAt) ?: fallbackAt)
            }
            ContentFormat.COMIC -> pct(dto.cbxProgress?.percentage)?.let {
                NativeProgress(it, page = dto.cbxProgress?.page, updatedAtMillis = isoToMillis(dto.cbxProgress?.updatedAt) ?: fallbackAt)
            }
            else -> pct(dto.epubProgress?.percentage)?.let {
                NativeProgress(it, updatedAtMillis = isoToMillis(dto.epubProgress?.updatedAt) ?: fallbackAt)
            }
        }
    }

    private suspend fun pushGrimmory(
        server: Server,
        bookId: String,
        format: ContentFormat,
        percent: Double,
        positionMs: Long?,
        position: String?,
    ) {
        val bookFileId = grimmoryBookFileId(server, bookId, format) ?: return
        val id = bookId.toLongOrNull() ?: return
        val positionData = when (format) {
            ContentFormat.AUDIOBOOK -> positionMs?.toString()
            else -> position
        }
        val body = GrimmoryUpdateProgress(
            bookId = id,
            fileProgress = GrimmoryFileProgress(
                bookFileId = bookFileId,
                positionData = positionData,
                progressPercent = percent.coerceIn(0.0, 1.0) * 100.0,
            ),
        )
        val response = api.grimmorySaveProgress(server.resolve("/api/v1/books/progress"), body)
        if (!response.isSuccessful) {
            val err = response.errorBody()
            error("Grimmory progress POST HTTP ${response.code()}: $err")
        }
    }

    private suspend fun grimmoryBookFileId(server: Server, bookId: String, format: ContentFormat): Long? {
        val cacheKey = "${server.id}::$bookId::$format"
        bookFileIdCacheMutex.withLock { bookFileIdCache[cacheKey] }?.let { return it }

        val book = api.grimmoryBookFiles(server.resolve("/api/v1/books/$bookId"))
        val wantType = when (format) {
            ContentFormat.AUDIOBOOK -> "AUDIOBOOK"
            ContentFormat.PDF -> "PDF"
            ContentFormat.COMIC -> "CBX"
            // issue #620 — read as an EPUB made from them, but the place is the file's own.
            ContentFormat.MOBI -> "MOBI"
            ContentFormat.AZW3 -> "AZW3"
            ContentFormat.FB2 -> "FB2"
            else -> "EPUB"
        }
        return book.fileIdFor(wantType)
            ?.also { id -> bookFileIdCacheMutex.withLock { bookFileIdCache[cacheKey] = id } }
    }

    private fun fileIdFrom(url: String?): Long? {
        if (url == null) return null
        return Regex("/files/(\\d+)/").find(url)?.groupValues?.get(1)?.toLongOrNull()
    }

    private fun isoToMillis(iso: String?): Long? =
        iso?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }

    private companion object {
        /** How the app is named among a Calibre book's saved positions (issue #329). */
        const val CALIBRE_DEVICE = "dexxicon-reader"
        const val CALIBRE_MANIFEST_WAITS = 15
        const val CALIBRE_MANIFEST_WAIT_MS = 1_000L

        /** A Calibre file address, `/get/{format}/{id}/{library}`. */
        val CALIBRE_FILE = Regex("""/get/([A-Za-z0-9_]+)/\d+/""")

        /** At or past this share of a book, Komga is told it's read. */
        const val KOMGA_COMPLETE = 0.995

        /** How the app shows up in Komga's own record of where a book was last read. */
        const val KOMGA_DEVICE_ID = "dexxicon-reader"
        const val KOMGA_DEVICE_NAME = "Dexxicon Reader"
        const val TAG = "NativeProgressSync"
    }
}

/** app status -> Grimmory `ReadStatus` enum name (UPPER). */
private fun ReadingStatus.toGrimmory(): String = when (this) {
    ReadingStatus.UNREAD -> "UNREAD"
    ReadingStatus.WANT_TO_READ -> "UNREAD" // Grimmory has no want-to-read
    ReadingStatus.READING -> "READING"
    ReadingStatus.ON_HOLD -> "PAUSED"
    ReadingStatus.REREADING -> "RE_READING"
    ReadingStatus.READ -> "READ"
    ReadingStatus.ABANDONED -> "ABANDONED"
}

/** app status -> BookOrbit `ReadStatus` (lower_snake). */
private fun ReadingStatus.toBookOrbit(): String = when (this) {
    ReadingStatus.UNREAD -> "unread"
    ReadingStatus.WANT_TO_READ -> "want_to_read"
    ReadingStatus.READING -> "reading"
    ReadingStatus.ON_HOLD -> "on_hold"
    ReadingStatus.REREADING -> "rereading"
    ReadingStatus.READ -> "read"
    ReadingStatus.ABANDONED -> "abandoned"
}

/**
 * The servers that keep reading positions through their own API. issue #542 — the rest sync
 * only through a sync server; these can also send their progress to one.
 */
fun hasOwnProgressSync(server: Server): Boolean =
    server.type == ServerType.BOOKORBIT || server.type == ServerType.GRIMMORY ||
        server.type == ServerType.KOMGA || server.type == ServerType.KAVITA ||
        server.type == ServerType.AUDIOBOOKSHELF || server.type == ServerType.STUMP ||
        server.type == ServerType.CODEX || server.type == ServerType.STORYTELLER ||
        // issue #616 — a WebDAV folder, in progress files beside its books unless turned off.
        (server.type == ServerType.WEBDAV && server.progressFile) ||
        // issue #329 — Calibre keeps positions only for a signed-in account.
        (server.type == ServerType.CALIBRE && server.username.isNotBlank())
