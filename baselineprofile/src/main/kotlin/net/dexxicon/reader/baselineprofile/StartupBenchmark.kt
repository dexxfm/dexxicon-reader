package net.dexxicon.reader.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Start-up timing. [coldStart] and [warmStart] open on a signed-in Home, which is what a reader
 * sees; tools/perf/release_check.py runs them before each release (issue #710), against the
 * stand-in server. The others time a fresh install with and without the baseline profile.
 * Run: `./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun startupNoCompilation() = startup(CompilationMode.None())

    @Test
    fun startupBaselineProfile() =
        startup(CompilationMode.Partial(BaselineProfileMode.Require))

    @Test
    fun startupFullCompilation() = startup(CompilationMode.Full())

    @Test
    fun coldStart() = signedIn(StartupMode.COLD)

    @Test
    fun warmStart() = signedIn(StartupMode.WARM)

    private fun signedIn(startupMode: StartupMode) {
        var ready = false
        rule.measureRepeated(
            packageName = PerfApp.PACKAGE_NAME,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
            startupMode = startupMode,
            iterations = 10,
            setupBlock = {
                if (!ready) {
                    startActivityAndWait()
                    PerfApp.signIn(device)
                    ready = true
                }
                pressHome()
            },
        ) {
            startActivityAndWait()
        }
    }

    private fun startup(mode: CompilationMode) = rule.measureRepeated(
        packageName = "com.dexxfm.dexxicon_reader",
        metrics = listOf(StartupTimingMetric()),
        compilationMode = mode,
        startupMode = StartupMode.COLD,
        iterations = 10,
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait()
    }
}
