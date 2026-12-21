package net.dexxicon.reader.core.common.crash

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** issue #874 — Report a problem's email and zip, the same on Android and iPhone/iPad. */
class ProblemReportTest {
    private fun device(appMemoryMb: Long? = 241, simulator: Boolean = false, ai: String? = "available (code 0)") = AppleDevice(
        appVersion = "2.6.2",
        build = "71",
        bundleId = "net.dexxicon.reader",
        systemName = "iOS",
        systemVersion = "26.5",
        model = "iPhone",
        modelId = "iPhone17,2",
        simulator = simulator,
        locale = "en_US",
        appMemoryMb = appMemoryMb,
        deviceMemoryMb = 8192,
        appleIntelligence = ai,
    )

    @Test
    fun theEmailIsTheOneAndroidAlwaysSent() {
        assertEquals("dexxfm@outlook.com", ProblemReport.CONTACT_EMAIL)
        assertEquals("Dexxicon Reader — feedback", ProblemReport.SUBJECT)
        assertEquals(
            "(Describe what happened, then hit Send — a zip of the app's logs is attached.)\n\nApp: 1.0 (1)\n",
            ProblemReport.body("App: 1.0 (1)"),
        )
    }

    @Test
    fun anIphonesDeviceBlockHasEveryLine() {
        assertEquals(
            "App: 2.6.2 (71)  (net.dexxicon.reader)\n" +
                "iOS: 26.5\n" +
                "Device: iPhone (iPhone17,2)\n" +
                "Locale: en_US\n" +
                "Memory: 241 MB used by the app / 8192 MB on the device\n" +
                "Apple Intelligence: available (code 0)",
            ProblemReport.appleDeviceBlock(device()),
        )
    }

    @Test
    fun missingFactsLeaveTheirPartOut() {
        val block = ProblemReport.appleDeviceBlock(device(appMemoryMb = null, simulator = true, ai = null))
        assertTrue("Device: iPhone (iPhone17,2, simulator)" in block)
        assertTrue(block.endsWith("Memory: 8192 MB on the device"))
        assertTrue("Apple Intelligence" !in block)
    }

    @Test
    fun theSummaryMatchesAndroidsDeviceTxt() {
        assertEquals(
            "Dexxicon Reader — diagnostics\n" + "=".repeat(30) + "\nCaptured: 2026-12-21 10:00:00 GMT\n\nApp: 1.0 (1)\n",
            ProblemReport.summary("App: 1.0 (1)", "2026-12-21 10:00:00 GMT"),
        )
    }

    @Test
    fun theZipHoldsTheDeviceAndTheLog() {
        val zip = ProblemReport.zip("App: 1.0 (1)", "now", "12:00 [XRay] Apple Intelligence: available (code 0)")
        val text = zip.decodeToString()
        // A ZIP: local header first, end-of-directory record last, two entries.
        assertEquals(listOf(0x50, 0x4B, 0x03, 0x04), zip.take(4).map { it.toInt() and 0xFF })
        val end = zip.size - 22
        assertEquals(listOf(0x50, 0x4B, 0x05, 0x06), zip.copyOfRange(end, end + 4).map { it.toInt() and 0xFF })
        assertEquals(2, zip[end + 10].toInt())
        // Stored, so the text is there as written.
        assertTrue("device.txt" in text && "log.txt" in text)
        assertTrue("Captured: now" in text && "App: 1.0 (1)" in text)
        assertTrue("[XRay] Apple Intelligence: available (code 0)" in text)
    }

    @Test
    fun anEmptyLogSaysSo() {
        assertTrue("(the log was empty)" in ProblemReport.zip("App", "now", "").decodeToString())
    }
}
