package net.dexxicon.reader.core.model

/** issue #408 — how much someone has used the app before it asks them to rate it. */
const val REVIEW_AFTER_BOOKS = 5
const val REVIEW_AFTER_DAYS = 7

/** How long the app waits before asking again. The stores add limits of their own. */
const val REVIEW_AGAIN_AFTER_DAYS = 120

private const val DAY_MS = 24L * 60 * 60 * 1000

/**
 * Whether it's time to ask for a store rating: [booksOpened] different books, the first of them
 * at [firstOpenedAt], and not asked since [askedAt] (0 for never). Times are epoch millis.
 */
fun isReviewDue(booksOpened: Int, firstOpenedAt: Long, askedAt: Long, now: Long): Boolean =
    booksOpened >= REVIEW_AFTER_BOOKS &&
        firstOpenedAt > 0 &&
        now - firstOpenedAt >= REVIEW_AFTER_DAYS * DAY_MS &&
        (askedAt == 0L || now - askedAt >= REVIEW_AGAIN_AFTER_DAYS * DAY_MS)
