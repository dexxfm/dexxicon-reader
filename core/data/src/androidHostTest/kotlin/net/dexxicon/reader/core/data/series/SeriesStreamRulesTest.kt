package net.dexxicon.reader.core.data.series

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import net.dexxicon.reader.core.datastore.SeriesStreamSettings
import net.dexxicon.reader.core.datastore.StreamAsk
import net.dexxicon.reader.core.datastore.StreamScope

/** issue #612 — the next issue of a series, the questions on the way, and the review page. */
class SeriesStreamRulesTest {

    private fun issue(n: Double?, vararg copies: IssueCopy) = SeriesIssue("Saga ${n ?: "?"}", n, copies = copies.toList())
    private fun on(server: String, id: String, downloaded: Boolean = false) = IssueCopy(server, server.uppercase(), id, downloaded)

    private val saga = listOf(
        issue(11.0, on("a", "11")),
        issue(12.0, on("a", "12")),
        issue(15.0, on("a", "15")),
        issue(16.0, on("b", "16")),
    )

    @Test
    fun theNextIssueIsTheNextNumber() {
        assertEquals(15.0, SeriesStreamRules.nextIssue(saga, "a", "12", 12.0)?.index)
        assertEquals(12.0, SeriesStreamRules.nextIssue(saga, "a", "11", 11.0)?.index)
    }

    @Test
    fun theLastIssueHasNoNext() {
        assertNull(SeriesStreamRules.nextIssue(saga, "b", "16", 16.0))
    }

    @Test
    fun numbersWinOverTheServersOrder() {
        val shuffled = listOf(saga[2], saga[0], saga[3], saga[1])
        assertEquals(15.0, SeriesStreamRules.nextIssue(shuffled, "a", "12", 12.0)?.index)
    }

    @Test
    fun withoutNumbersTheListOrderDecides() {
        val plain = listOf(issue(null, on("a", "x")), issue(null, on("a", "y")), issue(null, on("a", "z")))
        assertEquals("y", SeriesStreamRules.nextIssue(plain, "a", "x", null)?.copies?.single()?.bookId)
        assertNull(SeriesStreamRules.nextIssue(plain, "a", "z", null))
    }

    @Test
    fun theFinishedIssuesOwnNumberIsUsedWhenTheBookHasNone() {
        assertEquals(15.0, SeriesStreamRules.nextIssue(saga, "a", "12", null)?.index)
    }

    @Test
    fun aHalfIssueIsNotAGap() {
        assertNull(SeriesStreamRules.gap(12.0, 12.5))
        assertNull(SeriesStreamRules.gap(12.5, 13.0))
        assertNull(SeriesStreamRules.gap(12.0, 13.0))
    }

    @Test
    fun missingWholeNumbersAreAGap() {
        assertEquals(IssueGap(13, 14), SeriesStreamRules.gap(12.0, 15.0))
        assertEquals(IssueGap(13, 13), SeriesStreamRules.gap(12.5, 14.0))
        assertNull(SeriesStreamRules.gap(null, 15.0))
        assertNull(SeriesStreamRules.gap(12.0, null))
    }

    @Test
    fun theSameServersCopyFirstThenADownloadedOne() {
        val both = issue(13.0, on("b", "13b", downloaded = true), on("a", "13a"))
        assertEquals("13a", SeriesStreamRules.chooseCopy(both, "a")?.bookId)
        val elsewhere = issue(13.0, on("b", "13b"), on("c", "13c", downloaded = true))
        assertEquals("13c", SeriesStreamRules.chooseCopy(elsewhere, "a")?.bookId)
        assertEquals("13b", SeriesStreamRules.chooseCopy(issue(13.0, on("b", "13b"), on("c", "13c")), "a")?.bookId)
    }

    @Test
    fun nextKnowsTheGapAndTheOtherServer() {
        val next = SeriesStreamRules.next(saga[3], "a", 12.0)!!
        assertEquals(IssueGap(13, 15), next.gap)
        assertTrue(next.otherServer)
        val same = SeriesStreamRules.next(saga[1], "a", 11.0)!!
        assertNull(same.gap)
        assertFalse(same.otherServer)
    }

