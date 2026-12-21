package net.dexxicon.reader.shared.reader.readalong.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.data.pairing.AudiobookPairs
import net.dexxicon.reader.core.datastore.PairingStore
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.shared.reader.xray.XRayModelFiles

/**
 * issue #870 — what a book needs for Read Along (AI), from the app's container: its paired
 * audiobook (#617, and a merged book's own audiobook, #755) with its files and chapters, the
 * listening model's files, and where matched timings are kept.
 */
class ReadAlongAiBooks(
    private val pairs: AudiobookPairs,
    private val catalog: CatalogRepository,
    private val downloads: DownloadRepository,
    private val pairing: PairingStore,
    /** The listening model, downloaded once for every book. */
    val model: XRayModelFiles,
    val store: ReadAlongTimingsStore,
) {
    /** Settings › Audiobooks' "Read Along (AI) for paired audiobooks". */
    val enabled: Flow<Boolean> = pairing.settings.map { it.readAlongAi }

    /**
     * [book]'s paired audiobook, as Read Along (AI) plays it (a downloaded copy when there is one);
     * null when it has none, the setting is off, or this phone has no listening model engine.
     */
    suspend fun audiobookFor(book: BookDetail): AiAudiobook? {
        if (!ReadAlongAi.available || !enabled.first()) return null
        val paired = pairs.audiobookFor(book).paired ?: return null
        if (paired.format != ContentFormat.AUDIOBOOK) return null
        val serverId = paired.serverId
        val bookId = paired.bookId
        val key = paired.key
        downloads.localTracks(serverId, bookId)?.takeIf { it.isNotEmpty() }?.let { tracks ->
            val chapters = downloads.get(serverId, bookId)?.chapters.orEmpty()
            return AiAudiobook(key, tracks.map { AiTrack(it.url, it.startMs, it.durationMs) }, chapters, tracks.sumOf { it.durationMs })
        }
        val detail = (catalog.detail(serverId, bookId) as? Outcome.Success)?.value
        val local = downloads.localFile(serverId, bookId)
        val info = detail?.audio
        val durationMs = info?.durationMs ?: 0L
        val chapters = info?.chapters.orEmpty()
        if (local != null && durationMs > 0) {
            return AiAudiobook(key, listOf(AiTrack(local, 0L, durationMs)), chapters, durationMs)
        }
        detail ?: return null
        val tracks = info?.tracks.orEmpty()
        if (tracks.isNotEmpty()) {
            return AiAudiobook(key, tracks.map { AiTrack(it.url, it.startMs, it.durationMs) }, chapters, max(durationMs, tracks.sumOf { it.durationMs }))
        }
        val href = (detail.acquisitions.firstOrNull { it.format == ContentFormat.AUDIOBOOK } ?: detail.primaryAcquisition)?.href ?: return null
        if (durationMs <= 0) return null
        return AiAudiobook(key, listOf(AiTrack(href, 0L, durationMs)), chapters, durationMs)
    }

    private fun max(a: Long, b: Long): Long = if (a > b) a else b
}
