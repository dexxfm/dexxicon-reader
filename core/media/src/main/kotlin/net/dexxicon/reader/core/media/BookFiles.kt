package net.dexxicon.reader.core.media

/** issue #614 — a place in one file of a book made of several: which file, and how far into it. */
internal data class FileSpot(val index: Int, val offsetMs: Long)

/**
 * issue #614 — where each file of a book made of several sits on the book's own timeline, from
 * the files' lengths in order. A Cast receiver plays such a book as a queue of its files and
 * reports a place in one of them; everything else in the app (the player screen, chapters, the
 * saved place, the server) works with a place in the whole book. This converts between the two.
 *
 * A file of no known length takes up no time: nothing in the book is placed in it.
 */
internal class BookFiles(durationsMs: List<Long>) {
    private val durations: List<Long> = durationsMs.map { it.coerceAtLeast(0L) }
    private val starts: List<Long> = durations.runningFold(0L, Long::plus).dropLast(1)

    val count: Int get() = durations.size

    /** The whole book's length. */
    val totalMs: Long = durations.sum()

    fun startOf(index: Int): Long = starts.getOrElse(index.coerceIn(0, (count - 1).coerceAtLeast(0))) { 0L }

    /**
     * The file [positionMs] into the book is in, and how far into it. A place where one file
     * ends and the next starts is the start of the next. Before the start is the start, and
     * past the end is the end of the last file.
     */
    fun locate(positionMs: Long): FileSpot {
        if (count == 0) return FileSpot(0, 0L)
        val position = positionMs.coerceIn(0L, totalMs)
        for (i in durations.indices) {
            if (position < starts[i] + durations[i]) return FileSpot(i, position - starts[i])
        }
        return FileSpot(count - 1, durations.last())
    }

    /**
     * The place in the book [offsetMs] into file [index]. A receiver's place past a file's
     * known length (the server's length can be a little short) stays at that file's end rather
     * than running into the next.
     */
    fun bookPosition(index: Int, offsetMs: Long): Long {
        if (count == 0) return offsetMs.coerceAtLeast(0L)
        val i = index.coerceIn(0, count - 1)
        val offset = offsetMs.coerceAtLeast(0L)
        val within = if (durations[i] > 0L) offset.coerceAtMost(durations[i]) else offset
        return starts[i] + within
    }
}

/** issue #614 — one item of the queue a Cast receiver plays a book of several files from. */
internal data class CastQueueFile(val url: String, val mimeType: String, val durationMs: Long)

/** issue #614 — the queue for a book of several files, and where in it to start. */
internal data class CastQueuePlan(val files: List<CastQueueFile>, val start: FileSpot)

/**
 * issue #614 — the queue that plays a book's files, [urls] with their [types] and lengths
 * ([durationsMs]), from [positionMs] into the whole book. A missing type is [fallbackType].
 */
internal fun castQueuePlan(
    urls: List<String>,
    durationsMs: List<Long>,
    types: List<String>,
    fallbackType: String,
    positionMs: Long,
): CastQueuePlan {
    val files = urls.indices.map { i ->
        CastQueueFile(urls[i], types.getOrNull(i) ?: fallbackType, durationsMs.getOrElse(i) { 0L })
    }
    return CastQueuePlan(files, BookFiles(files.map { it.durationMs }).locate(positionMs))
}
