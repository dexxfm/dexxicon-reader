package net.dexxicon.reader.core.model

/**
 * issue #821 — what the audiobook player's slider moves through (Settings › Audiobooks ›
 * "Player slider", and the swap button under the slider). The notification, Android Auto and
 * CarPlay follow it too.
 */
enum class PlayerSlider {
    /** The whole book, as it has always been. */
    BOOK,

    /** The chapter playing now. */
    CHAPTER,
    ;

    /** The other one: what the swap button changes to. */
    fun swapped(): PlayerSlider = if (this == BOOK) CHAPTER else BOOK
}

/**
 * issue #821 — a stretch of a book a progress bar covers, from [startMs] to [endMs] of the
 * book: the whole book, or one chapter.
 */
data class PlaybackSpan(val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)

    /** Where the book's [bookMs] falls in this span, from 0 to [durationMs]. */
    fun positionOf(bookMs: Long): Long = (bookMs - startMs).coerceIn(0L, durationMs)

    /**
     * The place in the book for [spanMs] into this span. It stays inside the span: the far end
     * is the span's last millisecond, so dragging a chapter's slider all the way keeps it on
     * that chapter rather than starting the next one.
     */
    fun bookPositionOf(spanMs: Long): Long {
        val last = if (durationMs > 0L) endMs - 1 else endMs
        return (startMs + spanMs).coerceIn(startMs, last)
    }

    /** How far through the span [bookMs] is, from 0 to 1. */
    fun fractionOf(bookMs: Long): Float =
        if (durationMs <= 0L) 0f else positionOf(bookMs).toFloat() / durationMs

    /** Time left in the span at [bookMs]. */
    fun remainingAt(bookMs: Long): Long = durationMs - positionOf(bookMs)
}

/** Which of the chapters starting at [chapterStartsMs] is playing at [positionMs]. */
fun chapterIndexAt(chapterStartsMs: List<Long>, positionMs: Long): Int =
    chapterStartsMs.indexOfLast { it <= positionMs }.coerceAtLeast(0)

/** issue #821 — whether a book has chapters to scope the slider to: one chapter is the whole book. */
fun hasChapterSpans(chapterStartsMs: List<Long>): Boolean = chapterStartsMs.size >= 2

/**
 * issue #821 — the chapter playing at [positionMs], as a span of the book: from its start to
 * the next chapter's start, or to the book's end for the last one. Anything before the first
 * chapter's marker counts as part of the first chapter. Null for a book without chapters
 * (see [hasChapterSpans]), or for the last chapter while the book's length is still unknown.
 */
fun chapterSpanAt(chapterStartsMs: List<Long>, bookDurationMs: Long, positionMs: Long): PlaybackSpan? {
    if (!hasChapterSpans(chapterStartsMs)) return null
    val index = chapterIndexAt(chapterStartsMs, positionMs)
    val start = if (index == 0) 0L else chapterStartsMs[index]
    val end = chapterStartsMs.getOrNull(index + 1) ?: bookDurationMs.takeIf { it > start } ?: return null
    if (end <= start) return null
    return PlaybackSpan(start, end)
}

/**
 * issue #821 — what the slider covers at [positionMs] for [slider]: the chapter playing in
 * Chapter mode, where there is one, else the whole book.
 */
fun sliderSpanAt(
    slider: PlayerSlider,
    chapterStartsMs: List<Long>,
    bookDurationMs: Long,
    positionMs: Long,
): PlaybackSpan =
    (if (slider == PlayerSlider.CHAPTER) chapterSpanAt(chapterStartsMs, bookDurationMs, positionMs) else null)
        ?: PlaybackSpan(0L, bookDurationMs.coerceAtLeast(0L))
