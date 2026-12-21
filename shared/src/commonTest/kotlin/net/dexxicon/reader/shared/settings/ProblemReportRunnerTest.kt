package net.dexxicon.reader.shared.settings

import androidx.compose.material3.SnackbarHostState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** issue #874 — "Preparing the report…" shows from the tap until the sheet is up, and repeat taps are ignored. */
class ProblemReportRunnerTest {
    @Test
    fun theNoticeShowsUntilTheReportIsUp() = runTest {
        val snackbar = SnackbarHostState()
        val sheetUp = CompletableDeferred<Unit>()
        var runs = 0
        val runner = ProblemReportRunner(backgroundScope, snackbar) {
            runs++
            sheetUp.await()
        }

        runner.start()
        runCurrent()
        assertEquals("Preparing the report…", snackbar.currentSnackbarData?.visuals?.message)
        assertTrue(runner.preparing)

        runner.start()
        runCurrent()
        assertEquals(1, runs)

        sheetUp.complete(Unit)
        runCurrent()
        assertNull(snackbar.currentSnackbarData)
        assertFalse(runner.preparing)

        runner.start()
        runCurrent()
        assertEquals(2, runs)
    }

    @Test
    fun aFailureClearsTheNotice() = runTest {
        val snackbar = SnackbarHostState()
        val runner = ProblemReportRunner(backgroundScope, snackbar) { error("no zip") }

        runner.start()
        runCurrent()
        assertNull(snackbar.currentSnackbarData)
        assertFalse(runner.preparing)
    }
}
