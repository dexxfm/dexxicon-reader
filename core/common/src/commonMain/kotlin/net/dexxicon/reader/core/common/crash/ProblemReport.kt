package net.dexxicon.reader.core.common.crash

import net.dexxicon.reader.core.common.ebook.ZipWriter

/**
 * issue #874 — Settings › Feedback › Report a problem's email, the same on Android and on iPhone
 * and iPad: who it goes to, its subject, its body, and (iPhone and iPad) the device block and the
 * log zip. Nothing here sends anything: the user's mail app does, and only when they tap Send.
 */
object ProblemReport {
    const val CONTACT_EMAIL = "dexxfm@outlook.com"
    const val SUBJECT = "Dexxicon Reader — feedback"
    const val INTRO = "(Describe what happened, then hit Send — a zip of the app's logs is attached.)"

    /** The email's body: a line asking what happened, then [deviceBlock]. */
    fun body(deviceBlock: String): String = buildString {
        appendLine(INTRO)
        appendLine()
        appendLine(deviceBlock)
    }

    /** `device.txt` in the zip, as Android's `DiagnosticsArchive` writes it. */
    fun summary(deviceBlock: String, captured: String): String = buildString {
        appendLine("Dexxicon Reader — diagnostics")
        appendLine("=".repeat(30))
        appendLine("Captured: $captured")
        appendLine()
        appendLine(deviceBlock)
    }

    /** The iPhone's zip: `device.txt`, then `log.txt` (this run's log, as Android's `logcat.txt`). */
    fun zip(deviceBlock: String, captured: String, log: String): ByteArray {
        val out = ArrayList<ByteArray>()
        val zip = ZipWriter { bytes, offset, length -> out += bytes.copyOfRange(offset, offset + length) }
        zip.add("device.txt", summary(deviceBlock, captured).encodeToByteArray())
        zip.add("log.txt", log.ifBlank { "(the log was empty)" }.encodeToByteArray())
        zip.finish()
        val all = ByteArray(out.sumOf { it.size })
        var at = 0
        for (part in out) {
            part.copyInto(all, at)
            at += part.size
        }
        return all
    }

    /** The iPhone's and iPad's device block, in the shape of Android's `CrashReporter.deviceBlock`. */
    fun appleDeviceBlock(device: AppleDevice): String = buildString {
        appendLine("App: ${device.appVersion} (${device.build})  (${device.bundleId})")
        appendLine("${device.systemName}: ${device.systemVersion}")
        val where = if (device.simulator) "${device.modelId}, simulator" else device.modelId
        appendLine("Device: ${device.model} ($where)")
        appendLine("Locale: ${device.locale}")
        val used = device.appMemoryMb?.let { "$it MB used by the app / " }.orEmpty()
        append("Memory: ${used}${device.deviceMemoryMb} MB on the device")
        device.appleIntelligence?.let {
            appendLine()
            append("Apple Intelligence: $it")
        }
    }
}

/** What [ProblemReport.appleDeviceBlock] says about an iPhone or iPad. */
class AppleDevice(
    val appVersion: String,
    val build: String,
    val bundleId: String,
    /** `UIDevice.systemName`: "iOS", or "iPadOS" on an iPad. */
    val systemName: String,
    val systemVersion: String,
    /** `UIDevice.model`: "iPhone" or "iPad". */
    val model: String,
    /** The hardware's identifier, such as "iPhone17,2". */
    val modelId: String,
    val simulator: Boolean,
    val locale: String,
    /** The app's own memory footprint, when the system gives it. */
    val appMemoryMb: Long?,
    val deviceMemoryMb: Long,
    /** X-Ray's view of Apple Intelligence on this device, in words; null leaves the line out. */
    val appleIntelligence: String?,
)