    private val all = SeriesStreamSettings()
    private fun nextOn(server: String = "a", downloaded: Boolean = false, gap: IssueGap? = null) =
        NextIssue(issue(13.0, on(server, "13", downloaded)), on(server, "13", downloaded), gap, otherServer = server != "a")

    @Test
    fun noNextIssueIsTheEndOfTheSeries() {
        assertEquals(StreamStep.EndOfSeries, SeriesStreamRules.step(null, all, "saga", StreamAnswers()))
    }

    @Test
    fun aRunThatReachesTheLastIssueEndsOnItsReviewPage() {
        // issue #635 — issues read before this one in the run: the review page, not the usual end.
        assertEquals(StreamStep.RunEnd, SeriesStreamRules.step(null, all, "saga", StreamAnswers(), runIssues = 2))
        assertEquals(StreamStep.RunEnd, SeriesStreamRules.step(null, all.copy(reviewPage = StreamAsk.ALWAYS), "saga", StreamAnswers(), runIssues = 1))
        // The last issue read on its own is the usual end of the book.
        assertEquals(StreamStep.EndOfSeries, SeriesStreamRules.step(null, all, "saga", StreamAnswers(), runIssues = 0))
        // The review page turned off: the usual end of the book too.
        assertEquals(StreamStep.EndOfSeries, SeriesStreamRules.step(null, all.copy(reviewPage = StreamAsk.NEVER), "saga", StreamAnswers(), runIssues = 3))
        // A next issue still goes on, whatever the run read.
        assertEquals(StreamStep.Open(nextOn(downloaded = true), false), SeriesStreamRules.step(nextOn(downloaded = true), all, "saga", StreamAnswers(), runIssues = 3))
    }

    @Test
    fun endsRun() {
        assertTrue(SeriesStreamRules.endsRun(all, 1))
        assertFalse(SeriesStreamRules.endsRun(all, 0))
        assertFalse(SeriesStreamRules.endsRun(all.copy(reviewPage = StreamAsk.NEVER), 4))
    }

    @Test
    fun aDownloadedNextIssueOpensWithoutAQuestion() {
        assertEquals(StreamStep.Open(nextOn(downloaded = true), download = false), SeriesStreamRules.step(nextOn(downloaded = true), all, "saga", StreamAnswers()))
    }

    @Test
    fun downloadingIsAskedUntilKept() {
        assertEquals(StreamStep.Ask(StreamQuestion.DOWNLOAD), SeriesStreamRules.step(nextOn(), all, "saga", StreamAnswers()))
        assertEquals(StreamStep.Open(nextOn(), true), SeriesStreamRules.step(nextOn(), all.copy(download = StreamAsk.ALWAYS), "saga", StreamAnswers()))
        assertEquals(StreamStep.Open(nextOn(), false), SeriesStreamRules.step(nextOn(), all.copy(download = StreamAsk.NEVER), "saga", StreamAnswers()))
        // Answered once without remembering: for the rest of this run.
        assertEquals(StreamStep.Open(nextOn(), false), SeriesStreamRules.step(nextOn(), all, "saga", StreamAnswers(download = false)))
    }

    @Test
    fun aGapIsAskedEachTime() {
        val gapped = nextOn(downloaded = true, gap = IssueGap(13, 14))
        val kept = all.copy(download = StreamAsk.ALWAYS, otherServers = StreamAsk.ALWAYS)
        assertEquals(StreamStep.Ask(StreamQuestion.GAP), SeriesStreamRules.step(gapped, kept, "saga", StreamAnswers()))
        assertEquals(StreamStep.Open(gapped, false), SeriesStreamRules.step(gapped, kept, "saga", StreamAnswers(gapAccepted = true)))
    }

