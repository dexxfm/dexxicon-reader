package net.dexxicon.reader.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * issue #707 — how long a book takes from the tap on Read to its first page (an audiobook: until
 * it plays), and where the time goes. Each kind is read from the server and from a download, and
 * every time is the first book after the app starts, which is the slowest case.
 *
 * Needs tools/perf/book_server.py running and `adb reverse tcp:8707 tcp:8707`.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(Parameterized::class)
class OpenBookBenchmark(private val title: String) {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun open() {
        val offline = title.endsWith("offline")
        rule.measureRepeated(
            packageName = PerfApp.PACKAGE_NAME,
            metrics = listOf("OpenBook", "OpenBook.detail", "OpenBook.file", "OpenBook.position", "OpenBook.page")
                .map { TraceSectionMetric(it, mode = TraceSectionMetric.Mode.Sum) },
            compilationMode = CompilationMode.Partial(BaselineProfileMode.UseIfAvailable),
            startupMode = null,
            iterations = 8,
            setupBlock = {
                killProcess()
                pressHome()
                startActivityAndWait()
                PerfApp.signIn(device)
                PerfApp.openBookPage(device, title)
                if (offline) PerfApp.keepOffline(device)
                device.waitForIdle()
            },
        ) {
            PerfApp.read(device)
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun titles(): List<String> {
            // "-e perf.only EPUB" measures one kind alone.
            val only = InstrumentationRegistry.getArguments().getString("perf.only")
            return listOf("EPUB", "PDF", "Comic", "Audiobook").filter { only == null || it == only }
                .flatMap { listOf("Perf $it offline", "Perf $it online") }
        }
    }
}
