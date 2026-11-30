package net.dexxicon.reader.core.model

/** Everything the audiobook player needs to start playing one book. */
data class Audiobook(
    val serverId: String,
    val bookId: String,
    val title: String,
    val author: String,
    val coverUrl: String?,
    val streamUrl: String,
    val durationMs: Long,
    val narrator: String? = null,
    val chapters: List<Chapter> = emptyList(),
    /** issue #352 — the files of a multi-file book, played in order; [streamUrl] is the first. */
    val tracks: List<AudioTrack> = emptyList(),
) {
    val key: String get() = "$serverId::$bookId"

    fun chapterAt(positionMs: Long): Chapter? =
        chapters.lastOrNull { it.startMs <= positionMs } ?: chapters.firstOrNull()

    fun chapterIndexAt(positionMs: Long): Int =
        chapters.indexOfLast { it.startMs <= positionMs }.coerceAtLeast(0)
}

data class Chapter(
    val title: String,
    val startMs: Long,
)

/** issue #394 — a position this close to the end counts as the end. */
const val AUDIOBOOK_END_TOLERANCE_MS = 5_000L

/** Where to start a book last left at [resumeMs]: a finished one starts over. */
fun audiobookStartMs(resumeMs: Long, durationMs: Long): Long =
    if (durationMs > 0L && resumeMs >= durationMs - AUDIOBOOK_END_TOLERANCE_MS) 0L else resumeMs

/** [audiobookStartMs] when only the saved [percent] tells how long the book is (offline). */
fun audiobookStartMsFromPercent(resumeMs: Long, percent: Double?): Long {
    if (percent == null || percent <= 0.0) return resumeMs
    return audiobookStartMs(resumeMs, durationMs = (resumeMs / percent).toLong())
}
