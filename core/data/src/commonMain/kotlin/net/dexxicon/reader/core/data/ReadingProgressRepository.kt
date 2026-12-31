package net.dexxicon.reader.core.data

import net.dexxicon.reader.core.data.pairing.keepsPlaceOnDevice
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.data.auth.TokenManager
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.data.sync.DigestSource
import net.dexxicon.reader.core.data.sync.KoSyncRepository
import net.dexxicon.reader.core.data.sync.LibrarySeeder
import net.dexxicon.reader.core.data.sync.NativeProgress
import net.dexxicon.reader.core.data.sync.NativeProgressSync
import net.dexxicon.reader.core.data.sync.ServerSyncFailure
import net.dexxicon.reader.core.data.sync.SyncFailureReason
import net.dexxicon.reader.core.data.sync.SyncReport
import net.dexxicon.reader.core.database.dao.ReadingProgressDao
import net.dexxicon.reader.core.database.entity.ReadingProgressEntity
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.annotation.epubCfiStartKey

/** issue #154 — [ReadingProgressRepository.syncProgress] reconciles every locally-tracked row
 * against its server; a library with hundreds of read/finished books used to do that one row
 * at a time. This bounds how many rows sync concurrently, so a large row count still finishes
 * quickly without opening hundreds of simultaneous connections to (often) the same server. */
private const val PROGRESS_SYNC_CONCURRENCY = 8

/** issue #251 — cap on existence checks per server per pass; the stale-row case is a handful
 *  of books, and anything past this gets its turn on the next sync. */
internal const val MAX_PRUNE_CHECKS = 10

/**
 * issue #755 — [row], an audiobook's place kept under a merged BookOrbit book's own id, as its
 * audiobook half's row ([halfKey]); null when the half has a place already ([existing]), which
 * is newer: the old row is only dropped then. Pure, so it's unit-tested on its own.
 */
internal fun movedAudiobookRow(
    row: ReadingProgressEntity,
    halfKey: String,
    existing: ReadingProgressEntity?,
): ReadingProgressEntity? = if (existing != null) {
    null
} else {
    row.copy(key = halfKey, bookId = halfKey.substringAfter("::"))
}

/**
 * issue #251 — which of [serverId]'s rows [ReadingProgressRepository.pruneGone] should check:
 * in progress, not in the server's own continue lists ([seen]), no unconfirmed local change
 * (`dirty`), and not downloaded ([downloadedKeys]). Pure, so it's unit-tested on its own.
 */
internal fun pruneCandidates(
    rows: List<ReadingProgressEntity>,
    serverId: String,
    seen: Set<String>,
    downloadedKeys: Set<String>,
    serverType: ServerType? = null,
): List<ReadingProgressEntity> = rows
    .filter { it.serverId == serverId && !it.dirty && it.bookId !in seen && it.key !in downloadedKeys }
    // issue #617 — a book's narration, and an audiobook half, keep their place on this device only
    // (issue #755 — but BookOrbit's audiobook halves sync).
    .filter { !keepsPlaceOnDevice(it.bookId, serverType) }
    .filter { row -> (row.percent ?: 0.0).let { it > 0.0 && it < 0.985 } }
    .take(MAX_PRUNE_CHECKS)

/**
 * The row [ReadingProgressRepository.save] writes: [progress] laid over what [existing] already
 * holds. Pure, so it's unit-tested on its own.
 *
 * issue #404 — only a save carrying a position (a percentage or a locator) is a local change the
 * server still has to hear about (`dirty`, issue #214). A metadata-only one, made just by
 * opening a book, leaves the row as confirmed or unconfirmed as it was: marking it unconfirmed
 * had the next sync push this device's old position over a newer one on the server.
 */
internal fun mergedRow(
    existing: ReadingProgressEntity?,
    progress: ReadingProgress,
    now: Long,
): ReadingProgressEntity {
    val savesPosition = progress.percent != null || progress.locator != null
    val changedFile = progress.digestUrl != null && existing?.digestUrl != null &&
        progress.digestUrl != existing.digestUrl
    return ReadingProgressEntity.fromDomain(
        progress.copy(
            updatedAt = now,
            title = progress.title ?: existing?.title,
            author = progress.author ?: existing?.author,
            coverUrl = progress.coverUrl ?: existing?.coverUrl,
            format = progress.format
                ?: existing?.format?.let { runCatching { ContentFormat.valueOf(it) }.getOrNull() },
            digestUrl = progress.digestUrl ?: existing?.digestUrl,
            series = progress.series ?: existing?.series,
            seriesIndex = progress.seriesIndex ?: existing?.seriesIndex,
            percent = progress.percent ?: existing?.percent,
            locator = progress.locator ?: existing?.locator,
            // issue #414 — "Remove from Continue" holds until the book moves on from there.
            hiddenAtPercent = progress.hiddenAtPercent ?: existing?.hiddenAtPercent,
            epubCfi = if (savesPosition || changedFile) progress.epubCfi else existing?.epubCfi,
            syncFromPercent = if (savesPosition || changedFile) null else existing?.syncFromPercent,
        ),
    ).copy(dirty = savesPosition || existing?.dirty == true)
}

/** Times this close are the same spot: servers round them. */
private const val SAME_AUDIO_SPOT_MS = 1_000L

/** issue #462 — how long opening a book waits for its server. */
const val OPEN_SYNC_TIMEOUT_MS = 4_000L

/** This server position when it's meaningfully past [localPercent], else null. */
fun NativeProgress.aheadOf(localPercent: Double?): NativeProgress? =
    takeIf { it.percent - (localPercent ?: 0.0) > 0.01 && it.percent <= 1.0 }

/**
 * [row], which has nothing unsynced, brought in line with the server's [native] progress, or
 * null when there's nothing to take. Pure, so it's unit-tested on its own.
 *
 * issue #411 — an audiobook takes the server's time along with its percentage, or the player
 * would still resume at the old one. A time that moved counts on its own: half a percent of a
 * long book is minutes.
 */
