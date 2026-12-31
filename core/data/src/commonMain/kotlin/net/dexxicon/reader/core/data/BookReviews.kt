package net.dexxicon.reader.core.data

import net.dexxicon.reader.core.data.stats.parseInstantMillis
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookReview
import net.dexxicon.reader.core.model.FormatCopy

internal fun reviewKey(serverId: String, bookId: String) = "$serverId::${FormatCopy.wholeId(bookId)}"

@OptIn(kotlin.time.ExperimentalTime::class)
internal fun nowMillis(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()

/** issue #551 — the longest review BookOrbit keeps. */
const val REVIEW_MAX_CHARS = 10_000

/** issue #551 — BookOrbit's personal note as a [BookReview]; none when it's empty. */
fun bookOrbitReview(note: String?, updatedAt: String?): BookReview? =
    note?.takeIf { it.isNotBlank() }?.let { BookReview(it, parseInstantMillis(updatedAt)) }

/**
 * issue #551 — what the editor sends for [text]: trimmed, or null (which clears the review on
 * the server) when nothing is left.
 */
fun reviewToSave(text: String): String? = text.trim().takeIf { it.isNotEmpty() }

/**
 * issue #551 — the review and rating last saved from this app for one book, so book details and
 * the review screens show them straight away instead of waiting for the next load.
 */
data class ReviewEdit(
    /** The review as saved; null when it was deleted. */
    val review: BookReview?,
    /** The rating saved with it; null when the rating wasn't changed. */
    val rating: Int?,
)

/** issue #551 — this book as it stands after [edit]: its review replaced, its rating too if one was saved. */
fun BookDetail.withReviewEdit(edit: ReviewEdit): BookDetail =
    copy(review = edit.review, rating = edit.rating ?: rating)
