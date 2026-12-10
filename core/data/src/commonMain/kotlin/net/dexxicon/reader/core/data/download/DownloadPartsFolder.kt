package net.dexxicon.reader.core.data.download

import net.dexxicon.reader.core.model.DownloadPart
import net.dexxicon.reader.core.model.estimatedTotalBytes

/**
 * issue #674 — the folder, under `library/{serverId}/`, that holds the files of an audiobook
 * downloaded as several. Worked out from the book's id alone, so a half-finished download can
 * still be found and removed whatever its row says.
 */
internal fun downloadPartsFolderName(bookId: String): String = "${downloadFileStem(bookId)}.parts"

/**
 * issue #674 — the state of a download of several files, for its row: how far it has got and
 * how big the whole book is ([DownloadPart.estimatedTotalBytes]).
 */
internal class PartsProgress(private val parts: List<DownloadPart>, finished: Map<Int, Long>) {
    private val measured = finished.toMutableMap()

    /** Bytes of the files saved so far. */
    val savedBytes: Long get() = measured.values.sum()

    /** The whole book's size as best known, never less than what's already on the way. */
    fun totalBytes(inFlight: Long = 0L): Long? =
        parts.estimatedTotalBytes(measured)?.coerceAtLeast(savedBytes + inFlight)

    fun isSaved(index: Int): Boolean = index in measured

    fun saved(index: Int, bytes: Long) {
        measured[index] = bytes
    }
}