/** issue #620 — EPUBs, and the MOBI, AZW3 and FB2 books the EPUB reader opens converted. */
internal val ContentFormat.readsAsEpub: Boolean get() = this == ContentFormat.EPUB || needsConversion

internal fun adoptedRow(
    row: ReadingProgressEntity,
    format: ContentFormat,
    native: NativeProgress,
): ReadingProgressEntity? {
    val audioMs = native.positionMs?.takeIf { format == ContentFormat.AUDIOBOOK }
    val timeMoved = audioMs != null &&
        audiobookLocatorMs(row.locator)?.let { abs(audioMs - it) > SAME_AUDIO_SPOT_MS } != false
    val percentMoved = row.percent?.let { abs(native.percent - it) > 0.005 } != false
    val cfi = native.epubCfi?.takeIf { format == ContentFormat.EPUB }
    val localCfi = row.epubCfi
    val sameCfi = cfi != null && localCfi != null &&
        (cfi == localCfi || epubCfiStartKey(cfi)?.let { it == epubCfiStartKey(localCfi) } == true)
    val cfiMoved = cfi != null && !sameCfi
    if (!percentMoved && !timeMoved && !cfiMoved) return null
    if (sameCfi && !timeMoved) return null
    // Comics and PDFs: the server's exact page, when it sent one.
    val page = native.page?.takeIf { format == ContentFormat.COMIC || format == ContentFormat.PDF }
    // issue #354 — an EPUB: the server's own Readium locator, when it keeps one (Storyteller).
    val serverLocator = native.locator?.takeIf { format == ContentFormat.EPUB }
    return row.copy(
        percent = native.percent,
        locator = when {
            audioMs != null -> audiobookLocator(audioMs)
            page != null -> locatorAtPage(page, native.percent, format)
            serverLocator != null -> serverLocator
            cfiMoved -> null
            else -> row.locator
        },
        epubCfi = if (format == ContentFormat.EPUB) cfi else row.epubCfi,
        syncFromPercent = if (format.readsAsEpub &&
            (percentMoved || (cfiMoved && row.epubCfi != null))) {
            row.syncFromPercent ?: row.percent
        } else row.syncFromPercent,
        updatedAt = native.updatedAtMillis ?: row.updatedAt,
    )
}

/**
 * issue #462 — opening an EPUB takes the server's position the way a background sync would,
 * so the reader opens there (with the "Jumping from" notice) instead of offering it. [snapshot]
 * is the row read before the request; nothing is taken when it changed meanwhile, has unsynced
 * progress, or — [sameFileOnly], BookOrbit, whose positions belong to one file — was for
 * another file than [sourceUrl].
 */
internal fun adoptedEpubOnOpen(
    snapshot: ReadingProgressEntity,
    current: ReadingProgressEntity?,
    sourceUrl: String?,
    sameFileOnly: Boolean,
    native: NativeProgress,
    format: ContentFormat = ContentFormat.EPUB,
): ReadingProgressEntity? {
    if (current == null || snapshot.dirty || current.dirty ||
        (sameFileOnly && (sourceUrl == null || (snapshot.digestUrl != null && snapshot.digestUrl != sourceUrl))) ||
        current.percent != snapshot.percent || current.locator != snapshot.locator ||
        current.epubCfi != snapshot.epubCfi || current.digestUrl != snapshot.digestUrl
    ) return null
    return adoptedRow(current, format, native)
        ?.let { if (sameFileOnly) it.copy(digestUrl = sourceUrl) else it }
}

/**
 * [row] moved to a KOReader-sync position that is newer and further on, or null. KOReader sync
 * only ever moves a book forward: a reset there can't be told from an old device.
 */
internal fun adoptedKoSyncRow(
    row: ReadingProgressEntity,
    format: ContentFormat,
    remotePercent: Double,
    remoteMillis: Long,
): ReadingProgressEntity? {
    val local = row.percent ?: return null
    if (remoteMillis <= row.updatedAt || remotePercent - local <= 0.001 || remotePercent !in 0.0..1.0) return null
    return row.copy(
        percent = remotePercent,
        updatedAt = remoteMillis,
        syncFromPercent = if (format.readsAsEpub) row.syncFromPercent ?: row.percent else row.syncFromPercent,
    )
}

/** What opening an EPUB found: the [progress] to open at, after taking the server's position
 *  when it could, and the server's [remote] position (null when it couldn't be asked in time). */
class EpubOpenSync(val progress: ReadingProgress?, val remote: NativeProgress?) {
    /** The "Continue from NN% (synced)" offer: a server position meaningfully ahead of where
     *  the reader opened ([localPercent]) — left when this device has progress not yet synced. */
    fun resumeOffer(localPercent: Double?): NativeProgress? =
        remote?.takeIf { it.percent - (localPercent ?: 0.0) > 0.01 && it.percent <= 1.0 }
}

/** KOReader-sync timestamps are seconds; a few servers send milliseconds. */
private fun koSyncMillis(timestamp: Long): Long = if (timestamp in 1..9_999_999_999L) timestamp * 1000 else timestamp

/** The audiobook shape of a row's locator. */
private fun audiobookLocator(positionMs: Long): String = "{\"position\":$positionMs}"

/** The time (ms) in an audiobook locator; 0 is a time too (a book at its start). */
private fun audiobookLocatorMs(locator: String?): Long? {
    if (locator == null) return null
    return runCatching {
        Json.parseToJsonElement(locator).jsonObject["position"]?.jsonPrimitive?.long?.takeIf { it >= 0L }
    }.getOrNull()
}

/**
 * A comic/PDF locator pointing at [page]. The `href` is a placeholder — the reader
 * re-resolves the page against the open publication's reading order, so a stale href
 * from the previous position can't win. Kept valid so `Locator.fromJSON` accepts it.
 */
