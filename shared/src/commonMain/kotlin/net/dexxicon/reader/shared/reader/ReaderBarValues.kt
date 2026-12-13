package net.dexxicon.reader.shared.reader

import kotlinx.datetime.LocalDateTime
import net.dexxicon.reader.core.datastore.ReaderBarItem
import net.dexxicon.reader.core.datastore.ReaderBarLocation
import net.dexxicon.reader.core.datastore.ReaderBarSelection
import kotlin.math.roundToInt

data class ReaderBarValues(
    val bookTitle: String = "",
    val bookSeries: String? = null,
    val chapterTitle: String? = null,
    val chapterNumber: Int? = null,
    val authors: List<String> = emptyList(),
    val chapterPage: Int? = null,
    val chapterPages: Int? = null,
    val bookPage: Int? = null,
    val bookPages: Int? = null,
    /** issue #621 — the comic panel guided view frames, shown beside the book page; null for none. */
    val panel: Int? = null,
    val panels: Int? = null,
    val chapterProgress: Double? = null,
    val bookProgress: Double? = null,
)

/** Returns a chapter only when no unresolved following entry could contain the position. */
fun chapterIndexAtPosition(starts: List<Int?>, current: Int?): Int? {
    val position = current ?: return null
    val index = starts.indexOfLast { it != null && it <= position }
    if (index < 0 || (index < starts.lastIndex && starts[index + 1] == null)) return null
    return index
}

/**
 * Adds chapter-relative values when the current and next contents entries can both be
 * resolved to positions. A missing boundary must not be treated as the end of the book.
 */
fun ReaderBarValues.withChapterPositions(
    chapterIndex: Int?,
    starts: List<Int?>,
    current: Int?,
    total: Int?,
): ReaderBarValues {
    val index = chapterIndex ?: return this
    val start = starts.getOrNull(index) ?: return this
    val end = if (index == starts.lastIndex) total else starts.getOrNull(index + 1)?.minus(1)
    if (current == null || end == null || start < 1 || current !in start..end || total == null || end > total) {
        return this
    }
    val page = current - start + 1
    val pages = end - start + 1
    return copy(chapterPage = page, chapterPages = pages, chapterProgress = page.toDouble() / pages)
}

internal fun readerBarText(
    selections: List<ReaderBarSelection>,
    location: ReaderBarLocation,
    values: ReaderBarValues,
    time: LocalDateTime,
): String = selections.asSequence()
    .filter { it.location == location }
    .map { selection ->
        when (selection.item) {
            ReaderBarItem.BOOK_TITLE -> values.bookTitle
            ReaderBarItem.BOOK_SERIES -> values.bookSeries.orEmpty()
            ReaderBarItem.CHAPTER_TITLE -> values.chapterTitle.orEmpty()
            ReaderBarItem.CHAPTER_NUMBER -> values.chapterNumber?.toString().orEmpty()
            ReaderBarItem.AUTHOR_NAMES -> values.authors.filter { it.isNotBlank() }.joinToString(", ")
            ReaderBarItem.CHAPTER_PAGE -> pageLabel("Ch", values.chapterPage, values.chapterPages)
            ReaderBarItem.BOOK_PAGE -> listOf(
                pageLabel("Page", values.bookPage, values.bookPages),
                pageLabel("Panel", values.panel, values.panels),
            ).filter { it.isNotEmpty() }.joinToString(" | ")
            ReaderBarItem.CHAPTER_PROGRESS -> percentage(values.chapterProgress)
            ReaderBarItem.BOOK_PROGRESS -> percentage(values.bookProgress)
            ReaderBarItem.TIME_12_HOUR -> {
                val hour = (time.hour % 12).let { if (it == 0) 12 else it }
                "$hour:${time.minute.toString().padStart(2, '0')}${if (time.hour < 12) "am" else "pm"}"
            }
            ReaderBarItem.TIME_24_HOUR ->
                "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"
        }
    }
    .filter { it.isNotBlank() }
    .joinToString(" | ")

private fun pageLabel(label: String, current: Int?, total: Int?): String =
    if (current != null && total != null && current in 1..total) "$label: $current / $total" else ""

private fun percentage(value: Double?): String =
    if (value != null && value.isFinite()) "${(value.coerceIn(0.0, 1.0) * 100).roundToInt()}%" else ""
