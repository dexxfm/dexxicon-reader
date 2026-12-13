package net.dexxicon.reader.baselineprofile

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.ByteArrayOutputStream
import java.util.regex.Pattern

/**
 * issues #707, #710 — drives the app against the stand-in server (tools/perf/book_server.py),
 * which the device reaches at [serverUrl] through `adb reverse`. The account is invented: that
 * server signs anyone in.
 */
internal object PerfApp {
    const val PACKAGE_NAME = "com.dexxfm.dexxicon_reader"

    /** Only ever the device's own address: no real server is measured, or signed in to. */
    private val serverUrl: String
        get() = (InstrumentationRegistry.getArguments().getString("perf.url") ?: "http://127.0.0.1:8707").also {
            require(Regex("http://127\\.0\\.0\\.1:\\d+").matches(it)) { "Not the stand-in server: $it" }
        }

    private const val WAIT_MS = 10_000L

    /** Gets past the first-run screens and adds the stand-in server, unless that's been done. */
    fun signIn(device: UiDevice) {
        if (device.wait(Until.hasObject(By.text("Get started")), 3_000) != true) return
        device.tap(By.text("Get started"))
        device.tap(By.text("BookOrbit or Grimmory"))
        device.clickIfShown(By.text("Next"))
        device.type("Server URL", serverUrl)
        device.type("Username", "perf")
        device.type("Password", "perf")
        // The keyboard covers the buttons; without one, Back would leave the form.
        if ("mInputShown=true" in device.executeShellCommand("dumpsys input_method")) device.pressBack()
        device.tap(By.text("Test connection"))
        device.need(By.textContains("connected")) // the last button does nothing until the test passes
        // Scrolled up: the last button may lie under the system's gesture bar, which takes the tap.
        device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 4, 40)
        // Each of these is tapped until it goes: a tap while the form still scrolls only stops it.
        val finish = listOf("Add and continue", "Next", "No thanks", "Start")
        repeat(20) {
            if (device.wait(Until.hasObject(library), 1_500) == true) return
            finish.firstOrNull { device.hasObject(By.text(it)) }?.let { device.clickIfShown(By.text(it)) }
        }
        check(device.hasObject(library)) { "The first-run screens didn't end" }
    }

    /** Opens [title]'s page from the Library. */
    fun openBookPage(device: UiDevice, title: String) {
        // The grid redraws as covers and servers arrive, and a tap during that can miss.
        repeat(6) {
            device.clickIfShown(library) // not there when the Library or a book's page is open
            // Home has cards with the same names, which open the reader itself.
            if (device.wait(Until.hasObject(By.desc("View: Books")), 3_000) == true) {
                device.waitForIdle()
                device.clickIfShown(By.descStartsWith("$title,"))
            }
            if (device.wait(Until.hasObject(By.text(readOrPlay)), 5_000) == true) return
            // A tap that missed can have opened a menu, which hides the rest of the screen.
            if (!device.hasObject(library) && !device.hasObject(By.desc("View: Books"))) device.pressBack()
        }
        val screen = ByteArrayOutputStream().also(device::dumpWindowHierarchy)
        error("The page of $title didn't open:\n$screen")
    }

    /** Shows every book in the Library, with their covers. */
    fun openLibrary(device: UiDevice) {
        device.tap(library)
        device.need(By.desc("View: Books"))
        device.waitForIdle()
        SystemClock.sleep(2_000) // the covers on the first screen
    }

    /** Scrolls the Library from the top to the bottom and back, as a thumb would. */
    fun scrollLibrary(device: UiDevice) {
        val (low, high) = device.displayHeight * 3 / 4 to device.displayHeight / 4
        fun fling(from: Int, to: Int) = repeat(5) {
            device.swipe(device.displayWidth / 2, from, device.displayWidth / 2, to, 12)
            SystemClock.sleep(600)
        }
        fling(low, high)
        fling(high, low)
    }

    /** Hides the open book's controls, as they are while someone reads. */
    fun hideControls(device: UiDevice) {
        device.click(device.displayWidth / 2, device.displayHeight / 2)
        check(device.wait(Until.gone(By.desc("Page slider")), WAIT_MS) == true) { "The reader's controls didn't hide" }
        SystemClock.sleep(1_000)
    }

    /** Swipes [pages] pages on, then back to where it was, so every run reads the same pages. */
    fun turnPages(device: UiDevice, pages: Int) {
        val (right, left) = device.displayWidth * 4 / 5 to device.displayWidth / 5
        fun swipe(from: Int, to: Int) = repeat(pages) {
            device.swipe(from, device.displayHeight / 2, to, device.displayHeight / 2, 12)
            SystemClock.sleep(700)
        }
        swipe(right, left)
        swipe(left, right)
    }

    /** Makes sure [title] (whose page is open) is kept on the device. */
    fun keepOffline(device: UiDevice) {
        if (!device.clickIfShown(By.text("Make available offline"))) return
        check(device.wait(Until.hasObject(By.textStartsWith("Downloaded")), 120_000) == true) { "The download didn't finish" }
    }

    /** Reads (or plays) the book whose page is open, and waits until it is up. */
    fun read(device: UiDevice) {
        device.tap(By.text(readOrPlay))
        check(device.wait(Until.hasObject(By.desc(Pattern.compile("Page slider|Pause"))), 60_000) == true) { "The book didn't open" }
        // The controls show a little before the first page does.
        SystemClock.sleep(3_000)
    }

    private val readOrPlay: Pattern = Pattern.compile("Read|Play|Continue.*|Resume.*")

    private val library: BySelector = By.desc("Library").pkg(PACKAGE_NAME)

    private fun UiDevice.need(selector: BySelector): UiObject2 =
        checkNotNull(wait(Until.findObject(selector), WAIT_MS)) { "Not on screen: $selector" }

    private fun UiDevice.tap(selector: BySelector) = need(selector).click()

    private fun UiDevice.clickIfShown(selector: BySelector): Boolean {
        val found = wait(Until.findObject(selector), 1_500) ?: return false
        return try {
            found.click()
            true
        } catch (_: StaleObjectException) {
            false // redrawn in between
        }
    }

    private fun UiDevice.type(label: String, value: String) {
        need(By.clazz("android.widget.EditText").hasDescendant(By.text(label))).text = value
    }
}