/**
 * issue #656 — [row], a comic, corrected to [percent] at its [lastPage]: the row's time stays, and
 * [send] marks it to send (it stays as it was otherwise). Pure, so it's unit-tested on its own.
 */
internal fun correctedComicRow(row: ReadingProgressEntity, percent: Double, lastPage: Int, send: Boolean): ReadingProgressEntity =
    row.copy(
        percent = percent,
        locator = locatorAtPage(lastPage, percent, ContentFormat.COMIC),
        dirty = send || row.dirty,
    )

private fun locatorAtPage(page: Int, percent: Double, format: ContentFormat): String =
    buildJsonObject {
        put("href", "sync")
        put("type", if (format == ContentFormat.PDF) "application/pdf" else "image/jpeg")
        put(
            "locations",
            buildJsonObject {
                put("position", page)
                put("totalProgression", percent.coerceIn(0.0, 1.0))
            },
        )
    }.toString()

/**
 * The progress to [ReadingProgressRepository.save] for a listener [positionMs] into an audiobook
 * [durationMs] long (0 when not known yet). A downloaded copy's `file://` address says nothing
 * about the file on the server, so it doesn't replace the saved one (issue #357).
 */
fun listeningProgress(
    serverId: String,
    bookId: String,
    positionMs: Long,
    durationMs: Long,
    title: String?,
    author: String?,
    coverUrl: String?,
    digestUrl: String?,
): ReadingProgress = ReadingProgress(
    serverId = serverId,
    bookId = bookId,
    percent = if (durationMs > 0L) (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0) else null,
    locator = "{\"position\":$positionMs}",
    title = title,
    author = author,
    coverUrl = coverUrl,
    format = ContentFormat.AUDIOBOOK,
    digestUrl = digestUrl?.takeUnless { it.startsWith("file:") },
)

/**
 * Stores where each book was left off, and keeps that position **two-way** with the server.
 *
 * The sync channel is chosen by server type and they are mutually exclusive:
 *  - **BookOrbit / Grimmory** → the server's own native progress API ([NativeProgressSync]),
 *    the exact one its web reader uses, so positions round-trip with the website.
 *  - **Generic OPDS servers** → the KOReader `kosync` protocol ([KoSyncRepository]).
 *
 * Phase 4 restructure (issue #126) — moved to commonMain; see [NativeProgressSync]'s doc
 * comment for the `@Inject`/`@Singleton` -> `:app`-hosted `@Provides` reasoning. Locator JSON
 * (audiobook position, comic/PDF page) is now built with `kotlinx.serialization.json` instead
 * of Android's bundled `org.json.JSONObject`, which isn't available on iOS.
 */
