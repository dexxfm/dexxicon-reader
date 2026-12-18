package net.dexxicon.reader.shared.library

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import net.dexxicon.reader.core.model.IssueDatePrecision
import net.dexxicon.reader.core.model.IssueDay
import net.dexxicon.reader.core.model.IssueEntry
import net.dexxicon.reader.core.model.Magazine
import net.dexxicon.reader.core.model.MagazineIssue
import net.dexxicon.reader.core.model.MagazineYear
import net.dexxicon.reader.shared.catalog.moreIssuesOf
import net.dexxicon.reader.shared.endofbook.issueFileLine
import net.dexxicon.reader.shared.endofbook.issueNumberLine
import net.dexxicon.reader.shared.endofbook.issueRowLine
import net.dexxicon.reader.shared.endofbook.upToDateText

/** issue #784 — the words of Library › Magazines, a magazine's page, its issues' shelf and the end of an issue. */
class MagazineTextTest {
    private val march = MagazineIssue("7", "Field & Lantern", IssueDay(2025, 3, 1), IssueDatePrecision.MONTH, number = "34")

    @Test
    fun magazineRowSaysTheLatestIssueAndHowMany() {
        val m = Magazine("s", "Home Library", "7", "Field & Lantern", issueCount = 34, latest = march)
        assertEquals("Latest: March 2025 · 34 issues", magazineLine(m))
        assertEquals("1 issue", magazineLine(m.copy(issueCount = 1, latest = null)))
        assertEquals("4 magazines", magazineCountText(4))
    }

    @Test
    fun magazineHeaderSaysCountYearsAndServer() {
        val years = listOf(MagazineYear(2025, 3), MagazineYear(2019, 30), MagazineYear(null, 1))
        assertEquals("34 issues · 2019 to 2025 · Home Library", magazineHeaderLine(years, "Home Library"))
        assertEquals("2 issues · 2025", magazineHeaderLine(listOf(MagazineYear(2025, 2)), null))
        assertEquals("No date", yearName(null))
    }

    @Test
    fun aYearRowShowsAsManyCoversAsFit() {
        assertEquals(5, coversThatFit(326.dp, 54.dp, 8.dp))
        assertEquals(3, coversThatFit(200.dp, 54.dp, 8.dp))
        assertEquals(1, coversThatFit(20.dp, 54.dp, 8.dp))
    }

    @Test
    fun aRefNeedsTheMagazine() {
        assertEquals(MagazineRef("s", "7", "Field & Lantern"), magazineRefOf("s", march))
        assertNull(magazineRefOf("s", MagazineIssue()))
        assertNull(magazineRefOf("s", null))
    }

    private fun entry(id: String, read: Boolean = false, pages: Int? = null, issue: MagazineIssue = march) =
        IssueEntry("s", id, id, issue, read = read, pageCount = pages)

    @Test
    fun moreIssuesPutsTheNextFirstThenTheEarlierOnesNewestFirst() {
        val all = listOf("1", "2", "3", "4", "5").map { entry(it) }
        val shelf = moreIssuesOf(all, "3")!!
        assertEquals("4", shelf.next?.bookId)
        assertEquals(listOf("4", "2", "1", "5"), shelf.issues.map { it.bookId })
        assertEquals(5, shelf.total)
        assertNull(moreIssuesOf(all.take(1), "1"))
        assertNull(moreIssuesOf(all, "missing"))
    }

    @Test
    fun endOfIssueLines() {
        assertEquals(
            "March 2025 is the newest issue on Home Library. New issues show first in Library › Magazines when they arrive.",
            upToDateText("March 2025", "Home Library"),
        )
        assertEquals("No. 34 · Field & Lantern", issueNumberLine(entry("a"), "Field & Lantern"))
        assertEquals("Downloaded · 96 pages", issueFileLine(entry("a", pages = 96), downloaded = true))
        assertNull(issueFileLine(entry("a"), downloaded = false))
        val special = march.copy(number = "31", special = true)
        assertEquals("No. 31 · Special issue", issueRowLine(entry("b", issue = special), downloaded = false))
        // issue #794 — "Double issue" only against a shorter usual issue.
        val summer = march.copy(number = "32", date = IssueDay(2025, 6, 1), endDate = IssueDay(2025, 8, 1))
        assertEquals("No. 32", issueRowLine(entry("c", issue = summer), downloaded = false, usualMonths = 3))
        assertEquals("No. 32 · Double issue", issueRowLine(entry("c", issue = summer), downloaded = false, usualMonths = 1))
    }
}
