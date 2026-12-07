package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.datastore.EndOfBookSettings
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookReview
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ServerType
import org.junit.Test

class EndOfBookRulesTest {

    private val on = EndOfBookSettings()

    private fun book(
        rating: Int? = null,
        review: String? = null,
        format: ContentFormat = ContentFormat.EPUB,
        seriesId: String? = null,
    ) = BookDetail(
        summary = BookSummary(id = "1", serverId = "s", title = "Ivanhoe", format = format, seriesId = seriesId),
        rating = rating,
        review = review?.let { BookReview(it, null) },
    )

    @Test
    fun `each server type gets what it keeps`() {
        assertThat(EndOfBookRules.kind(ServerType.BOOKORBIT)).isEqualTo(EndReviewKind.BOOK)
        assertThat(EndOfBookRules.kind(ServerType.GRIMMORY)).isEqualTo(EndReviewKind.STARS)
        assertThat(EndOfBookRules.kind(ServerType.KAVITA)).isEqualTo(EndReviewKind.SERIES)
        assertThat(EndOfBookRules.kind(ServerType.STUMP)).isEqualTo(EndReviewKind.NONE)
        assertThat(EndOfBookRules.kind(ServerType.AUDIOBOOKSHELF)).isEqualTo(EndReviewKind.NONE)
    }

    @Test
    fun `the review page shows until the book has a review`() {
        assertThat(EndOfBookRules.start(EndReviewKind.BOOK, book(), on)).isEqualTo(EndStart.REVIEW)
        assertThat(EndOfBookRules.start(EndReviewKind.BOOK, book(rating = 4), on)).isEqualTo(EndStart.REVIEW)
        assertThat(EndOfBookRules.start(EndReviewKind.BOOK, book(review = "Good"), on)).isEqualTo(EndStart.WHATS_NEXT)
    }

    @Test
    fun `stars-only servers count stars as the review`() {
        assertThat(EndOfBookRules.start(EndReviewKind.STARS, book(), on)).isEqualTo(EndStart.REVIEW)
        assertThat(EndOfBookRules.start(EndReviewKind.STARS, book(rating = 3), on)).isEqualTo(EndStart.WHATS_NEXT)
    }

    @Test
    fun `a series is offered after every book, even once reviewed`() {
        assertThat(EndOfBookRules.start(EndReviewKind.SERIES, book(seriesId = "31"), on)).isEqualTo(EndStart.REVIEW)
        // A book Kavita doesn't place in a series has nothing to review.
        assertThat(EndOfBookRules.start(EndReviewKind.SERIES, book(), on)).isEqualTo(EndStart.WHATS_NEXT)
    }

    @Test
    fun `servers without reviews go straight to What's next`() {
        assertThat(EndOfBookRules.start(EndReviewKind.NONE, book(), on)).isEqualTo(EndStart.WHATS_NEXT)
        assertThat(EndOfBookRules.start(EndReviewKind.NONE, book(), on.copy(whatsNextBooks = false))).isEqualTo(EndStart.NOTHING)
    }

    @Test
    fun `books and audiobooks have their own switches`() {
        val audio = book(format = ContentFormat.AUDIOBOOK)
        val booksOff = on.copy(reviewBooks = false, whatsNextBooks = false)
        assertThat(EndOfBookRules.start(EndReviewKind.BOOK, book(), booksOff)).isEqualTo(EndStart.NOTHING)
        assertThat(EndOfBookRules.start(EndReviewKind.BOOK, audio, booksOff)).isEqualTo(EndStart.REVIEW)
        assertThat(EndOfBookRules.offered(booksOff, audiobook = false)).isFalse()
        assertThat(EndOfBookRules.offered(booksOff, audiobook = true)).isTrue()
        val audioReviewOff = on.copy(reviewAudiobooks = false)
        assertThat(EndOfBookRules.start(EndReviewKind.BOOK, audio, audioReviewOff)).isEqualTo(EndStart.WHATS_NEXT)
        assertThat(EndOfBookRules.nextAfterReview(audio, on.copy(whatsNextAudiobooks = false))).isFalse()
        assertThat(EndOfBookRules.nextAfterReview(book(), on.copy(whatsNextAudiobooks = false))).isTrue()
    }
}
