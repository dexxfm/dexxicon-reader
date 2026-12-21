package net.dexxicon.reader.shared.settings

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Logger

/**
 * issue #874 — Settings › Report a problem's tap, on every platform: [PREPARING] shows in the app's
 * snackbar from the tap until [report] returns (the platform has opened its mail or share sheet, or
 * gave up), and taps meanwhile are ignored. A failure just clears the notice; the platform logs it.
 */
class ProblemReportRunner(
    private val scope: CoroutineScope,
    private val snackbar: SnackbarHostState,
    private val report: suspend () -> Unit,
) {
    var preparing = false
        private set

    fun start() {
        if (preparing) return
        preparing = true
        scope.launch {
            val notice = launch { snackbar.showSnackbar(PREPARING, duration = SnackbarDuration.Indefinite) }
            try {
                report()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w("Report", "Couldn't prepare the report: $e")
            } finally {
                notice.cancel()
                preparing = false
            }
        }
    }

    companion object {
        const val PREPARING = "Preparing the report…"
    }
}
