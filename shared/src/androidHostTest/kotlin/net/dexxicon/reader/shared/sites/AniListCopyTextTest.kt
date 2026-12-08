package net.dexxicon.reader.shared.sites

import net.dexxicon.reader.core.data.sites.AniListCopy
import net.dexxicon.reader.core.data.sites.AniListCopyPreview
import net.dexxicon.reader.core.data.sites.ReadingSite
import net.dexxicon.reader.shared.endofbook.siteReviewNote
import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #603, board "copy" — what Copy to AniList says and how many series it copies. */
class AniListCopyTextTest {

    private val nine = (1..9).map { "Series $it" to it }

    @Test
    fun oneSeriesNotFoundIsListedAfterCopying() {
        val v = AniListCopyPreview(nine, listOf("Odd one"), missing = 2)
        assertEquals("9 of 10 series found on AniList. The other one is listed after copying, to find by hand.", AniListCopyText.found(v))
        assertEquals("Copy 9 series", AniListCopyText.button(AniListCopyText.toCopy(v, addMissing = true)))
        assertEquals(7, AniListCopyText.toCopy(v, addMissing = false))
    }

    @Test
    fun everythingFoundOrSeveralNot() {
        assertEquals("All 9 series found on AniList.", AniListCopyText.found(AniListCopyPreview(nine, emptyList(), 0)))
        assertEquals(
            "9 of 12 series found on AniList. The other 3 are listed after copying, to find by hand.",
            AniListCopyText.found(AniListCopyPreview(nine, listOf("a", "b", "c"), 0)),
        )
        assertEquals("Copy 1 series", AniListCopyText.button(1))
    }

    @Test
    fun aCopiedListSaysWhereItCameFrom() {
        assertEquals("From Komga · AniList list · kept in step", copyLine(AniListCopy("Sunday manga", "s", "g", "Sunday manga", serverName = "Komga")))
        assertEquals("AniList list", copyLine(AniListCopy("x", "s", "g", "x", keepInStep = false)))
    }

    @Test
    fun aReviewWrittenAtTheEndStaysOnTheServer() {
        assertEquals("AniList reviews are written on anilist.co. Your text stays on Kavita.", siteReviewNote(ReadingSite.ANILIST, "Kavita"))
    }
}
