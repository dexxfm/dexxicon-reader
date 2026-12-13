package net.dexxicon.reader.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.MemoryUsageMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * issue #710 — how smoothly pages turn and the Library scrolls, and the most memory the app uses
 * meanwhile. The books are read from a download, so the connection plays no part. Runs like
 * [OpenBookBenchmark], whose "-e perf.only" works here too.
 */
@OptIn(ExperimentalMetricApi::class)
class ReadingBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun epub() = read("EPUB")

    @Test
    fun pdf() = read("PDF")

    @Test
    fun comic() = read("Comic")

    @Test
    fun library() = measure(setup = { PerfApp.openLibrary(device) }) { PerfApp.scrollLibrary(device) }

    private fun read(kind: String) {
        val only = InstrumentationRegistry.getArguments().getString("perf.only")
        assumeTrue(only == null || only == kind)
        measure(
            setup = {
                PerfApp.openBookPage(device, "Perf $kind offline")
                PerfApp.keepOffline(device)
                PerfApp.read(device)
                PerfApp.hideControls(device)
            },
        ) { PerfApp.turnPages(device, pages = 6) }
    }

    private fun measure(setup: MacrobenchmarkScope.() -> Unit, block: MacrobenchmarkScope.() -> Unit) =
        rule.measureRepeated(
            packageName = PerfApp.PACKAGE_NAME,
            metrics = listOf(FrameWorkMetric(), FrameTimingMetric(), MemoryUsageMetric(MemoryUsageMetric.Mode.Max)),
            compilationMode = CompilationMode.Partial(BaselineProfileMode.UseIfAvailable),
            startupMode = null,
            iterations = 5,
            setupBlock = {
                killProcess()
                pressHome()
                startActivityAndWait()
                PerfApp.signIn(device)
                setup()
            },
            measureBlock = block,
        )
}
