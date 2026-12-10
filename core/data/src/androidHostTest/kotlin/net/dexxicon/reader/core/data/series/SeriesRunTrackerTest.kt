package net.dexxicon.reader.core.data.series

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/** issue #612 — a run of issues: how it grows, and when it stops. */
class SeriesRunTrackerTest {

    private val i12 = IssueRef("a", "12")
    private val i13 = IssueRef("a", "13")
    private val i14 = IssueRef("a", "14")
    private fun read(ref: IssueRef) = RunIssue(ref, "Saga ${ref.bookId}", ref.bookId.toDouble(), "Tidebank")

    /** Finish [ref], pass its page between issues and open [next]. */
    private fun SeriesRunTracker.through(ref: IssueRef, next: IssueRef?) {
        finished(ref)
        runFor(ref, "saga", "Saga")
        passed(read(ref))
        if (next != null) opened(next)
    }

    @Test
    fun aRunGrowsIssueByIssue() {
        val tracker = SeriesRunTracker()
        tracker.through(i12, i13)
        tracker.through(i13, i14)
        assertEquals(listOf(i12, i13), tracker.run?.issues?.map { it.ref })
        assertEquals(i14, tracker.run?.reading)
    }

    @Test
    fun closingTheOpenedIssueStopsTheRun() {
        val tracker = SeriesRunTracker()
        tracker.through(i12, i13)
        val stopped = tracker.readerClosed(i13)
        assertNotNull(stopped)
        assertEquals(listOf(i12), stopped!!.issues.map { it.ref })
        assertNull(tracker.run)
    }

    @Test
    fun closingAfterTheLastPageDoesNotStopIt() {
        val tracker = SeriesRunTracker()
        tracker.through(i12, i13)
        tracker.finished(i13)
        assertNull(tracker.readerClosed(i13))
        // The run goes on from the issue it opened.
        assertEquals(listOf(i12), tracker.runFor(i13, "saga", "Saga").issues.map { it.ref })
    }

    @Test
    fun anotherBookIsNotTheRunsBusiness() {
        val tracker = SeriesRunTracker()
        tracker.through(i12, i13)
        assertNull(tracker.readerClosed(IssueRef("b", "other")))
        assertEquals(i13, tracker.run?.reading)
    }

    @Test
    fun finishingABookTheRunDidNotOpenStartsAfresh() {
        val tracker = SeriesRunTracker()
        tracker.through(i12, i13)
        tracker.finished(IssueRef("a", "40"))
        assertNull(tracker.run)
        assertTrue(tracker.runFor(IssueRef("a", "40"), "saga", "Saga").issues.isEmpty())
    }

    @Test
    fun anotherSeriesIsANewRun() {
        val tracker = SeriesRunTracker()
        tracker.through(i12, null)
        assertTrue(tracker.runFor(i13, "paper girls", "Paper Girls").issues.isEmpty())
    }

    @Test
    fun stoppingReturnsWhatWasRead() {
        val tracker = SeriesRunTracker()
        tracker.through(i12, i13)
        tracker.through(i13, null)
        assertEquals(2, tracker.stop()?.issues?.size)
        assertNull(tracker.run)
        assertNull(tracker.stop())
    }

    @Test
    fun answersLastForTheRun() {
        val tracker = SeriesRunTracker()
        tracker.finished(i12)
        tracker.runFor(i12, "saga", "Saga")
        tracker.answer { it.copy(download = false) }
        tracker.passed(read(i12))
        tracker.opened(i13)
        tracker.finished(i13)
        assertEquals(false, tracker.runFor(i13, "saga", "Saga").answers.download)
    }

    @Test
    fun undoUnmarksAnIssueAlreadyPassed() {
        val tracker = SeriesRunTracker()
        tracker.through(i12, i13)
        tracker.undone(i12)
        assertEquals(false, tracker.run?.issues?.single()?.markedRead)
    }
}
