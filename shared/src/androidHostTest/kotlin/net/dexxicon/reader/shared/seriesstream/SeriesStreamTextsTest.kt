package net.dexxicon.reader.shared.seriesstream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import net.dexxicon.reader.core.data.series.IssueGap
import net.dexxicon.reader.core.data.series.IssueRef
import net.dexxicon.reader.core.data.series.RunIssue

/** issue #612 — the revised mockups' words (owner, 2026-12-09). */
class SeriesStreamTextsTest {

    private fun run(n: Int, stars: Int? = null, read: Boolean = true, server: String = "Tidebank", sites: List<String> = listOf("Metron")) =
        RunIssue(IssueRef("a", "$n"), "Saga $n", n.toDouble(), server, stars = stars, markedRead = read, sites = sites)

    @Test
    fun issueTitles() {
        assertEquals("Saga #12", issueTitle("Saga", 12.0, "Saga 012"))
        assertEquals("Saga #12.5", issueTitle("Saga", 12.5, "x"))
        assertEquals("One-shot", issueTitle(null, 1.0, "One-shot"))
        assertEquals("#15", issueShort(15.0, "x"))
    }

    @Test
    fun theBetweenPage() {
        assertEquals("Saga #12 finished", finishedLine("Saga #12"))
        assertEquals("24 pages · Downloaded", nextIssueLine(24, downloaded = true, otherServerName = null))
        assertEquals("24 pages · Not downloaded", nextIssueLine(24, downloaded = false, otherServerName = null))
        assertEquals("24 pages · On Harbour Comics", nextIssueLine(24, downloaded = false, otherServerName = "Harbour Comics"))
        assertEquals("Not downloaded", nextIssueLine(null, downloaded = false, otherServerName = null))
        assertEquals("Turn the page to open Saga #13", turnPageHint("Saga #13"))
        assertEquals("Read on 8 Dec. Sent when the next issue opens.", siteBetweenLine("Read on 8 Dec"))
        // issue #635 — at the last issue of the series, the update goes when you finish.
        assertEquals("Read on 8 Dec. Sent when you finish.", siteBetweenLine("Read on 8 Dec", atSeriesEnd = true))
        assertEquals("Sent when you finish.", siteBetweenLine("", atSeriesEnd = true))
        assertEquals("Saga #14 is the last issue on your servers.", seriesEndLine("Saga #14"))
        assertEquals("Saga #12 was marked as Finished on Tidebank.", directNotice("Saga #12", "Tidebank"))
    }

    @Test
    fun theQuestions() {
        assertEquals("Saga #13 and #14 are not available", gapTitle("Saga", IssueGap(13, 14)))
        assertEquals("Saga #13 is not available", gapTitle("Saga", IssueGap(13, 13)))
        assertEquals("Saga #13 to #20 are not available", gapTitle("Saga", IssueGap(13, 20)))
        assertEquals(
            "None of your servers has these issues. The next issue available is Saga #15.",
            gapBody(IssueGap(13, 14), "Saga #15"),
        )
        assertEquals("Continue with #15", gapContinue("#15"))
        assertEquals(
            "Saga #13 is not downloaded. The app can download the next issue in a series while you read, so that it opens without an internet connection.",
            downloadBody("Saga #13"),
        )
        assertEquals(
            "Saga #13 is not on Tidebank, but it is available on Harbour Comics. Its reading progress will be saved on Harbour Comics.",
            otherServerBody("Saga #13", "Tidebank", "Harbour Comics"),
        )
    }

    @Test
    fun theReviewPage() {
        val three = listOf(run(12, stars = 4), run(13), run(14, stars = 5))
        assertEquals("You read 3 issues", runHeading(3))
        assertEquals("You read 1 issue", runHeading(1))
        assertEquals("Saga #12 to #14 are marked as Finished on Tidebank.", runReadLine("Saga", three))
        assertEquals("Saga #12 and #13 are marked as Finished on Tidebank.", runReadLine("Saga", three.take(2)))
        assertEquals("Saga #12 is marked as Finished on Tidebank.", runReadLine("Saga", three.take(1)))
        assertEquals("Saga #12 and #13 are marked as Finished on your servers.", runReadLine("Saga", listOf(run(12), run(13, server = "Harbour"))))
        assertNull(runReadLine("Saga", listOf(run(12, read = false))))
        assertEquals("Finished · Rated", runRowLine(three[0], last = false))
        assertEquals("Finished", runRowLine(three[1], last = false))
        assertEquals("Finished · Last issue read", runRowLine(three[2], last = true))
        assertEquals("Saga #12, #13 and #14 are recorded as read.", runSiteLine("Saga", three))
        assertEquals("Saga #12 is recorded as read.", runSiteLine("Saga", three.take(1)))
        assertEquals("Review Saga #14", runReviewLabel("Saga #14"))
    }
}
