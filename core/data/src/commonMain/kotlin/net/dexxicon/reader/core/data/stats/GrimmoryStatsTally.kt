package net.dexxicon.reader.core.data.stats

import net.dexxicon.reader.core.common.alphabeticalOrder
import net.dexxicon.reader.core.model.stats.LibraryStats
import net.dexxicon.reader.core.model.stats.NameCount
import net.dexxicon.reader.core.model.stats.ReadingStats
import net.dexxicon.reader.core.model.stats.YearCount
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBook

/** How many top authors and genres are kept: BookOrbit's own endpoints stop at 25 too. */
internal const val TOP_LIMIT = 25

/**
 * issue #455 — Grimmory's library stats, added up from its full book list the way its own Library
 * Stats page does in the browser. Names are compared trimmed and case-insensitively, so "Isaac
 * Asimov" and "isaac asimov " count as one author; the first spelling seen is the one shown.
 */
fun tallyGrimmoryLibrary(books: List<GrimmoryBook>): LibraryStats {
    val formats = books.mapNotNull { book -> book.primaryFile?.let { formatName(it.extension, it.bookType) } }
    val storageKb = books.sumOf { book -> book.files.sumOf { it.fileSizeKb ?: 0L } }
    val anySize = books.any { book -> book.files.any { it.fileSizeKb != null } }
    return LibraryStats(
        books = books.size,
        authors = distinct(books.flatMap { it.metadata.authors }),
        series = distinct(books.mapNotNull { it.metadata.seriesName }),
        publishers = distinct(books.mapNotNull { it.metadata.publisher }),
        languages = distinct(books.mapNotNull { it.metadata.language }),
        storageBytes = if (anySize) storageKb * 1024 else null,
        formats = counted(formats),
        topAuthors = counted(books.flatMap { it.metadata.authors.distinctBy(::key) }).take(TOP_LIMIT),
        genres = counted(books.flatMap { it.metadata.categories.distinctBy(::key) }).take(TOP_LIMIT),
        publicationYears = books.mapNotNull { yearOf(it.metadata.publishedDate) }
            .groupingBy { it }.eachCount()
            .map { (year, count) -> YearCount(year, count) }
            .sortedBy { it.year },
    )
}

private val FINISHED = setOf("READ")
private val UNDERWAY = setOf("READING", "RE_READING", "PARTIALLY_READ", "PAUSED")

/**
 * issue #455 — the user's own reading on a Grimmory server. A book counts as finished when it's
 * marked read or its progress has reached the end, and as in progress when it's marked as being
 * read or has any progress at all: most books carry no read status, only progress. The average
 * counts a finished book as 100%. Finished-per-month comes from the server separately.
 */
fun tallyGrimmoryReading(books: List<GrimmoryBook>): ReadingStats {
    var finished = 0
    var inProgress = 0
    var progressSum = 0.0
    for (book in books) {
        val status = book.readStatus?.uppercase()
        val percent = book.readPercent?.coerceIn(0.0, 100.0)
        when {
            status in FINISHED || (percent != null && percent >= 100.0) -> {
                finished++
                progressSum += 100.0
            }
            status in UNDERWAY || (percent != null && percent > 0.0) -> {
                inProgress++
                progressSum += percent ?: 0.0
            }
        }
    }
    val started = finished + inProgress
    return ReadingStats(
        started = started,
        inProgress = inProgress,
        finished = finished,
        averageProgress = if (started == 0) null else progressSum / started,
        finishedByMonth = emptyList(),
    )
}

private fun key(name: String) = name.trim().lowercase()

private fun distinct(names: List<String>): Int = names.map(::key).filter { it.isNotEmpty() }.toSet().size

/** Counts per name, most first, then alphabetical; blanks dropped. */
private fun counted(names: List<String>): List<NameCount> {
    val firstSpelling = LinkedHashMap<String, String>()
    val counts = HashMap<String, Int>()
    for (raw in names) {
        val k = key(raw)
        if (k.isEmpty()) continue
        firstSpelling.getOrPut(k) { raw.trim() }
        counts[k] = (counts[k] ?: 0) + 1
    }
    return counts.map { (k, count) -> NameCount(firstSpelling.getValue(k), count) }
        .sortedWith(compareByDescending<NameCount> { it.count }.thenBy(alphabeticalOrder()) { it.name })
}

/** The file's extension when it has one, else its Grimmory book type (`EPUB`, `CBX`, …). */
private fun formatName(extension: String?, bookType: String?): String? =
    (extension?.trim()?.trimStart('.')?.takeIf { it.isNotEmpty() } ?: bookType?.trim()?.takeIf { it.isNotEmpty() })
        ?.lowercase()

/** The year from `2011-05-03`, `2011` or `2011-05-03T00:00:00Z`; null when there isn't one. */
internal fun yearOf(date: String?): Int? {
    val digits = date?.trim()?.takeWhile { it.isDigit() } ?: return null
    return digits.takeIf { it.length == 4 }?.toIntOrNull()?.takeIf { it in 1000..2999 }
}
