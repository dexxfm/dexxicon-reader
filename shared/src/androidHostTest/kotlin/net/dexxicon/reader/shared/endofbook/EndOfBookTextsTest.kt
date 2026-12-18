package net.dexxicon.reader.shared.endofbook

import net.dexxicon.reader.core.data.EndReviewKind
import net.dexxicon.reader.core.data.sites.ReadingSite
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.data.whatsnext.NextBook
import net.dexxicon.reader.core.datastore.WhatsNextSetup
import net.dexxicon.reader.core.datastore.WhatsNextShelf
import net.dexxicon.reader.shared.settings.moved
import net.dexxicon.reader.shared.settings.whatsNextShelvesLabel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** issue #583 — the words of the end-of-book screens, and Customize's order. */
class EndOfBookTextsTest {

    @Test
    fun ratingSaysWhichSitesGetIt() {
        assertEquals("on Kavita", ratingWhere("Kavita", malScore = null, toMetron = false))
        assertEquals("on Kavita and Metron", ratingWhere("Kavita", malScore = null, toMetron = true))
        assertEquals("on Kavita · 8/10 on MyAnimeList", ratingWhere("Kavita", malScore = 8, toMetron = false))
    }

    @Test
    fun sitesSayWhereTheReviewStays() {
        assertEquals(
            "Apps can't post MyAnimeList reviews. Your text stays on Kavita.",
            siteReviewNote(ReadingSite.MYANIMELIST, "Kavita"),
        )
        assertEquals("Metron has no reviews. Your text stays on Komga.", siteReviewNote(ReadingSite.METRON, "Komga"))
    }

    @Test
    fun kickerSaysWhatYouFinished() {
        assertEquals("YOU FINISHED", endKicker(audiobook = false, EndReviewKind.BOOK, null))
        assertEquals("YOU FINISHED LISTENING", endKicker(audiobook = true, EndReviewKind.BOOK, null))
        assertEquals("YOU FINISHED ISSUE 12", endKicker(audiobook = false, EndReviewKind.SERIES, 12.0))
        assertEquals("YOU FINISHED ISSUE 12.5", endKicker(audiobook = false, EndReviewKind.SERIES, 12.5))
    }

    @Test
    fun reviewHeadingsFollowTheServer() {
        assertEquals("on BookOrbit, only you see it", reviewWhere(EndReviewKind.BOOK, "BookOrbit"))
        assertEquals("REVIEW ON HARDCOVER", reviewLabel(EndReviewKind.STARS))
        assertEquals("RATE THE SERIES", ratingLabel(EndReviewKind.SERIES))
        assertNull(reviewNote(EndReviewKind.SERIES, "Kavita", reviewedBefore = false))
        assertEquals(
            "You've reviewed this series before. Change it if you've changed your mind.",
            reviewNote(EndReviewKind.SERIES, "Kavita", reviewedBefore = true),
        )
    }

    @Test
    fun seriesRowsSayWhereTheBookIs() {
        val mine = NextBook("a", "Greenmantle", null, null, position = 2.0, library = SocialLibraryLink("s", "Stump", bookId = "7"))
        val elsewhere = NextBook("b", "Mr Standfast", null, null, position = 3.0, hardcoverId = 30)
        val shelved = elsewhere.copy(hardcoverShelf = "Want to read")
        assertEquals("Book 2 · on Stump", nextBookLine(mine))
        assertEquals("Book 3 · on Hardcover", nextBookLine(elsewhere))
        assertEquals("Book 3 · Want to read on Hardcover", nextBookLine(shelved))
    }

    @Test
    fun theRowPastYourServersSaysWhereTheRestAre() {
        // issue #608 — after a manga's volumes on your servers.
        val rest = NextBook("series:rest", "Volume 14 and on", null, null, malId = 2, note = "Not on your servers · still coming out, says AniList")
        assertEquals("Not on your servers · still coming out, says AniList", nextBookLine(rest))
        // A book on your servers keeps its own line whatever its note.
        val mine = NextBook("a", "Volume 13", null, null, library = SocialLibraryLink("s", "Komga", bookId = "13"), note = "MAL · AniList")
        assertEquals("on Komga", nextBookLine(mine))
    }

    @Test
    fun bannerAfterSkippingTheReviewPage() {
        assertEquals("Ivanhoe is marked as Finished on Stump.", finishedBanner("Ivanhoe", "Stump", marked = true, undone = false))
        assertEquals("Ivanhoe is put back as it was on Stump.", finishedBanner("Ivanhoe", "Stump", marked = true, undone = true))
        assertNull(finishedBanner("Ivanhoe", "Stump", marked = false, undone = false))
    }

    @Test
    fun theReviewPageSaysFinished() {
        // issue #820 — the status is "Finished", as BookOrbit and Grimmory say it.
        assertEquals("Marked as Finished on BookOrbit", readLine("BookOrbit", undone = false))
        assertEquals("Put back as it was on BookOrbit", readLine("BookOrbit", undone = true))
    }

    @Test
    fun shelvesMoveOnePlaceAndStopAtTheEnds() {
        val setup = WhatsNextSetup()
        assertEquals(
            listOf(WhatsNextShelf.SIMILAR, WhatsNextShelf.SERIES, WhatsNextShelf.GENRE, WhatsNextShelf.AUTHOR, WhatsNextShelf.ARTIST),
            setup.moved(WhatsNextShelf.SIMILAR, up = true).shelves,
        )
        assertEquals(setup, setup.moved(WhatsNextShelf.SERIES, up = true))
        // issue #608 — More by the artist is last now.
        assertEquals(setup, setup.moved(WhatsNextShelf.ARTIST, up = false))
        assertEquals("3 shelves", whatsNextShelvesLabel(setup))
        assertEquals("1 shelf", whatsNextShelvesLabel(setup.copy(shown = setOf(WhatsNextShelf.SERIES))))
    }
}
