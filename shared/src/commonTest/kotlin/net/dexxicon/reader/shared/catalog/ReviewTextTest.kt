package net.dexxicon.reader.shared.catalog

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import net.dexxicon.reader.core.model.BookReview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** issue #551 — the words around your review, and what the editor's Save sends. */
class ReviewTextTest {
    private val utc = TimeZone.UTC
    private val today = LocalDate(2026, 12, 6)

    // 3 Dec 2026, 10:15 UTC, and 3 Dec 2025.
    private val thisYear = 1_796_292_900_000L
    private val lastYear = thisYear - 365L * 24 * 3600 * 1000

    @Test
    fun theCardSaysWhenYouReviewedItAndWhoCanSeeIt() {
        assertEquals(
            "You reviewed this book on 3 Dec. Your review is kept on BookOrbit, and only you can see it.",
            reviewCardText(BookReview("Worth it.", thisYear), "BookOrbit", today, utc),
        )
        assertEquals(
            "You reviewed this book on 3 Dec 2025. Your review is kept on Home, and only you can see it.",
            reviewCardText(BookReview("Worth it.", lastYear), "Home", today, utc),
        )
        assertEquals(
            "You reviewed this book. Your review is kept on BookOrbit, and only you can see it.",
            reviewCardText(BookReview("Worth it.", null), "BookOrbit", today, utc),
        )
    }

    @Test
    fun withNoReviewTheCardAsksWhatYouThought() {
        assertEquals(
            "What did you think? Your review is kept on BookOrbit, and only you can see it.",
            reviewCardText(null, "BookOrbit", today, utc),
        )
    }

    @Test
    fun aKavitaSeriesReviewIsSharedWithTheServersReaders() {
        assertEquals(
            "You reviewed this series. Your review is kept on Comics, and other readers on this server can see it.",
            reviewCardText(BookReview("Bed walks.", null), "Comics", today, utc, series = true, shared = true),
        )
        assertEquals(
            "What did you think? Your review is kept on Comics, and other readers on this server can see it.",
            reviewCardText(null, "Comics", today, utc, series = true, shared = true),
        )
        assertEquals("Other readers on Comics can see this.", reviewPrivacyText("Comics", shared = true))
    }

    @Test
    fun theCounterCountsToTenThousand() {
        assertEquals("0 / 10,000", reviewCounterText(0))
        assertEquals("1,204 / 10,000", reviewCounterText(1204))
        assertEquals("Only you can see this. Saved on BookOrbit.", reviewPrivacyText("BookOrbit"))
    }

    @Test
    fun onlyANewStarIsSentWithTheReview() {
        assertEquals(4, ratingToSave(picked = 4, current = 3))
        assertEquals(4, ratingToSave(picked = 4, current = null))
        assertNull(ratingToSave(picked = 3, current = 3))
        assertNull(ratingToSave(picked = 0, current = null))
    }
}
