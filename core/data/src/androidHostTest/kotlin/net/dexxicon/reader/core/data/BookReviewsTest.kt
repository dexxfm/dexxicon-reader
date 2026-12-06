package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookReview
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import org.junit.Test

/** issue #551 — your review of a book: read from BookOrbit, tidied for saving, laid over a book. */
class BookReviewsTest {

    @Test
    fun bookOrbitsNoteBecomesAReviewWithItsDate() {
        val review = bookOrbitReview("Worth it for Rebecca.", "2026-12-03T10:15:00.000Z")

        assertThat(review).isEqualTo(BookReview("Worth it for Rebecca.", 1_796_292_900_000L))
        assertThat(bookOrbitReview("Undated.", null)).isEqualTo(BookReview("Undated.", null))
    }

    @Test
    fun anEmptyNoteIsNoReview() {
        assertThat(bookOrbitReview(null, "2026-12-03T10:15:00Z")).isNull()
        assertThat(bookOrbitReview("  \n ", "2026-12-03T10:15:00Z")).isNull()
    }

    @Test
    fun textIsTrimmedAndNothingLeftDeletesTheReview() {
        assertThat(reviewToSave("  Slow start.\n\nGreat end.  \n")).isEqualTo("Slow start.\n\nGreat end.")
        assertThat(reviewToSave(" \n\t")).isNull()
        assertThat(reviewToSave("")).isNull()
    }

    @Test
    fun anEditReplacesTheReviewAndOnlyASavedRating() {
        val book = BookDetail(
            summary = BookSummary(id = "7", serverId = "s", title = "Ivanhoe", format = ContentFormat.EPUB),
            rating = 3,
            review = BookReview("Old.", 1L),
        )

        val rated = book.withReviewEdit(ReviewEdit(BookReview("New.", 2L), rating = 5))
        val kept = book.withReviewEdit(ReviewEdit(BookReview("New.", 2L), rating = null))
        val deleted = book.withReviewEdit(ReviewEdit(review = null, rating = null))

        assertThat(rated.review).isEqualTo(BookReview("New.", 2L))
        assertThat(rated.rating).isEqualTo(5)
        assertThat(kept.rating).isEqualTo(3)
        assertThat(deleted.review).isNull()
        assertThat(deleted.rating).isEqualTo(3)
    }
}
