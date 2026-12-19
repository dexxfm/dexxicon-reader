package net.dexxicon.reader.shared.player

import net.dexxicon.reader.core.model.PlaybackSpan
import net.dexxicon.reader.core.model.PlayerSlider
import net.dexxicon.reader.core.model.chapterIndexAt
import net.dexxicon.reader.core.model.chapterSpanAt

/** "11h 42m", or "42m" under an hour: whole minutes, rounded down. */
internal fun hoursMinutes(ms: Long): String {
    val minutes = (ms.coerceAtLeast(0L) / 60_000L)
    return if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"
}

/** issue #819 — an audiobook's length for its details, "11h 42m"; null when it isn't known. */
fun audiobookLength(durationMs: Long?): String? {
    if (durationMs == null || durationMs <= 0L) return null
    // A book shorter than a minute still has a length.
    return hoursMinutes(durationMs.coerceAtLeast(60_000L))
}

/** "1:02:09" or "8:14", the player's clock. */
internal fun clockTime(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val h = totalSeconds / 3600
    val m = (totalSeconds / 60) % 60
    val s = totalSeconds % 60
    return if (h > 0) {
        "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
    } else {
        "$m:${s.toString().padStart(2, '0')}"
    }
}

/**
 * issue #821 — what the player shows around its one slider: the stretch the slider moves
 * through, the swap chip's name, and the thin bar above it with its two labels (the other
 * stretch). A book without chapters has no chip and no thin bar.
 */
internal data class SliderView(
    val slider: PlayerSlider,
    /** What the slider covers: the whole book, or the chapter playing in Chapter mode. */
    val span: PlaybackSpan,
    /** The swap chip: "Whole book" or "Chapter 7". Null without chapters. */
    val chip: String?,
    /** What tapping the chip does, for a screen reader. */
    val chipAction: String?,
    /** The thin bar's left and right labels and how full it is; null without chapters. */
    val bar: ThinBar?,
)

internal data class ThinBar(val start: String, val end: String, val progress: Float)

internal fun sliderView(
    slider: PlayerSlider,
    chapterStartsMs: List<Long>,
    bookDurationMs: Long,
    positionMs: Long,
): SliderView {
    val book = PlaybackSpan(0L, bookDurationMs.coerceAtLeast(0L))
    val chapter = chapterSpanAt(chapterStartsMs, bookDurationMs, positionMs)
        ?: return SliderView(PlayerSlider.BOOK, book, chip = null, chipAction = null, bar = null)
    val number = chapterIndexAt(chapterStartsMs, positionMs) + 1
    return when (slider) {
        PlayerSlider.BOOK -> SliderView(
            slider = slider,
            span = book,
            chip = "Whole book",
            chipAction = "Switch the slider to Chapter $number",
            bar = ThinBar(
                start = "Chapter $number of ${chapterStartsMs.size}",
                end = "${clockTime(chapter.remainingAt(positionMs))} left in chapter",
                progress = chapter.fractionOf(positionMs),
            ),
        )
        PlayerSlider.CHAPTER -> SliderView(
            slider = slider,
            span = chapter,
            chip = "Chapter $number",
            chipAction = "Switch the slider to the whole book",
            bar = ThinBar(
                start = "Whole book · ${(book.fractionOf(positionMs) * 100).toInt()}%",
                end = timeLeft(positionMs, bookDurationMs) ?: "${clockTime(book.remainingAt(positionMs))} left",
                progress = book.fractionOf(positionMs),
            ),
        )
    }
}
