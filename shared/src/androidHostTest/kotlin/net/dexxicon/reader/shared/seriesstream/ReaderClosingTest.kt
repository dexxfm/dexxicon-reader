package net.dexxicon.reader.shared.seriesstream

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** issue #643 — the page between issues asks its question only once the reader has gone. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderClosingTest {
    @Test
    fun nothingWaitsBeforeAnIssueIsFinished() = runTest {
        assertFalse(ReaderClosing(backgroundScope).closing.value)
    }

    @Test
    fun questionsWaitFromTheLastPageUntilTheReaderHasGone() = runTest {
        val closing = ReaderClosing(backgroundScope, limitMillis = 3_000)
        closing.finished()
        assertTrue(closing.closing.value)
        advanceTimeBy(500)
        assertTrue(closing.closing.value, "a fast server's answer still waits for the reader")
        closing.gone()
        assertFalse(closing.closing.value)
    }

    @Test
    fun questionsShowAnywayIfTheReaderNeverSaysItHasGone() = runTest {
        val closing = ReaderClosing(backgroundScope, limitMillis = 3_000)
        closing.finished()
        advanceTimeBy(2_999)
        assertTrue(closing.closing.value)
        advanceTimeBy(2)
        runCurrent()
        assertFalse(closing.closing.value)
    }

    @Test
    fun theNextIssueFinishedStartsItsOwnWait() = runTest {
        val closing = ReaderClosing(backgroundScope, limitMillis = 3_000)
        closing.finished()
        advanceTimeBy(2_000)
        closing.gone()
        closing.finished()
        // The first issue's limit has gone with it: the second waits its own full time.
        advanceTimeBy(2_000)
        assertTrue(closing.closing.value)
        closing.gone()
        assertFalse(closing.closing.value)
    }
}
