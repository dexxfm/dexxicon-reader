package net.dexxicon.reader.core.data

import net.dexxicon.reader.core.datastore.EndOfBookSettings
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ServerType

/** issue #583 — what a server lets you leave when you finish a book. */
enum class EndReviewKind {
    /** Stars and a written review of the book (BookOrbit). */
    BOOK,
    /** Stars only (Grimmory); a written review goes to Hardcover when it's connected. */
    STARS,
    /** One review of the whole series (Kavita), offered after every book of it. */
    SERIES,
    /** Neither: the review page is skipped. */
    NONE,
}

/** issue #583 — which end-of-book screen comes first. */
enum class EndStart { REVIEW, WHATS_NEXT, NOTHING }

/**
 * issue #583 — the rules for what happens when you finish a book, comic or audiobook (owner,
 * 2026-12-07): the review page shows until the book has a review (a Kavita series every time,
 * so an ongoing series can be reviewed as it stands), servers without reviews go straight to
 * What's next, and each can be switched off, for books and audiobooks apart.
 */
object EndOfBookRules {

    fun kind(type: ServerType): EndReviewKind = when {
        type.hasReviews -> EndReviewKind.BOOK
        type.hasSeriesReviews -> EndReviewKind.SERIES
        type.hasRatings -> EndReviewKind.STARS
        else -> EndReviewKind.NONE
    }

    /** Whether the book already has what the review page asks for. */
    fun reviewed(kind: EndReviewKind, detail: BookDetail): Boolean = when (kind) {
        EndReviewKind.BOOK -> detail.review != null
        EndReviewKind.STARS -> detail.rating != null
        EndReviewKind.SERIES, EndReviewKind.NONE -> false
    }

    fun isAudiobook(detail: BookDetail): Boolean = detail.summary.format == ContentFormat.AUDIOBOOK

    /** Where the end of [detail] starts, or [EndStart.NOTHING] when both pages are off. */
    fun start(kind: EndReviewKind, detail: BookDetail, settings: EndOfBookSettings): EndStart {
        val audio = isAudiobook(detail)
        val review = if (audio) settings.reviewAudiobooks else settings.reviewBooks
        val next = if (audio) settings.whatsNextAudiobooks else settings.whatsNextBooks
        val wantsReview = review && when (kind) {
            EndReviewKind.NONE -> false
            EndReviewKind.SERIES -> detail.summary.seriesId != null
            else -> !reviewed(kind, detail)
        }
        return when {
            wantsReview -> EndStart.REVIEW
            next -> EndStart.WHATS_NEXT
            else -> EndStart.NOTHING
        }
    }

    /** Whether a reader should offer the end at all: the review page or What's next is on. */
    fun offered(settings: EndOfBookSettings, audiobook: Boolean): Boolean =
        if (audiobook) settings.reviewAudiobooks || settings.whatsNextAudiobooks
        else settings.reviewBooks || settings.whatsNextBooks

    /** Where What's next follows the review page (Save or Not now): only when it's on. */
    fun nextAfterReview(detail: BookDetail, settings: EndOfBookSettings): Boolean =
        if (isAudiobook(detail)) settings.whatsNextAudiobooks else settings.whatsNextBooks
}