    @Test
    fun anotherServerIsAskedThenKept() {
        val there = nextOn(server = "b", downloaded = true)
        assertEquals(StreamStep.Ask(StreamQuestion.OTHER_SERVER), SeriesStreamRules.step(there, all, "saga", StreamAnswers()))
        assertEquals(StreamStep.Stop, SeriesStreamRules.step(there, all.copy(otherServers = StreamAsk.NEVER), "saga", StreamAnswers()))
        assertEquals(StreamStep.Open(there, false), SeriesStreamRules.step(there, all.copy(otherServers = StreamAsk.ALWAYS), "saga", StreamAnswers()))
        assertEquals(StreamStep.Stop, SeriesStreamRules.step(there, all, "saga", StreamAnswers(otherServer = false)))
    }

    @Test
    fun questionsComeInOrder() {
        val everything = NextIssue(issue(15.0, on("b", "15")), on("b", "15"), IssueGap(13, 14), otherServer = true)
        assertEquals(StreamStep.Ask(StreamQuestion.GAP), SeriesStreamRules.step(everything, all, "saga", StreamAnswers()))
        assertEquals(StreamStep.Ask(StreamQuestion.OTHER_SERVER), SeriesStreamRules.step(everything, all, "saga", StreamAnswers(gapAccepted = true)))
        assertEquals(
            StreamStep.Ask(StreamQuestion.DOWNLOAD),
            SeriesStreamRules.step(everything, all, "saga", StreamAnswers(gapAccepted = true, otherServer = true)),
        )
    }

    @Test
    fun thisSeriesAsksOncePerSeries() {
        val thisOnly = all.copy(scope = StreamScope.THIS_SERIES, download = StreamAsk.NEVER)
        assertEquals(StreamStep.Ask(StreamQuestion.THIS_SERIES), SeriesStreamRules.step(nextOn(), thisOnly, "saga", StreamAnswers()))
        val yes = thisOnly.copy(seriesChoices = mapOf("saga" to true))
        assertEquals(StreamStep.Open(nextOn(), false), SeriesStreamRules.step(nextOn(), yes, "saga", StreamAnswers()))
        val no = thisOnly.copy(seriesChoices = mapOf("saga" to false))
        assertEquals(StreamStep.EndOfSeries, SeriesStreamRules.step(nextOn(), no, "saga", StreamAnswers()))
        assertEquals(StreamStep.Open(nextOn(), false), SeriesStreamRules.step(nextOn(), thisOnly, "saga", StreamAnswers(thisSeries = true)))
    }

    @Test
    fun offMeansTheUsualEnd() {
        val off = all.copy(scope = StreamScope.OFF)
        assertFalse(SeriesStreamRules.handlesEnd(off))
        assertTrue(SeriesStreamRules.handlesEnd(all))
        assertEquals(StreamStep.EndOfSeries, SeriesStreamRules.step(nextOn(downloaded = true), off, "saga", StreamAnswers()))
    }

    @Test
    fun downloadingAhead() {
        assertFalse(SeriesStreamRules.downloadsAhead(all, StreamAnswers()))
        assertTrue(SeriesStreamRules.downloadsAhead(all, StreamAnswers(download = true)))
        assertTrue(SeriesStreamRules.downloadsAhead(all.copy(download = StreamAsk.ALWAYS), StreamAnswers()))
    }

    @Test
    fun theReviewPageWhenARunStops() {
        assertEquals(RunReview.SHOW_AND_ASK, SeriesStreamRules.reviewAtStop(StreamAsk.ASK, 2))
        assertEquals(RunReview.SHOW, SeriesStreamRules.reviewAtStop(StreamAsk.ALWAYS, 1))
        assertEquals(RunReview.NONE, SeriesStreamRules.reviewAtStop(StreamAsk.NEVER, 3))
        assertEquals(RunReview.NONE, SeriesStreamRules.reviewAtStop(StreamAsk.ALWAYS, 0))
    }

    @Test
    fun seriesMatchByNameAside() {
        assertEquals("the  walking dead".let(SeriesStreamRules::seriesKey), SeriesStreamRules.seriesKey(" The Walking\tDead "))
    }
}
