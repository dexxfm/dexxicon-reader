package net.dexxicon.reader.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records the classes and methods used at startup, on each tab, and while reading or listening.
 * The profiles are bundled into the release APK/AAB and let ART pre-compile those paths, which
 * cuts cold start, the time to open a book, and first-frame jank.
 *
 * Run it again when the app has changed a lot (issue #709): with one API 33+ device or emulator
 * connected and the stand-in server up,
 *
 *     python tools/perf/book_server.py --port 8707
 *     adb reverse tcp:8707 tcp:8707
 *     ./gradlew :app:generateBaselineProfile -PallowUnsignedRelease
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    /** Signed in before anything is recorded, so startup shows a Home with books on it. */
    @Before
    fun signIn() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.executeShellCommand("monkey -p ${PerfApp.PACKAGE_NAME} -c android.intent.category.LAUNCHER 1")
        device.wait(Until.hasObject(By.pkg(PerfApp.PACKAGE_NAME)), 20_000)
        PerfApp.signIn(device)
    }

    /** Just the cold-start path, also used to lay out the code for a faster start. */
    @Test
    fun startup() = rule.collect(
        packageName = PerfApp.PACKAGE_NAME,
        includeInStartupProfile = true,
    ) {
        start()
    }

    /** Startup plus a scroll of every tab. */
    @Test
    fun screens() = rule.collect(packageName = PerfApp.PACKAGE_NAME) {
        start()
        listOf("Library", "Social", "Stats", "Settings", "Home").forEach { tab ->
            device.wait(Until.findObject(By.desc(tab).pkg(PerfApp.PACKAGE_NAME)), WAIT_MS)?.click()
            device.waitForIdle()
            repeat(2) {
                device.swipe(
                    device.displayWidth / 2,
                    (device.displayHeight * 0.7).toInt(),
                    device.displayWidth / 2,
                    (device.displayHeight * 0.25).toInt(),
                    8,
                )
                device.waitForIdle()
            }
        }
    }

    /** Opening a book of each kind, turning a few pages, and playing an audiobook. */
    @Test
    fun books() = rule.collect(packageName = PerfApp.PACKAGE_NAME) {
        listOf("EPUB", "PDF", "Comic", "Audiobook").forEach { kind ->
            killProcess()
            start()
            PerfApp.openBookPage(device, "Perf $kind online")
            PerfApp.read(device)
            if (kind != "Audiobook") {
                repeat(3) {
                    device.click(device.displayWidth * 9 / 10, device.displayHeight / 2)
                    device.waitForIdle()
                }
            }
        }
    }

    private fun MacrobenchmarkScope.start() {
        pressHome()
        startActivityAndWait()
        device.wait(Until.hasObject(By.desc("Library").pkg(PerfApp.PACKAGE_NAME)), WAIT_MS)
        device.waitForIdle()
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
