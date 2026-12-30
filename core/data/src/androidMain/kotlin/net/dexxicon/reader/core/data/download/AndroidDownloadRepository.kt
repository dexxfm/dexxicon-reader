package net.dexxicon.reader.core.data.download

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.DexxiconDispatcher
import net.dexxicon.reader.core.common.Dispatcher
import net.dexxicon.reader.core.common.profile.ProfileSpace
import net.dexxicon.reader.core.common.profile.profileFilesDir
import net.dexxicon.reader.core.database.dao.DownloadDao
import net.dexxicon.reader.core.database.entity.DownloadEntity
import net.dexxicon.reader.core.datastore.AppPreferencesStore
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadPartsCodec
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.downloadParts
import net.dexxicon.reader.core.model.localTracks
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Real, `WorkManager`-backed [DownloadRepository] — unchanged behavior from before this
 * interface existed; see that interface's doc comment for why the split. */
@Singleton
class AndroidDownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DownloadDao,
    private val appPreferences: AppPreferencesStore,
    @Dispatcher(DexxiconDispatcher.IO) private val io: CoroutineDispatcher,
) : DownloadRepository {
    override val supportsDownloads: Boolean = true

    private val workManager get() = WorkManager.getInstance(context)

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
        val prefs = appPreferences.preferences.first()
        val wifiOnly = prefs.downloadsWifiOnly
        val s = detail.summary
        // issue #674 — an audiobook made of several files is saved file by file.
        val parts = detail.audio?.downloadParts().orEmpty()
        val sourceUrl = (detail.acquisitions.firstOrNull { it.format == s.format } ?: detail.primaryAcquisition)?.href
            ?: parts.firstOrNull()?.url
            ?: return@withContext EnqueueResult.NoFile

        val limit = prefs.downloadLimitBytes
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
        if (dao.find(entity.key)?.audioParts != entity.audioParts) partsFolder(s.serverId, s.id).deleteRecursively()
        dao.upsert(entity)
        start(entity.key, wifiOnly, ExistingWorkPolicy.REPLACE)
        EnqueueResult.Queued
    }

    /**
     * issue #937 — starts the downloads that were stopped by switching to another profile
     * ([stopAll]), once this one is open again. One already waiting or running is left alone.
     */
    suspend fun resumeInterrupted() = withContext(io) {
        val wifiOnly = appPreferences.preferences.first().downloadsWifiOnly
        dao.activeDownloads().forEach { start(it.key, wifiOnly, ExistingWorkPolicy.KEEP) }
    }

    private fun start(key: String, wifiOnly: Boolean, existing: ExistingWorkPolicy) {
        workManager.enqueueUniqueWork(
            DownloadWorker.workName(key),
            existing,
            OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(
                    workDataOf(
                        DownloadWorker.KEY_DOWNLOAD_KEY to key,
                        DownloadWorker.KEY_PROFILE to ProfileSpace.active,
                    ),
                )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(
                            if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
                        )
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build(),
        )
    }

    override suspend fun remove(serverId: String, bookId: String) = withContext(io) {
        val key = key(serverId, bookId)
        workManager.cancelUniqueWork(DownloadWorker.workName(key))
        dao.find(key)?.let(::deleteLocal)
        dao.deleteByKey(key)
    }

    override suspend fun removeAllForServer(serverId: String) = withContext(io) {
        dao.forServer(serverId).forEach { entity ->
            workManager.cancelUniqueWork(DownloadWorker.workName(entity.key))
            deleteLocal(entity)
        }
        dao.deleteForServer(serverId)
    }

    override suspend fun removeOrphaned() = withContext(io) {
        dao.findOrphaned().forEach { entity ->
            workManager.cancelUniqueWork(DownloadWorker.workName(entity.key))
            deleteLocal(entity)
        }
        dao.deleteOrphaned()
    }

    private fun deleteLocal(entity: DownloadEntity) {
        // issue #674 — a book of several files: its folder, finished or not.
        if (entity.audioParts != null) {
            partsFolder(entity.serverId, entity.bookId).deleteRecursively()
            return
        }
        entity.localPath?.let { path ->
            File(path).delete()
            File("$path.part").delete()
            // issue #620 — and the EPUB made from a MOBI, AZW3 or FB2.
            ConvertedBooks.delete(path)
        }
    }

    override suspend fun localFile(serverId: String, bookId: String): String? = withContext(io) {
        val entity = dao.find(key(serverId, bookId)) ?: return@withContext null
        if (entity.status != DownloadStatus.DONE.name || entity.audioParts != null) return@withContext null
        entity.localPath?.takeIf { File(it).exists() }
    }

    override suspend fun localTracks(serverId: String, bookId: String): List<AudioTrack>? = withContext(io) {
        val entity = dao.find(key(serverId, bookId)) ?: return@withContext null
        if (entity.status != DownloadStatus.DONE.name) return@withContext null
        val parts = DownloadPartsCodec.decode(entity.audioParts).first.takeIf { it.isNotEmpty() }
            ?: return@withContext null
        val folder = partsFolder(serverId, bookId)
        if (parts.indices.any { !File(folder, parts[it].fileName(it)).isFile }) return@withContext null
        parts.localTracks(folder.absolutePath)
    }

    private fun partsFolder(serverId: String, bookId: String) =
        File(context.profileFilesDir(), "library/$serverId/${downloadPartsFolderName(bookId)}")

    private fun key(serverId: String, bookId: String) = "$serverId::$bookId"

    private fun formatGb(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024 * 1024)
        return if (gb >= 10 || gb == gb.toLong().toDouble()) "${gb.toLong()} GB" else "%.1f GB".format(gb)
    }

    companion object {
        /**
         * issue #937 — stops every download, before another profile opens. Their rows stay as
         * they are, for [resumeInterrupted]. Returns once WorkManager has written it down.
         */
        suspend fun stopAll(context: Context) {
            WorkManager.getInstance(context).cancelAllWorkByTag(DownloadWorker::class.java.name).await()
        }
    }
}
