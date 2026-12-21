package net.dexxicon.reader.core.data.sync

import kotlinx.serialization.json.contentOrNull
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.serverapi.browse.AbsMediaProgress
import net.dexxicon.reader.core.serverapi.progress.AbsProgressUpdate

/*
 * issue #352 — Audiobookshelf keeps one record per user and book, with both places in it:
 * listening (`currentTime` in seconds, `progress`) and reading (`ebookProgress`, with
 * `ebookLocation` a page number for a PDF or comic, an EPUB CFI otherwise).
 */

/** At or past this share of an ebook it's marked finished; the server only does that for audio. */
private const val READ_COMPLETE = 0.995

/** What the server's record says for the book read or listened to as [format]; null if nothing. */
fun AbsMediaProgress.toNativeProgress(format: ContentFormat): NativeProgress? {
    if (format == ContentFormat.AUDIOBOOK) {
        // A finished book starts again from the top, as Audiobookshelf's own player does.
        if (isFinished && !finishedByReading()) return NativeProgress(1.0, positionMs = 0L, updatedAtMillis = lastUpdate)
        val seconds = currentTime?.takeIf { it > 0.0 } ?: return null
        val percent = progress?.takeIf { it > 0.0 }
            ?: duration?.takeIf { it > 0.0 }?.let { seconds / it }
            ?: return null
        return NativeProgress(percent.coerceIn(0.0, 1.0), positionMs = (seconds * 1000).toLong(), updatedAtMillis = lastUpdate)
    }
    if (isFinished && !finishedByListening()) return NativeProgress(1.0, updatedAtMillis = lastUpdate)
    val percent = ebookProgress?.takeIf { it > 0.0 } ?: return null
    val page = ebookLocation?.contentOrNull?.toIntOrNull()
        ?.takeIf { it > 0 && (format == ContentFormat.PDF || format == ContentFormat.COMIC) }
    return NativeProgress(percent.coerceIn(0.0, 1.0), page = page, updatedAtMillis = lastUpdate)
}

/*
 * issue #873 — an item holding an audiobook and an ebook has one finished flag for both. Finishing
 * one shouldn't send the other to its end (or an audiobook back to its start): the flag belongs to
 * the other half when the record also holds a place in this one that isn't at its end, while the
 * other half's is. An item with one format never holds the other's place, so it's unaffected.
 */
private fun AbsMediaProgress.listenedToEnd(): Boolean = (progress ?: 0.0) >= READ_COMPLETE

private fun AbsMediaProgress.readToEnd(): Boolean = (ebookProgress ?: 0.0) >= READ_COMPLETE

private fun AbsMediaProgress.finishedByReading(): Boolean =
    (currentTime ?: 0.0) > 0.0 && !listenedToEnd() && readToEnd()

/** An ebook-only item's record has no length or time: those are the audiobook's. */
private fun AbsMediaProgress.finishedByListening(): Boolean =
    (ebookProgress ?: 0.0) > 0.0 && !readToEnd() && ((currentTime ?: 0.0) > 0.0 || (duration ?: 0.0) > 0.0)

/**
 * A listening position as the server stores it. It keeps the length itself, but a first save
 * needs it, and the position and its share of the book give it.
 */
fun audiobookshelfListening(percent: Double, positionMs: Long): AbsProgressUpdate {
    val seconds = positionMs / 1000.0
    return AbsProgressUpdate(
        currentTime = seconds,
        duration = if (percent > 0.0 && seconds > 0.0) seconds / percent else null,
        progress = percent.coerceIn(0.0, 1.0),
    )
}

/**
 * What to send for a saved position, or null to forget the book's progress: marked unread, a
 * PDF or comic row keeps its last page beside the 0, and sending that would put it straight back.
 */
fun audiobookshelfUpdate(format: ContentFormat, percent: Double, positionMs: Long?, position: String?): AbsProgressUpdate? {
    val share = percent.coerceIn(0.0, 1.0)
    if (format == ContentFormat.AUDIOBOOK) return audiobookshelfListening(share, positionMs ?: 0L)
    val paged = format == ContentFormat.PDF || format == ContentFormat.COMIC
    if (share <= 0.0 && paged && (position?.toIntOrNull() ?: 1) > 1) return null
    return AbsProgressUpdate(
        ebookProgress = share,
        // An EPUB's place is only sent when it's a CFI, which is what the server's reader reads.
        ebookLocation = if (paged) position?.toIntOrNull()?.toString() else position?.takeIf { it.startsWith("epubcfi(") },
        isFinished = true.takeIf { share >= READ_COMPLETE },
    )
}
