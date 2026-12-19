package net.dexxicon.reader.shared.player

import net.dexxicon.reader.core.model.PlayerSlider
import net.dexxicon.reader.core.model.chapterSpanAt
import net.dexxicon.reader.core.model.sliderSpanAt

/**
 * issue #821 — the progress iOS's lock screen, Control Center and CarPlay show for a book at
 * [positionMs]: the chapter's place and length with the slider set to the chapter, else the
 * whole book's. (Android's media session does the same in `ChapterScopedPlayer`.)
 */
class NowPlayingProgress(val elapsedMs: Long, val durationMs: Long)

fun nowPlayingProgress(
    chapterSlider: Boolean,
    chapterStartsMs: List<Long>,
    durationMs: Long,
    positionMs: Long,
): NowPlayingProgress {
    val span = sliderSpanAt(if (chapterSlider) PlayerSlider.CHAPTER else PlayerSlider.BOOK, chapterStartsMs, durationMs, positionMs)
    return NowPlayingProgress(elapsedMs = span.positionOf(positionMs), durationMs = span.durationMs)
}

/**
 * issue #821 — the place in the book for a seek from the lock screen or CarPlay to [seekMs]: in
 * the chapter playing at [positionMs], staying inside it, with the slider set to the chapter.
 */
fun nowPlayingSeekMs(
    chapterSlider: Boolean,
    chapterStartsMs: List<Long>,
    durationMs: Long,
    positionMs: Long,
    seekMs: Long,
): Long {
    val chapter = if (chapterSlider) chapterSpanAt(chapterStartsMs, durationMs, positionMs) else null
    return chapter?.bookPositionOf(seekMs) ?: seekMs
}