class ReadingProgressRepository(
    private val dao: ReadingProgressDao,
    private val koSync: KoSyncRepository,
    private val nativeSync: NativeProgressSync,
    private val librarySeeder: LibrarySeeder,
    private val serverRepository: ServerRepository,
    private val tokenManager: TokenManager,
    private val downloadRepository: DownloadRepository,
    private val appScope: CoroutineScope,
    private val io: CoroutineDispatcher,
    /** issue #822 — books on Peek: their places are kept back there instead of saved. */
    private val peekBooks: PeekBooks? = null,
) : ProgressSeeder {
    private val saves = Mutex()
    private val heldPlaces = HeldPlaces()
    private val pushes = LatestPerKey(appScope)

    fun observe(serverId: String, bookId: String): Flow<ReadingProgress?> =
        dao.observe(key(serverId, bookId)).map { it?.toDomain() }

    /** Started-but-unfinished books, most recently touched first. */
    fun observeInProgress(): Flow<List<ReadingProgress>> =
        dao.observeInProgress().map { list -> list.map { it.toDomain() } }

    /** Every progress row, keyed by "serverId::bookId". */
    fun observeAll(): Flow<Map<String, ReadingProgress>> =
        dao.observeAll().map { list -> list.map { it.toDomain() }.associateBy { it.key } }

    suspend fun get(serverId: String, bookId: String): ReadingProgress? = withContext(io) {
        dao.find(key(serverId, bookId))?.toDomain()
    }

    /**
     * issue #502 — puts a corrected [locator] and [percent] in [serverId]/[bookId]'s row without
     * counting it as reading: its time and unsynced flag stay as they were, so a sync doesn't
     * take it for a position newer than the server's.
     */
    suspend fun correctLocator(serverId: String, bookId: String, locator: String, percent: Double?) = withContext(io) {
        val row = dao.find(key(serverId, bookId)) ?: return@withContext
        dao.upsert(row.copy(locator = locator, percent = percent))
    }

    /** issue #507 — [serverId]'s server, unless the user has turned it off: then it isn't asked. */
    private suspend fun activeServer(serverId: String): Server? = serverRepository.get(serverId)?.takeIf { it.enabled }

    suspend fun usesBookOrbitEpubCfi(serverId: String): Boolean =
        serverRepository.get(serverId)?.type == ServerType.BOOKORBIT

    suspend fun epubSourceUrl(serverId: String, bookId: String, readerUrl: String?): String? =
        canonicalBookFileUrl(
            if (readerUrl?.startsWith("file:") == true) {
                downloadRepository.get(serverId, bookId)?.sourceUrl
            } else {
                readerUrl
            },
        )

    /**
     * issue #462 — asks the book's server for its position once as an EPUB opens, on every
     * server type: a clean local row takes it (so the reader opens there and says so), and the
     * same answer feeds the "Continue from" offer ([EpubOpenSync.resumeOffer]) when this device
     * has progress of its own not yet synced. Never pushes. A server that doesn't answer within
     * [OPEN_SYNC_TIMEOUT_MS] doesn't hold the book up: it opens at the local position.
     *
     * issue #620 — [format] is the book file's own: a MOBI, AZW3 or FB2 opens in the EPUB reader,
     * but its server keeps its place as that format's (a percentage, never an EPUB CFI).
     */
    suspend fun syncEpubOnOpen(
        serverId: String,
        bookId: String,
        sourceUrl: String?,
        format: ContentFormat = ContentFormat.EPUB,
    ): EpubOpenSync = withContext(io) {
        val progressKey = key(serverId, bookId)
        val row = dao.find(progressKey)
        val server = activeServer(serverId)
            ?: return@withContext EpubOpenSync(row?.toDomain(), null)
        val koSyncOnly = !usesNative(server) && usesKoSync(server)
        val remote = withTimeoutOrNull(OPEN_SYNC_TIMEOUT_MS) {
            if (usesNative(server)) {
                nativeSync.pull(server, bookId, format, serverFileUrl(serverId, bookId, sourceUrl))
            } else if (koSyncOnly) {
                digestSourceFor(serverId, bookId, sourceUrl)?.let { source ->
                    runCatching { koSync.pull(server, progressKey, source) }.getOrNull()
                }?.let { NativeProgress(percent = it.percentage, updatedAtMillis = koSyncMillis(it.timestamp)) }
            } else null
        } ?: return@withContext EpubOpenSync(dao.find(progressKey)?.toDomain(), null)

        saves.withLock {
            val current = dao.find(progressKey)
            val taken = when {
                row == null -> ReadingProgressEntity(
                    key = progressKey,
                    serverId = serverId,
                    bookId = bookId,
                    percent = remote.percent,
                    // issue #354 — Storyteller's own locator, so the book opens at that spot.
                    locator = remote.locator,
                    updatedAt = remote.updatedAtMillis ?: currentTimeMillis(),
                    format = format.name,
                    digestUrl = sourceUrl,
                    epubCfi = remote.epubCfi,
                ).takeIf { current == null && remote.percent in 0.0..1.0 && (remote.percent > 0.0 || remote.epubCfi != null) }
                koSyncOnly -> current?.takeIf { it == row }
                    ?.let { adoptedKoSyncRow(it, format, remote.percent, remote.updatedAtMillis ?: 0L) }
                else -> adoptedEpubOnOpen(row, current, sourceUrl, server.type == ServerType.BOOKORBIT, remote, format)
            }
            taken?.let { dao.upsert(it) }
            EpubOpenSync(dao.find(progressKey)?.toDomain(), remote)
        }
    }

    suspend fun consumeSyncNotice(progress: ReadingProgress) = saves.withLock {
        val from = progress.syncFromPercent ?: return@withLock
        dao.clearSyncNoticeIfUnchanged(progress.key, progress.percent, progress.epubCfi, from)
    }

    /** True when [server] syncs progress through its native API rather than kosync. */
    private fun usesNative(server: Server): Boolean = nativeSync.supports(server)

    private suspend fun usesKoSync(server: Server): Boolean =
        !usesNative(server) && koSync.isConfigured(server)

    /**
     * issue #542 — a server with its own sync can also send its progress to a sync server, so
     * KOReader on other devices stays in step. Sent only: the server's own position stays the
     * one the app reads back. KOReader has no audiobooks, so those aren't sent.
     */
    private suspend fun alsoSendToSyncServer(server: Server, progress: ReadingProgress, percent: Double) {
        if (!usesNative(server) || progress.format == ContentFormat.AUDIOBOOK || !koSync.isConfigured(server)) return
        val source = digestSourceFor(progress.serverId, progress.bookId, progress.digestUrl) ?: return
        runCatching { koSync.push(server, progress.key, source, percent.coerceIn(0.0, 1.0)) }
    }

    /**
     * Persist a position update. Metadata fields ([ReadingProgress.title] etc.) are merged —
     * a null on [progress] keeps whatever the row already had. When [progress] carries a
     * percentage it is also pushed to the server.
     *
     * issue #398 — quick successive seeks save faster than a server answers. Positions are
     * written in the order of the calls, and a push still waiting when the same book has a newer
     * one is dropped, so an older position never lands last.
     */
    suspend fun save(progress: ReadingProgress, chosenByHand: Boolean = false): Unit = saves.withLock {
        // issue #822 — a book on Peek: a reader's place isn't saved or sent. A place set by hand
        // (Mark as read or unread) still is.
        if (!chosenByHand && peekBooks?.keepsBack(progress) == true) return@withLock
        if (!heldPlaces.keeps(progress)) write(progress)
    }

    /**
     * issue #738 — this book's place isn't saved, or sent, until [releasePlace]: it's playing
     * from its downloaded copy, and its server hasn't said yet whether it has a later place.
     */
    suspend fun holdPlace(serverId: String, bookId: String) = saves.withLock { heldPlaces.hold(key(serverId, bookId)) }

    /** Ends [holdPlace]. The last place kept meanwhile is saved now, or dropped unless [save]. */
    suspend fun releasePlace(serverId: String, bookId: String, save: Boolean) = saves.withLock {
        val last = heldPlaces.release(key(serverId, bookId))
        if (save && last != null && peekBooks?.keepsBack(last) != true) write(last)
    }

    private suspend fun write(progress: ReadingProgress): Unit = withContext(io) {
        val merged = mergedRow(dao.find(progress.key), progress, currentTimeMillis())
        dao.upsert(merged)

        if (progress.percent != null) {
            val domain = merged.toDomain()
            pushes.submit(merged.key) { pushToServer(domain) }
        }
    }

    /** issue #251 — "Remove from Continue reading". Nothing changes on the server; the book
     *  just stays off the Continue shelves until it's read further (see [ReadingProgress.isHiddenFromContinue]). */
    suspend fun hideFromContinue(serverId: String, bookId: String) = withContext(io) {
        val row = dao.find(key(serverId, bookId)) ?: return@withContext
        dao.upsert(row.copy(hiddenAtPercent = row.percent ?: 0.0))
    }

    /**
     * issue #656 — corrects a comic's saved place to [percent] at its [lastPage], keeping the
     * row's time (it isn't a new read, so it doesn't jump to the front of Continue reading). With
     * [send], it goes to the server the way any saved place does: the row is marked to send and
     * pushed now, and a push that doesn't land is sent again by the next sync. Without, the row
     * stays as confirmed or unconfirmed as it was.
     */
    suspend fun correctComicPlace(serverId: String, bookId: String, percent: Double, lastPage: Int, send: Boolean) = withContext(io) {
        saves.withLock {
            val row = dao.find(key(serverId, bookId)) ?: return@withLock
            val corrected = correctedComicRow(row, percent, lastPage, send)
            dao.upsert(corrected)
            if (send) {
                val domain = corrected.toDomain()
                pushes.submit(corrected.key) { pushToServer(domain) }
            }
        }
    }

    /** Undo for [hideFromContinue]. */
    suspend fun unhideFromContinue(serverId: String, bookId: String) = withContext(io) {
        val row = dao.find(key(serverId, bookId)) ?: return@withContext
        dao.upsert(row.copy(hiddenAtPercent = null))
    }

    /**
     * issue #251 — drops progress rows for books that no longer exist on [serverId]. A book
     * deleted, or re-imported under a new id, server-side left its old row behind forever: the
     * seeder adds the new id's row, nothing removes the old one, and Home showed the book twice
     * (the stale copy's tap failing on a 404).
     *
     * Only rows the server *didn't* list in this pass's continue lists ([seen]) are checked,
     * so a normal sync costs nothing extra; each is confirmed gone via [isGone] (a real 404)
     * before anything is deleted. Rows with an unconfirmed local change, or an offline copy
     * that can still be read, are left alone. Returns how many rows were removed.
     */
    suspend fun pruneGone(
        serverId: String,
        seen: Set<String>,
        isGone: suspend (bookId: String) -> Boolean,
    ): Int = withContext(io) {
        val rows = dao.all()
        val downloaded = rows
            .filter { downloadRepository.get(it.serverId, it.bookId)?.status == DownloadStatus.DONE }
            .map { it.key }
            .toSet()
        var removed = 0
        val serverType = serverRepository.get(serverId)?.type
        for (row in pruneCandidates(rows, serverId, seen, downloaded, serverType)) {
            if (isGone(row.bookId)) {
                dao.deleteByKey(row.key)
                removed++
            }
        }
        removed
    }

    /**
     * issue #755 — [bookIds] (on [serverId]) are BookOrbit books merged with their audiobook (issue
     * #873, or Audiobookshelf items holding an audiobook and an ebook). The app listed some as
     * audiobooks under the book's own id, which is now the text's; their place
     * moves to the audiobook half ([AudiobookHalf]) unless the half has one already, and a copy
     * kept offline as an audiobook is removed (the half can be downloaded again).
     */
    suspend fun moveAudiobooksToHalves(serverId: String, bookIds: List<String>) = withContext(io) {
        for (bookId in bookIds) {
            if (AudiobookHalf.isHalf(bookId)) continue
            val halfKey = key(serverId, AudiobookHalf.idOf(bookId))
            saves.withLock {
                val row = dao.find(key(serverId, bookId))
                if (row != null && row.format == ContentFormat.AUDIOBOOK.name) {
                    movedAudiobookRow(row, halfKey, dao.find(halfKey))?.let { dao.upsert(it) }
                    dao.deleteByKey(row.key)
                }
            }
            if (downloadRepository.get(serverId, bookId)?.format == ContentFormat.AUDIOBOOK) {
                downloadRepository.remove(serverId, bookId)
            }
        }
    }

    suspend fun clear(serverId: String, bookId: String) = withContext(io) {
        dao.deleteByKey(key(serverId, bookId))
    }

    /**
     * Fill the Library's "Continue" shelves from [server]'s own in-progress lists (its web
     * app's "continue reading" / "continue listening"). Runs when a server is added and on
     * every [syncProgress]. Only adds books not already tracked here — a local position,
     * which may be newer, is never overwritten.
     */
    suspend fun seedFromServer(serverId: String) = withContext(io) {
        val server = serverRepository.get(serverId) ?: return@withContext
        seedFromServer(server)
    }

    /** Fire-and-forget [seedFromServer] — for right after a server is added. */
    override fun seedFromServerAsync(serverId: String) {
        appScope.launch { runCatching { seedFromServer(serverId) } }
    }

    private suspend fun seedFromServer(server: Server) {
        if (!usesNative(server)) return
        persistSeeded(server, librarySeeder.inProgress(server))
    }

    /**
     * Persist newly-seen "continue" rows. A book already tracked here is left alone — its
     * local position may be newer than the server's list.
     *
     * issue #211 — stamping local `now()` for every row makes "recency" really mean
     * "whenever this device happened to first see the book", which differs device to
     * device. Grimmory's per-book progress endpoint has a real server-side timestamp
     * ([NativeProgressSync.pull]'s `updatedAtMillis`, already parsed from `lastReadTime`/
     * per-format `updatedAt`) — fetched here per row so seeded rows sort consistently
     * across devices. BookOrbit has no equivalent field anywhere in its API (investigated
     * for #211) — its rows keep the local-seed-time fallback.
     */
    private suspend fun persistSeeded(server: Server, rows: List<ReadingProgress>) {
        // issue #755 — a merged BookOrbit book's audiobook (issue #873, or an Audiobookshelf item's),
        // listed on its own: what was kept for it under the book's id moves to its half first, so
        // it isn't seeded a second time.
        if (AudiobookHalf.syncsPlace(server.type)) {
            moveAudiobooksToHalves(server.id, rows.mapNotNull { AudiobookHalf.bookIdOf(it.bookId) })
        }
        val now = currentTimeMillis()
        backfillSeries(rows)
        // issue #932 — nor is a book already being read here in another of its formats.
        val inOtherFormats = dao.all().filter { FormatCopy.isCopy(it.bookId) }.mapTo(HashSet()) { FormatCopy.wholeId(it.key) }
        val eligible = rows.filter { it.percent != null && it.key !in inOtherFormats && dao.find(it.key) == null }
        if (eligible.isEmpty()) return

        // issue #352 — Audiobookshelf's list already says when each was last used.
        val realUpdatedAt: Map<String, Long> = if (server.type == ServerType.AUDIOBOOKSHELF) {
            eligible.filter { it.updatedAt > 0L }.associate { it.key to it.updatedAt }
        } else if (server.type == ServerType.GRIMMORY) {
            eligible.chunked(PROGRESS_SYNC_CONCURRENCY).flatMap { chunk ->
                coroutineScope {
                    chunk.map { row ->
                        async {
                            val format = row.format ?: ContentFormat.EPUB
                            row.key to nativeSync.pull(server, row.bookId, format, row.digestUrl)?.updatedAtMillis
                        }
                    }.awaitAll()
                }
            }.mapNotNull { (key, at) -> at?.let { key to it } }.toMap()
        } else {
            emptyMap()
        }

        for (row in eligible) {
            val updatedAt = realUpdatedAt[row.key] ?: now
            dao.upsert(ReadingProgressEntity.fromDomain(row.copy(updatedAt = updatedAt)))
        }
    }

    /**
     * issue #257 — rows tracked before series numbers were cached (or first seen by a reader
     * that didn't know the series) pick it up from the server's own "continue" list, without
     * touching anything else about the row — position, recency and `dirty` all stay exactly
     * as they were.
     */
    private suspend fun backfillSeries(rows: List<ReadingProgress>) {
        for (row in rows) {
            if (row.series == null && row.seriesIndex == null) continue
            val existing = dao.find(row.key) ?: continue
            // issue #282 — a row with the series name but no number (recorded when the server
            // didn't have one yet) was skipped too, so its badge never appeared; fill whichever
            // half is missing.
            if (existing.series != null && existing.seriesIndex != null) continue
            dao.upsert(
                existing.copy(
                    series = existing.series ?: row.series,
                    seriesIndex = existing.seriesIndex ?: row.seriesIndex,
                ),
            )
        }
    }

    /**
     * issue #282 — bring a tracked book's series name/number in line with the server's current
     * detail (Book Detail calls this when it loads), so a badge missing or out of date on
     * Home's shelves is fixed by just opening the book's page. Position, recency and `dirty`
     * are left alone; nothing happens if the book isn't tracked or nothing changed.
     */
    suspend fun updateSeries(serverId: String, bookId: String, series: String?, seriesIndex: Double?) = withContext(io) {
        if (series == null && seriesIndex == null) return@withContext
        val existing = dao.find(key(serverId, bookId)) ?: return@withContext
        if (existing.series == series && existing.seriesIndex == seriesIndex) return@withContext
        dao.upsert(existing.copy(series = series, seriesIndex = seriesIndex))
    }

    /**
     * The position (ms) an audiobook should resume at: the server's, when it's reachable and
     * has one — the server is the cross-device source of truth, and that includes reflecting
     * an explicit reset (issue #216; before this it was "furthest of local and server, never
     * rewinds", which is exactly what let a stale local cache silently outrun a reset). Falls
     * back to [localMs] only when the server can't be reached at all, or has nothing recorded.
     */
    suspend fun audiobookResumeMs(
        serverId: String,
        bookId: String,
        digestUrl: String?,
        durationMs: Long,
        localMs: Long,
    ): Long = serverAudiobookPositionMs(serverId, bookId, digestUrl, durationMs) ?: localMs

    /**
     * Where the book's server, or the sync server it uses, has an audiobook (ms): null when it
     * has no place, or can't be reached.
     */
    suspend fun serverAudiobookPositionMs(
        serverId: String,
        bookId: String,
        digestUrl: String?,
        durationMs: Long,
    ): Long? = withContext(io) {
        if (durationMs <= 0L) return@withContext null
        val server = activeServer(serverId) ?: return@withContext null
        if (keepsPlaceOnDevice(bookId, server.type)) return@withContext null
        if (usesNative(server)) {
            nativeAudiobookPositionMs(serverId, bookId, digestUrl, durationMs)
        } else if (usesKoSync(server)) {
            withTimeoutOrNull(OPEN_SYNC_TIMEOUT_MS) {
                digestSourceFor(serverId, bookId, digestUrl)?.let { source ->
                    runCatching { koSync.pull(server, key(serverId, bookId), source) }.getOrNull()
                }
            }?.let { (it.percentage.coerceIn(0.0, 1.0) * durationMs).toLong() }
        } else {
            null
        }
    }

    /**
     * issue #216 — the server's raw audiobook position (ms), **not** blended with local like
     * [audiobookResumeMs]'s "furthest wins, never rewind" — so a caller that needs to know
     * whether the two genuinely *disagree* (rather than just picking one silently) can compare
     * this against whatever position it already has. Null when the server has nothing, or the
     * pull fails.
     */
    suspend fun nativeAudiobookPositionMs(
        serverId: String,
        bookId: String,
        digestUrl: String?,
        durationMs: Long,
    ): Long? = withContext(io) {
        if (durationMs <= 0L) return@withContext null
        val server = activeServer(serverId)?.takeIf { usesNative(it) } ?: return@withContext null
        if (keepsPlaceOnDevice(bookId, server.type)) return@withContext null
        val pulled = withTimeoutOrNull(OPEN_SYNC_TIMEOUT_MS) { nativeSync.pull(server, bookId, ContentFormat.AUDIOBOOK, digestUrl) }
        pulled?.let { np ->
            np.positionMs ?: (np.percent.coerceIn(0.0, 1.0) * durationMs).toLong()
        }
    }

    /**
     * The server's position when it is meaningfully ahead of [localPercent] — for the
     * comic / PDF readers' "Continue from page N" prompt. Native-sync servers only;
     * carries the exact page when the server has one.
     */
    suspend fun nativeRemoteAhead(
        serverId: String,
        bookId: String,
        format: ContentFormat,
        digestUrl: String?,
        localPercent: Double?,
    ): NativeProgress? = nativePosition(serverId, bookId, format, digestUrl)?.aheadOf(localPercent)

    /**
     * issue #707 — the server's position for a comic or PDF, wherever this device is: asked for
     * while the file opens, and held against the local place once that's known ([aheadOf]). As
     * for an EPUB ([syncEpubOnOpen]), a server that doesn't answer in [OPEN_SYNC_TIMEOUT_MS]
     * doesn't hold the book up.
     */
    suspend fun nativePosition(
        serverId: String,
        bookId: String,
        format: ContentFormat,
        digestUrl: String?,
    ): NativeProgress? = withContext(io) {
        val server = activeServer(serverId) ?: return@withContext null
        if (!usesNative(server) || keepsPlaceOnDevice(bookId, server.type)) return@withContext null
        withTimeoutOrNull(OPEN_SYNC_TIMEOUT_MS) {
            nativeSync.pull(server, bookId, format, serverFileUrl(serverId, bookId, digestUrl))
        }
    }

    /**
     * Reconcile every in-progress book with its server **both ways** on that server's channel:
     * adopt the server's position when newer, push ours when newer or when the server has
     * nothing yet. The returned [SyncReport] names any server that couldn't be reached.
     */
    suspend fun syncProgress(): SyncReport = withContext(io) {
        val at = currentTimeMillis()
        val allServers = serverRepository.servers.first()
        val failures = mutableListOf<ServerSyncFailure>()
        val seen = mutableMapOf<String, Set<String>>()

        // Renew any session that's close to expiring before it's needed below — cheap when
        // the token is still fresh, and it keeps idle OIDC refresh tokens alive.
        allServers.forEach { server -> runCatching { tokenManager.refreshIfStale(server) } }

        // Touch every sync server a library uses (issue #542) so each records a "last synced"
        // time even with nothing in progress right now.
        allServers
            .filter { it.enabled }
            .mapNotNull { server -> server.syncServerId?.takeIf { koSync.isConfigured(server) }?.let { server } }
            .distinctBy { it.syncServerId }
            .forEach { server -> runCatching { koSync.verify(server) } }

        // Pull each native server's own "continue" lists so books in progress elsewhere show
        // up on the Library shelves even if they were never opened in this app. This is also
        // the reachability probe for the pass — a failure here means we skip that server's
        // rows below rather than hammering it, and report it.
        allServers.filter { usesNative(it) }.forEach { server ->
            when (val result = librarySeeder.inProgressResult(server)) {
                is Outcome.Success -> {
                    persistSeeded(server, result.value)
                    seen[server.id] = result.value.map { it.bookId }.toSet()
                }
                is Outcome.Failure -> failures += ServerSyncFailure(
                    server.id, server.displayName, result.error.toSyncReason(),
                )
            }
        }
        val failedIds = failures.mapTo(mutableSetOf()) { it.serverId }

        val rows = dao.all()
        val servers = rows.map { it.serverId }.distinct()
            .mapNotNull { id -> activeServer(id)?.let { id to it } }
            .toMap()

        // issue #154 — reconcile rows PROGRESS_SYNC_CONCURRENCY at a time rather than one at a
        // time; each row is an independent network round-trip (or two), so a library with
        // hundreds of tracked rows no longer syncs them fully serially.
        rows.chunked(PROGRESS_SYNC_CONCURRENCY).forEach { chunk ->
            coroutineScope {
                chunk.map { row -> async { reconcileRow(row, servers[row.serverId], failedIds) } }.awaitAll()
            }
        }

        SyncReport(at = at, failures = failures, seenOnServer = seen)
    }

    /** One [row]'s share of [syncProgress]'s reconciliation pass — pulled out so it can run
     * concurrently with other rows' instead of blocking the whole sync on each one in turn. */
    private suspend fun reconcileRow(
        row: ReadingProgressEntity,
        server: Server?,
        failedIds: Set<String>,
    ) {
        if (server == null || server.id in failedIds) return
        // issue #617 — a book's narration, and an audiobook half, are kept on this device only
        // (issue #755 — but BookOrbit's audiobook halves sync).
        if (keepsPlaceOnDevice(row.bookId, server.type)) return
        val localPercent = row.percent ?: return
        val format = row.format?.let { runCatching { ContentFormat.valueOf(it) }.getOrNull() }
            ?: ContentFormat.EPUB
        val domain = row.toDomain()

        if (usesNative(server)) {
            // issue #214 — a server with no real progress timestamp (BookOrbit) can't tell
            // "genuinely more advanced" from "just hasn't synced" by comparing percentages;
            // an explicit reset (mark unread) *lowers* percent, and the old percent-diff
            // heuristic read that as every other device being "ahead" and pushed their stale
            // cache right back over it. `dirty` is real information a clock isn't: it's set
            // the moment this device makes a local change, and cleared only once the push
            // actually lands — so a dirty row still fights for its change, and a clean one
            // (nothing unconfirmed here) simply trusts whatever the server currently says.
            if (row.dirty) {
                val pushed = nativeSync.push(
                    server, row.bookId, format, row.digestUrl, localPercent, positionMsOf(domain),
                    positionOf(domain, server),
                )
                if (pushed) confirmPushed(domain)
                alsoSendToSyncServer(server, domain, localPercent)
            } else {
                val native = nativeSync.pull(server, row.bookId, format, row.digestUrl)
                if (native != null) saves.withLock {
                    val current = dao.find(row.key)
                    if (current != null && !current.dirty && current.percent == row.percent &&
                        current.locator == row.locator && current.epubCfi == row.epubCfi &&
                        current.digestUrl == row.digestUrl) {
                        adoptedRow(current, format, native)?.let { dao.upsert(it) }
                    }
                }
            }
        } else if (usesKoSync(server)) {
            val source = digestSourceFor(row.serverId, row.bookId, row.digestUrl) ?: return
            val remote = runCatching { koSync.pull(server, row.key, source) }.getOrNull()
            if (remote == null) {
                runCatching { koSync.push(server, row.key, source, localPercent.coerceIn(0.0, 1.0)) }
            } else {
                val remoteMillis = koSyncMillis(remote.timestamp)
                val adopted = adoptedKoSyncRow(row, format, remote.percentage, remoteMillis)
                when {
                    adopted != null ->
                        saves.withLock {
                            val current = dao.find(row.key)
                            if (current != null && current.percent == row.percent && current.locator == row.locator &&
                                current.updatedAt == row.updatedAt) {
                                adoptedKoSyncRow(current, format, remote.percentage, remoteMillis)?.let { dao.upsert(it) }
                            }
                        }
                    localPercent - remote.percentage > 0.001 ->
                        runCatching { koSync.push(server, row.key, source, localPercent.coerceIn(0.0, 1.0)) }
                }
            }
        }
    }

    private fun DexxiconError.toSyncReason(): SyncFailureReason = when (this) {
        is DexxiconError.Network -> SyncFailureReason.OFFLINE
        is DexxiconError.Unauthorized -> SyncFailureReason.SIGN_IN_REQUIRED
        else -> SyncFailureReason.SERVER_ERROR
    }

    /** issue #214 — clears the row's dirty flag once the push of [progress] actually lands. This
     *  runs on [appScope] after [save] has already returned, so a newer position could have been
     *  saved in the meantime; that one stays dirty. */
    private suspend fun pushToServer(progress: ReadingProgress) {
        val percent = progress.percent ?: return
        // issue #617 — a book's narration played on its own, and an audiobook half, are kept on
        // this device only: the server knows no narration, and an audiobook half is the book.
        // issue #755 — except on BookOrbit, which keeps the audiobook's place apart from the text's.
        val serverType = serverRepository.get(progress.serverId)?.type
        if (keepsPlaceOnDevice(progress.bookId, serverType)) {
            confirmPushed(progress)
            return
        }
        // A turned-off server (issue #507) isn't sent anything; the row stays dirty, and the
        // next sync after it's turned on pushes it.
        val server = activeServer(progress.serverId) ?: return
        val format = progress.format ?: ContentFormat.EPUB

        val pushed = if (usesNative(server)) {
            nativeSync.push(
                server, progress.bookId, format, progress.digestUrl,
                percent, positionMsOf(progress), positionOf(progress, server),
            )
        } else if (usesKoSync(server)) {
            digestSourceFor(progress.serverId, progress.bookId, progress.digestUrl)?.let { source ->
                runCatching { koSync.push(server, progress.key, source, percent.coerceIn(0.0, 1.0)) }.isSuccess
            } ?: false
        } else {
            false
        }
        if (pushed) confirmPushed(progress)
        alsoSendToSyncServer(server, progress, percent)
    }

    /** Takes turns with [save], so a save that read the row while it was still dirty can't write
     *  that back after this. */
    private suspend fun confirmPushed(pushed: ReadingProgress) = saves.withLock {
        dao.clearDirtyIfUnchanged(pushed.key, pushed.percent, pushed.locator, pushed.epubCfi)
    }

    /** Audiobook position in ms, parsed from the `{"position":<ms>}` locator. */
    private fun positionMsOf(progress: ReadingProgress): Long? =
        // 0 is a position too: a skip back to the start has to reach the server (#398).
        if (progress.format == ContentFormat.AUDIOBOOK) audiobookLocatorMs(progress.locator) else null

    private fun positionOf(progress: ReadingProgress, server: Server): String? =
        if (progress.format == ContentFormat.EPUB && server.type == ServerType.BOOKORBIT) {
            progress.epubCfi
        } else if (progress.format == ContentFormat.EPUB &&
            (server.type == ServerType.STORYTELLER || server.type == ServerType.WEBDAV)
        ) {
            // issue #354 — Storyteller stores the reader's own Readium locator; issue #616 — so
            // does a WebDAV book's progress file.
            progress.locator
        } else {
            pageOf(progress)
        }

    /**
     * Comic / PDF 1-based page as a plain string, parsed from the Readium locator's
     * `locations.position`. The native servers store this as an integer, so it must be
     * clean — anything else is dropped (they `Integer.parseInt` it).
     */
    private fun pageOf(progress: ReadingProgress): String? {
        if (progress.format != ContentFormat.COMIC && progress.format != ContentFormat.PDF) return null
        val loc = progress.locator ?: return null
        return runCatching {
            Json.parseToJsonElement(loc).jsonObject["locations"]?.jsonObject?.get("position")
                ?.jsonPrimitive?.int?.takeIf { it > 0 }?.toString()
        }.getOrNull()
    }

    /**
     * issue #357 — iOS's readers pass a downloaded book's own `file://` address here, which says
     * nothing about the file on the server (BookOrbit's progress is keyed by it); the address
     * saved when the book was opened does.
     */
    private suspend fun serverFileUrl(serverId: String, bookId: String, digestUrl: String?): String? =
        digestUrl?.takeUnless { it.startsWith("file:") } ?: dao.find(key(serverId, bookId))?.digestUrl

    private suspend fun digestSourceFor(
        serverId: String,
        bookId: String,
        digestUrl: String?,
    ): DigestSource? =
        downloadRepository.localFile(serverId, bookId)?.let { DigestSource.LocalFile(it) }
            ?: digestUrl?.let { DigestSource.Remote(it) }

    private fun key(serverId: String, bookId: String) = "$serverId::$bookId"
}
