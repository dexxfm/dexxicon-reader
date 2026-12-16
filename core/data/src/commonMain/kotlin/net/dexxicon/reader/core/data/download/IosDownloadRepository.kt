package net.dexxicon.reader.core.data.download

import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.data.media.ALL_AUDIO_EXTENSIONS
import net.dexxicon.reader.core.data.media.AUDIO_HEADER_BYTES
import net.dexxicon.reader.core.data.media.audioExtensionsOf
import net.dexxicon.reader.core.data.media.audioTypeOfHeader
import net.dexxicon.reader.core.data.unreachableMessage
import net.dexxicon.reader.core.database.dao.DownloadDao
import net.dexxicon.reader.core.database.entity.DownloadEntity
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadPart
import net.dexxicon.reader.core.model.DownloadPartsCodec
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.downloadParts
import net.dexxicon.reader.core.model.localTracks
import net.dexxicon.reader.core.model.UNKNOWN_AUDIO_EXTENSION
import net.dexxicon.reader.core.model.fileExtension
import kotlinx.io.IOException
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use

/**
 * Real, Ktor-backed [DownloadRepository] (issue #174) — no `WorkManager` equivalent exists on
 * iOS, so this streams each download in a plain coroutine on [appScope] instead, tracked in
 * [jobs] so [remove]/[removeAllForServer] can cancel an in-flight one the same way Android's
 * `workManager.cancelUniqueWork` does. [dao] is the exact same commonMain `DownloadDao` Android
 * uses (same `downloads` table), so a book downloaded here shows up identically in Library/Home.
 *
 * Deliberately out of scope, matching what was actually asked for and verified this pass:
 * downloads only run while the app is in the foreground (no `URLSession` background-transfer
 * task — that needs app-delegate plumbing `iosApp` doesn't have yet) and [AppPreferences
 * .downloadsWifiOnly][net.dexxicon.reader.core.datastore.AppPreferences.downloadsWifiOnly]
 * isn't enforced (Darwin's `HttpClientEngine` has no per-request network-type constraint the
 * way `WorkManager`'s `Constraints` does). Both are real gaps for later work, not silently
 * pretended-away: the storage-limit check below still applies, matching Android.
 *
 * issue #719 — a download ends with the app, so [resumeInterrupted] starts the unfinished ones
 * again when it opens. Only [documentsDir] is iOS's own: the rest is here in commonMain so the
 * PC's tests can run it.
 */
