package net.dexxicon.reader.shared.seriesstream

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #644 — Close on the page between issues does what system Back does. */
class LeaveStepTest {
    @Test
    fun thePageShownStopsTheRun() {
        // The page is up (the issue marked Read or not): the run stops, and its review page may follow.
        assertEquals(Leave.STOP_RUN, leaveStep(loading = false, markedRead = true))
        assertEquals(Leave.STOP_RUN, leaveStep(loading = false, markedRead = false))
    }

    @Test
    fun stillLoadingWithNothingMarkedLeavesQuietly() {
        assertEquals(Leave.QUIETLY, leaveStep(loading = true, markedRead = false))
    }

    @Test
    fun stillLoadingAfterTheMarkStopsTheRun() {
        // Continue directly marks the issue Read before the next one opens: that still counts.
        assertEquals(Leave.STOP_RUN, leaveStep(loading = true, markedRead = true))
    }
}
