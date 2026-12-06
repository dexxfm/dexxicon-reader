package net.dexxicon.reader.shared.share

import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.stats.BookReading
import net.dexxicon.reader.core.model.stats.ReadingSession
import kotlin.math.roundToInt
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** issue #567 — a book's share from its details: where the reader is, the rating and review, the book. */
@OptIn(ExperimentalTime::class)
fun bookShareSubject(
    detail: BookDetail,
    progress: ReadingProgress?,
    reading: BookReading?,
    zone: TimeZone,
): ShareSubject.Book {
    val s = detail.summary
    val sessions = reading?.sessions.orEmpty()
    // Where the book's own position isn't known here, the newest sitting's end says how far it got.
    val fraction = progress?.percent ?: sessions.maxByOrNull { it.startedAt }?.endProgress?.let { it / 100.0 }
    val days = if (sessions.isEmpty()) {
        null
    } else {
        val first = sessions.minOf { it.startedAt }
        val last = sessions.maxOf { it.startedAt + it.durationSeconds * 1000 }
        val from = Instant.fromEpochMilliseconds(first).toLocalDateTime(zone).date
        val to = Instant.fromEpochMilliseconds(last).toLocalDateTime(zone).date
        from.daysUntil(to) + 1
    }
    return ShareSubject.Book(
        title = s.title,
        authors = s.authors,
        coverUrl = s.coverUrl,
        audiobook = s.format == ContentFormat.AUDIOBOOK,
        percent = fraction?.let { (it * 100).roundToInt().coerceIn(0, 100) },
        finished = detail.readingStatus == ReadingStatus.READ || (fraction != null && fraction >= 0.995),
        rating = detail.rating,
        review = detail.review?.text?.takeIf { it.isNotBlank() },
        year = detail.publishedDate?.let { Regex("\\b(\\d{4})\\b").find(it)?.groupValues?.get(1) },
        genre = detail.categories.firstOrNull { it.isNotBlank() },
        description = detail.description,
        readingDays = days,
        readingSeconds = reading?.totalSeconds?.takeIf { it > 0 },
    )
}

/**
 * issue #567 — a series from its screen's books (in series order): how many are [finished], and
 * the first one that isn't.
 */
fun seriesShareSubject(name: String, books: List<AggregatedBook>, finished: (AggregatedBook) -> Boolean): ShareSubject.Series {
    val author = books.map { it.authorLine }.filter { it.isNotBlank() }
        .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    return ShareSubject.Series(
        name = name,
        author = author,
        covers = books.map { it.coverUrl }.take(4),
        total = books.size,
        read = books.count(finished),
        next = books.firstOrNull { !finished(it) }?.title,
    )
}

fun collectionShareSubject(name: String, books: List<AggregatedBook>): ShareSubject.Collection =
    ShareSubject.Collection(name = name, count = books.size, covers = books.map { it.coverUrl }.take(4))

/**
 * issue #567 — [year]/[month]'s reading from the sessions the servers keep: the books read in it,
 * the time, and up to four covers (the books read longest first). [finished] comes from the
 * servers' own monthly count.
 */
@OptIn(ExperimentalTime::class)
fun monthFigures(
    sessions: List<ReadingSession>,
    year: Int,
    month: Int,
    zone: TimeZone,
    finished: Int,
    streak: Int?,
    soFar: Boolean,
): MonthFigures {
    val inMonth = sessions.filter {
        val date = Instant.fromEpochMilliseconds(it.startedAt).toLocalDateTime(zone).date
        date.year == year && date.month.number == month
    }
    val byBook = inMonth.groupBy { it.serverId to it.bookId }
    val covers = byBook.values
        .sortedByDescending { list -> list.sumOf { it.durationSeconds } }
        .map { list -> list.firstNotNullOfOrNull { it.coverUrl } }
        .take(4)
    return MonthFigures(
        year = year,
        month = month,
        books = byBook.size,
        seconds = inMonth.sumOf { it.durationSeconds },
        finished = finished,
        streak = streak,
        covers = covers,
        soFar = soFar,
    )
}