class IosDownloadRepository(
    private val httpClient: HttpClient,
    private val dao: DownloadDao,
    /** The storage limit picked in Settings, in bytes; null for none. */
    private val downloadLimitBytes: suspend () -> Long?,
    private val appScope: CoroutineScope,
    private val io: CoroutineDispatcher,
    /** The app's Documents directory as it is today: iOS can move it (issue #337). */
    private val documentsDir: () -> String,
) : DownloadRepository {
    override val supportsDownloads: Boolean = true

    private val fs = FileSystem.SYSTEM
    private val jobsMutex = Mutex()
    private val jobs = mutableMapOf<String, Job>()

    /** One look at a time, so nobody is given a name that's just being changed (issue #742). */
    private val namingMutex = Mutex()

    override val downloads: Flow<List<Download>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    override val usedBytes: Flow<Long> =
        dao.observeAll().map { list -> list.sumOf { it.approxBytes() } }

    private fun DownloadEntity.approxBytes(): Long =
        totalBytes ?: downloadedBytes.takeIf { it > 0L } ?: 0L

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    override val messages: SharedFlow<String> = _messages.asSharedFlow()

    override fun download(serverId: String, bookId: String): Flow<Download?> =
        dao.observe(key(serverId, bookId)).map { it?.toDomain() }

    override suspend fun get(serverId: String, bookId: String): Download? = withContext(io) {
        dao.find(key(serverId, bookId))?.toDomain()
    }

    override suspend fun updateSeries(serverId: String, bookId: String, series: String?, seriesIndex: Double?) {
        withContext(io) { dao.updateSeries("$serverId::$bookId", series, seriesIndex) }
    }

    override suspend fun enqueue(detail: BookDetail): EnqueueResult = withContext(io) {
        // issue #349 — read page by page from the server: there's no file to save.
        if (detail.pageStream != null) return@withContext EnqueueResult.NoFile
        val s = detail.summary
        // issue #674 — an audiobook made of several files is saved file by file.
        val parts = detail.audio?.downloadParts().orEmpty()
        val sourceUrl = (detail.acquisitions.firstOrNull { it.format == s.format } ?: detail.primaryAcquisition)?.href
            ?: parts.firstOrNull()?.url
            ?: return@withContext EnqueueResult.NoFile

        val limit = downloadLimitBytes()
        val needed = detail.fileSizeBytes
            ?: parts.takeIf { p -> p.isNotEmpty() && p.all { it.sizeBytes != null } }?.sumOf { it.sizeBytes!! }
            ?: 0L
        if (limit != null && needed > 0L) {
            fun sizeOf(d: Download) = d.totalBytes ?: d.downloadedBytes.coerceAtLeast(0L)
            val all = downloads.first()
            // Don't count an existing copy of this same book against the limit (re-download).
            val alreadyHeld = all.firstOrNull { it.serverId == s.serverId && it.bookId == s.id }
                ?.let(::sizeOf) ?: 0L
            val projected = all.sumOf(::sizeOf) - alreadyHeld + needed
            if (projected > limit) {
                _messages.tryEmit(
                    "Not downloaded — it would exceed your ${formatGb(limit)} storage limit. " +
                        "Free up space or raise the limit in Settings.",
                )
                return@withContext EnqueueResult.OverLimit(
                    neededBytes = needed,
                    usedBytes = (all.sumOf(::sizeOf) - alreadyHeld).coerceAtLeast(0L),
                    limitBytes = limit,
                )
            }
        }

        val entity = DownloadEntity.new(
            serverId = s.serverId,
            bookId = s.id,
            title = s.title,
            authors = s.authors,
            series = s.series,
            coverUrl = s.coverUrl,
            format = s.format,
            sourceUrl = sourceUrl,
            durationMs = detail.audio?.durationMs,
            seriesIndex = s.seriesIndex,
            parts = parts,
            chapters = detail.audio?.chapters.orEmpty().takeIf { parts.isNotEmpty() }.orEmpty(),
        )
        // issue #674 — files kept from an earlier try are reused only for the same files.
        if (dao.find(entity.key)?.audioParts != entity.audioParts) {
            cancelJob(entity.key)
            runCatching { fs.deleteRecursively(partsFolder(s.serverId, s.id)) }
        }
        dao.upsert(entity)
        startDownload(entity.key)
        EnqueueResult.Queued
    }

    /**
     * issue #719 — starts the downloads the app was closed in the middle of. A file starts over;
     * an audiobook made of several files keeps the ones it has. Called once, as the app opens.
     */
    suspend fun resumeInterrupted() = withContext(io) {
        dao.activeDownloads().forEach { entity ->
            val running = jobsMutex.withLock { jobs[entity.key]?.isActive == true }
            if (!running) startDownload(entity.key)
        }
    }

    private suspend fun startDownload(key: String) = jobsMutex.withLock {
        val previous = jobs[key]
        previous?.cancel()
        jobs[key] = appScope.launch(io) {
            // Both write to the same file, so the one before has to be gone first.
            withContext(NonCancellable) { previous?.join() }
            runDownload(key)
        }
    }

    private suspend fun runDownload(key: String) {
        val entity = dao.find(key) ?: return
        val parts = DownloadPartsCodec.decode(entity.audioParts).first
        if (parts.isNotEmpty()) return downloadParts(key, parts, partsFolder(entity.serverId, entity.bookId))
        fs.createDirectories(booksDir(entity.serverId))
        val target = targetFile(entity)
        val partial = partialFile(target)

        try {
            mark(key, DownloadStatus.RUNNING, 0L, null, null, null)
            httpClient.prepareGet(entity.sourceUrl).execute { response ->
                val total = response.contentLength()?.takeIf { it > 0 }
                val channel = response.bodyAsChannel()
                fs.sink(partial).buffer().use { sink ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    var lastReported = 0L
                    while (!channel.isClosedForRead) {
                        val read = channel.readAvailable(buffer, 0, buffer.size)
                        if (read <= 0) continue
                        sink.write(buffer, 0, read)
                        downloaded += read
                        if (downloaded - lastReported >= REPORT_EVERY_BYTES) {
                            mark(key, DownloadStatus.RUNNING, downloaded, total, null, null)
                            lastReported = downloaded
                        }
                    }
                }
            }
            fs.atomicMove(partial, target)
            val saved = if (entity.isAudiobook) namedForItsType(target) else target
            // A copy from before, when the server had another kind of file.
            (namesOf(entity) - saved).forEach { fs.delete(it, mustExist = false) }
            val size = fs.metadata(saved).size ?: 0L
            mark(key, DownloadStatus.DONE, size, size, saved.toString(), null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ResponseException) {
            fail(key, partial, "Server returned HTTP ${e.response.status.value}")
        } catch (e: Exception) {
            fail(key, partial, reason(e))
        }
    }

    /**
     * issue #674 — an audiobook made of several files: each is saved in turn into [folder] as
     * `001.mp3`, `002.mp3`, ... Files finished on an earlier try are kept, so a retry carries on
     * where the last one stopped. Progress is the whole book's.
     */
    private suspend fun downloadParts(key: String, parts: List<DownloadPart>, folder: Path) {
        fs.createDirectories(folder)
        val progress = PartsProgress(
            parts,
            parts.indices.mapNotNull { i ->
                fs.metadataOrNull(folder / parts[i].fileName(i))?.takeIf { it.isRegularFile }?.let { i to (it.size ?: 0L) }
            }.toMap(),
        )
        var partial: Path? = null
        try {
            mark(key, DownloadStatus.RUNNING, progress.savedBytes, progress.totalBytes(), null, null)
            for ((index, part) in parts.withIndex()) {
                if (progress.isSaved(index)) continue
                val target = folder / part.fileName(index)
                val inFlight = folder / "${target.name}.part"
                partial = inFlight
                httpClient.prepareGet(part.url).execute { response ->
                    val channel = response.bodyAsChannel()
                    fs.sink(inFlight).buffer().use { sink ->
                        val buffer = ByteArray(64 * 1024)
                        var downloaded = 0L
                        var lastReported = 0L
                        while (!channel.isClosedForRead) {
                            val read = channel.readAvailable(buffer, 0, buffer.size)
                            if (read <= 0) continue
                            sink.write(buffer, 0, read)
                            downloaded += read
                            if (downloaded - lastReported >= REPORT_EVERY_BYTES) {
                                mark(
                                    key, DownloadStatus.RUNNING,
                                    progress.savedBytes + downloaded, progress.totalBytes(downloaded), null, null,
                                )
                                lastReported = downloaded
                            }
                        }
                    }
                }
                fs.atomicMove(inFlight, target)
                partial = null
                progress.saved(index, fs.metadata(target).size ?: 0L)
                mark(key, DownloadStatus.RUNNING, progress.savedBytes, progress.totalBytes(), null, null)
            }
            mark(key, DownloadStatus.DONE, progress.savedBytes, progress.savedBytes, folder.toString(), null)
        } catch (e: CancellationException) {
            partial?.let { runCatching { fs.delete(it) } }
            throw e
        } catch (e: ResponseException) {
            failParts(key, progress, partial, "Server returned HTTP ${e.response.status.value}")
        } catch (e: Exception) {
            failParts(key, progress, partial, reason(e))
        }
    }

    /** issue #674 — the files already saved stay (a retry needs only the rest) and still count
     *  towards storage; only the file in flight goes. */
    private suspend fun failParts(key: String, progress: PartsProgress, partial: Path?, message: String) {
        partial?.let { runCatching { fs.delete(it) } }
        mark(key, DownloadStatus.FAILED, progress.savedBytes, null, null, message)
    }

    private suspend fun fail(key: String, partial: Path, message: String) {
        runCatching { fs.delete(partial) }
        mark(key, DownloadStatus.FAILED, 0L, null, null, message)
    }

    /** Plain words for the book's page: iOS's own text for a lost connection is a page long. */
    private fun reason(e: Exception): String = when (e) {
        is IOException -> unreachableMessage(emptyList())
        else -> e.message ?: "Download failed"
    }

    @OptIn(ExperimentalTime::class)
    private suspend fun mark(
        key: String,
        status: DownloadStatus,
        downloaded: Long,
        total: Long?,
        localPath: String?,
        error: String?,
    ) = dao.updateState(
        key = key,
        status = status.name,
        downloaded = downloaded,
        total = total,
        localPath = localPath,
        error = error,
        updatedAt = Clock.System.now().toEpochMilliseconds(),
    )

    override suspend fun remove(serverId: String, bookId: String) = withContext(io) {
        val key = key(serverId, bookId)
        cancelJob(key)
        dao.find(key)?.let { deleteLocal(it) }
        dao.deleteByKey(key)
    }

    override suspend fun removeAllForServer(serverId: String) = withContext(io) {
        dao.forServer(serverId).forEach { entity ->
            cancelJob(entity.key)
            deleteLocal(entity)
        }
        dao.deleteForServer(serverId)
    }

    override suspend fun removeOrphaned() = withContext(io) {
        dao.findOrphaned().forEach { entity ->
            cancelJob(entity.key)
            deleteLocal(entity)
        }
        dao.deleteOrphaned()
    }

    private suspend fun deleteLocal(entity: DownloadEntity) {
        // issue #674 — a book of several files: its folder, finished or not.
        if (entity.audioParts != null) {
            runCatching { fs.deleteRecursively(partsFolder(entity.serverId, entity.bookId)) }
            return
        }
        // issue #719 — an unfinished download has no localPath yet, but may have left a file.
        val target = targetFile(entity)
        val saved = (resolveLocal(entity) ?: entity.localPath)?.toPath()
        (namesOf(entity) + listOfNotNull(saved, partialFile(target))).forEach { runCatching { fs.delete(it) } }
        // issue #620 — and the EPUB made from a MOBI, AZW3 or FB2.
        (listOfNotNull(saved) + target).forEach { ConvertedBooks.delete(it.toString()) }
    }

    /** Returns once the download has stopped, so its file can be deleted for good. */
    private suspend fun cancelJob(key: String) {
        jobsMutex.withLock { jobs.remove(key) }?.cancelAndJoin()
    }

    private fun targetFile(entity: DownloadEntity): Path {
        val format = runCatching { ContentFormat.valueOf(entity.format) }.getOrDefault(ContentFormat.UNKNOWN)
        return booksDir(entity.serverId) / "${downloadFileStem(entity.bookId)}.${format.fileExtension}"
    }

    /** issue #742 — every name a copy of the book can have: an audiobook's follows what the file is. */
    private fun namesOf(entity: DownloadEntity): Set<Path> {
        val target = targetFile(entity)
        if (!entity.isAudiobook) return setOf(target)
        return setOf(target) + ALL_AUDIO_EXTENSIONS.map { booksDir(entity.serverId) / "${downloadFileStem(entity.bookId)}.$it" }
    }

    private val DownloadEntity.isAudiobook get() = format == ContentFormat.AUDIOBOOK.name

    /**
     * issue #742 — iOS goes by a file's name, and won't play an MP3 called `.m4b`. Renames [file]
     * if its name doesn't fit what it is, and gives where it is now. Left alone if its type isn't
     * known, or it can't be renamed.
     */
    private fun namedForItsType(file: Path): Path {
        val extensions = runCatching {
            val header = fs.source(file).buffer().use { source ->
                source.request(AUDIO_HEADER_BYTES.toLong())
                source.buffer.readByteArray()
            }
            audioTypeOfHeader(header)?.let(::audioExtensionsOf)
        }.getOrNull().orEmpty()
        if (extensions.isEmpty() || file.name.substringAfterLast('.') in extensions) return file
        val renamed = file.parent!! / "${file.name.substringBeforeLast('.')}.${extensions.first()}"
        return runCatching { fs.atomicMove(file, renamed) }.fold({ renamed }, { file })
    }

    private fun partialFile(target: Path): Path = target.parent!! / "${target.name}.part"

    override suspend fun localFile(serverId: String, bookId: String): String? = withContext(io) {
        namingMutex.withLock { findLocalFile(key(serverId, bookId)) }
    }

    private suspend fun findLocalFile(key: String): String? {
        val entity = dao.find(key) ?: return null
        if (entity.status != DownloadStatus.DONE.name || entity.audioParts != null) return null
        val stored = resolveLocal(entity) ?: return null
        if (!entity.isAudiobook) return stored
        // issue #742 — a copy from before 2.3.0 is called .m4b, whatever it is.
        val named = namedForItsType(stored.toPath()).toString()
        if (named != stored) mark(key, DownloadStatus.DONE, entity.downloadedBytes, entity.totalBytes, named, null)
        return named
    }

    override suspend fun localTracks(serverId: String, bookId: String): List<AudioTrack>? = withContext(io) {
        namingMutex.withLock { findLocalTracks(serverId, bookId) }
    }

    private suspend fun findLocalTracks(serverId: String, bookId: String): List<AudioTrack>? {
        val entity = dao.find(key(serverId, bookId)) ?: return null
        if (entity.status != DownloadStatus.DONE.name) return null
        val parts = DownloadPartsCodec.decode(entity.audioParts).first.takeIf { it.isNotEmpty() }
            ?: return null
        // Found from today's Documents directory, so a moved app container (#337) doesn't matter.
        val folder = partsFolder(serverId, bookId)
        if (parts.indices.any { !fs.exists(folder / parts[it].fileName(it)) }) return null
        return nameUnknownParts(entity, parts, folder).localTracks(folder.toString())
    }

    /** issue #742 — the same for the files of an audiobook whose type the server didn't give. */
    private suspend fun nameUnknownParts(entity: DownloadEntity, parts: List<DownloadPart>, folder: Path): List<DownloadPart> {
        val named = parts.mapIndexed { i, part ->
            val file = folder / part.fileName(i)
            if (!file.name.endsWith(".$UNKNOWN_AUDIO_EXTENSION")) return@mapIndexed part
            val extension = namedForItsType(file).name.substringAfterLast('.')
            if (extension == UNKNOWN_AUDIO_EXTENSION) part else part.copy(fileExtension = extension)
        }
        if (named != parts) {
            val chapters = DownloadPartsCodec.decode(entity.audioParts).second
            dao.upsert(entity.copy(audioParts = DownloadPartsCodec.encode(named, chapters)))
        }
        return named
    }

    private fun partsFolder(serverId: String, bookId: String): Path = booksDir(serverId) / downloadPartsFolderName(bookId)

    /**
     * Issue #337 — [DownloadEntity.localPath] is absolute, so it names the app's data container
     * as it was when the book was downloaded. iOS can move that container (a new UUID in the
     * path, e.g. after an app update), leaving the stored path pointing nowhere while the file
     * itself is still in place under today's Documents directory. Look for it there by name and
     * repair the row; null only when the file really is gone.
     */
    private suspend fun resolveLocal(entity: DownloadEntity): String? {
        val stored = entity.localPath ?: return null
        if (fs.exists(stored.toPath())) return stored
        // The other names: renamed (issue #742) just before the app was closed.
        val moved = (listOf(booksDir(entity.serverId) / stored.toPath().name) + namesOf(entity)).firstOrNull(fs::exists) ?: return null
        runCatching {
            mark(entity.key, DownloadStatus.DONE, entity.downloadedBytes, entity.totalBytes, moved.toString(), null)
        }
        return moved.toString()
    }

    /** `Documents/library/{serverId}/` — same relative shape as Android's `filesDir/library/
     * {serverId}/`, just rooted at iOS's own sandboxed Documents directory (same directory
     * :core:datastore's iOS actuals already resolve their own files under). */
    private fun booksDir(serverId: String): Path = "${documentsDir()}/library/$serverId".toPath()

    private fun key(serverId: String, bookId: String) = "$serverId::$bookId"

    private fun formatGb(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024 * 1024)
        if (gb >= 10 || gb == gb.toLong().toDouble()) return "${gb.toLong()} GB"
        val tenths = (gb * 10).toLong()
        return "${tenths / 10}.${tenths % 10} GB"
    }

    private companion object {
        const val REPORT_EVERY_BYTES = 1024L * 1024
    }
}
