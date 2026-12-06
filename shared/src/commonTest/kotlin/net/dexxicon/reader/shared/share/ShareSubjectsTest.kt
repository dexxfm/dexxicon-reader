package net.dexxicon.reader.shared.share

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookReview
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.stats.BookReading
import net.dexxicon.reader.core.model.stats.ReadingSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/** issue #567 — what a book, a series and a month's share are made from. */
class ShareSubjectsTest {

    private val zone = TimeZone.UTC

    @OptIn(ExperimentalTime::class)
    private fun at(month: Int, day: Int, hour: Int = 20) =
        LocalDateTime(2026, month, day, hour, 0).toInstant(zone).toEpochMilliseconds()

    private fun session(book: String, month: Int, day: Int, seconds: Long, cover: String? = "c-$book", hour: Int = 20) =
        ReadingSession("s1", book, book, cover, at(month, day, hour), seconds, null, null, null)

    private val detail = BookDetail(
        summary = BookSummary(id = "b1", serverId = "s1", title = "Ivanhoe", authors = listOf("Walter Scott"), coverUrl = "cover"),
        description = "A disinherited knight returns.",
        publishedDate = "1819-12-18",
        categories = listOf("", "Historical fiction"),
        rating = 4,
        review = BookReview("  "),
    )

    @Test
    fun aBookInProgress() {
        val book = bookShareSubject(detail, ReadingProgress("s1", "b1", percent = 0.637), reading = null, zone = zone)
        assertEquals(64, book.percent)
        assertFalse(book.finished)
        assertEquals("1819", book.year)
        assertEquals("Historical fiction", book.genre)
        assertEquals(4, book.rating)
        assertNull(book.review)
        assertNull(book.readingDays)
        assertFalse(book.audiobook)
    }

    @Test
    fun aBookIsFinishedByStatusOrNearlyAllRead() {
        assertTrue(bookShareSubject(detail.copy(readingStatus = ReadingStatus.READ), null, null, zone).finished)
        assertTrue(bookShareSubject(detail, ReadingProgress("s1", "b1", percent = 0.996), null, zone).finished)
        assertFalse(bookShareSubject(detail, ReadingProgress("s1", "b1", percent = 0.99), null, zone).finished)
        val audio = detail.copy(summary = detail.summary.copy(format = ContentFormat.AUDIOBOOK))
        assertTrue(bookShareSubject(audio, null, null, zone).audiobook)
    }

    @Test
    fun readingDaysRunFromTheFirstSittingToTheLast() {
        // The last sitting starts on the 9th at 23:00 and runs past midnight into the 10th.
        val sessions = listOf(session("b1", 12, 2, 3600), session("b1", 12, 9, 2 * 3600, hour = 23))
        val reading = BookReading(totalSeconds = 3 * 3600L, sittings = 2, startedAt = at(12, 2), sessions = sessions)
        val book = bookShareSubject(detail, null, reading, zone)
        assertEquals(9, book.readingDays)
        assertEquals(3 * 3600L, book.readingSeconds)
        // No position from the reader: the newest sitting's end stands in.
        val withEnd = sessions.mapIndexed { i, s -> s.copy(endProgress = if (i == 0) 10.0 else 42.0) }
        assertEquals(42, bookShareSubject(detail, null, reading.copy(sessions = withEnd), zone).percent)
        assertEquals(64, bookShareSubject(detail, ReadingProgress("s1", "b1", percent = 0.64), reading.copy(sessions = withEnd), zone).percent)
    }

    @Test
    fun aSeriesCountsWhatsReadAndFindsTheNext() {
        val books = listOf("One", "Two", "Three", "Four", "Five").mapIndexed { i, t ->
            AggregatedBook(title = t, authors = listOf(if (i == 4) "Someone Else" else "Terry Pratchett"), coverUrl = "c$i")
        }
        val read = setOf("One", "Three")
        val series = seriesShareSubject("Discworld", books) { it.title in read }
        assertEquals(5, series.total)
        assertEquals(2, series.read)
        assertEquals("Two", series.next)
        assertEquals("Terry Pratchett", series.author)
        assertEquals(listOf<String?>("c0", "c1", "c2", "c3"), series.covers)
    }

    @Test
    fun aCollectionCountsItsBooks() {
        val books = List(6) { AggregatedBook(title = "B$it", coverUrl = "c$it") }
        val collection = collectionShareSubject("Comfort reads", books)
        assertEquals(6, collection.count)
        assertEquals(4, collection.covers.size)
    }

    @Test
    fun aMonthsFiguresComeFromItsOwnSessions() {
        val sessions = listOf(
            session("a", 12, 1, 600),
            session("a", 12, 3, 600),
            session("b", 12, 4, 3600),
            session("c", 11, 30, 7200),
        )
        val december = monthFigures(sessions, 2026, 12, zone, finished = 1, streak = 3, soFar = true)
        assertEquals(2, december.books)
        assertEquals(4800L, december.seconds)
        // The book read longest first.
        assertEquals(listOf<String?>("c-b", "c-a"), december.covers)
        assertEquals(3, december.streak)
        val november = monthFigures(sessions, 2026, 11, zone, finished = 0, streak = null, soFar = false)
        assertEquals(1, november.books)
        assertEquals(7200L, november.seconds)
    }
}
