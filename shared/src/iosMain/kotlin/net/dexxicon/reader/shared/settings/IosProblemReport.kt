package net.dexxicon.reader.shared.settings

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.crash.AppleDevice
import net.dexxicon.reader.core.common.crash.ProblemReport
import net.dexxicon.reader.shared.reader.xray.AppleAiStatus
import net.dexxicon.reader.shared.reader.xray.appleAiCode
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSBundle
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSFileManager
import platform.Foundation.NSLocale
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask
import platform.Foundation.currentLocale
import platform.Foundation.localeIdentifier
import platform.UIKit.UIDevice
import platform.darwin.KERN_SUCCESS
import platform.darwin.TASK_VM_INFO
import platform.darwin.integer_tVar
import platform.darwin.mach_msg_type_number_tVar
import platform.darwin.mach_task_self_
import platform.darwin.task_info
import platform.darwin.task_vm_info_data_t
import platform.posix.uname
import platform.posix.utsname

/**
 * issue #874 — Settings › Feedback › Report a problem on iPhone and iPad, as Android has it: an
 * email to [ProblemReport.CONTACT_EMAIL] with the device block and a zip of this run's log.
 * Kotlin writes the text and the zip; Swift (`ProblemReportSheet.swift`) reads the log, which only
 * Swift can reach (`OSLogStore`), and opens the email, or the share sheet where Mail isn't set up.
 */
class ProblemReportCalls(
    /** This run's log, oldest line first. Called off the main thread. */
    val log: () -> String,
    /**
     * Opens the email on the main thread; [zipPath] is empty when the zip couldn't be written.
     * [done] is called once the sheet is on screen (or couldn't be shown), which clears the
     * "Preparing the report…" notice.
     */
    val present: (zipPath: String, recipient: String, subject: String, body: String, done: () -> Unit) -> Unit,
)

private var reporter: ProblemReportCalls? = null

/** Swift hands these over when the app starts (`ProblemReportSheet.install()`). */
fun setProblemReporter(calls: ProblemReportCalls) {
    reporter = calls
}

/**
 * The row's tap ([ProblemReportRunner] shows the notice and ignores taps meanwhile): gathers the
 * report off the main thread, then hands it to Swift and returns once its sheet is up.
 */
internal suspend fun reportProblem() {
    val swift = reporter ?: return
    val device = ProblemReport.appleDeviceBlock(appleDevice())
    val now = NSDate()
    val captured = format(now, "yyyy-MM-dd HH:mm:ss zzz")
    val stamp = format(now, "yyyyMMdd-HHmmss")
    val zip = withContext(Dispatchers.Default) { writeZip(device, captured, stamp, swift.log()) }
    withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { shown ->
            swift.present(zip.orEmpty(), ProblemReport.CONTACT_EMAIL, ProblemReport.SUBJECT, ProblemReport.body(device)) {
                if (shown.isActive) shown.resume(Unit)
            }
        }
    }
}

/** `Caches/diagnostics/dexxicon-logs-<stamp>.zip`, as Android names it; the last few are kept. */
private fun writeZip(device: String, captured: String, stamp: String, log: String): String? = runCatching {
    val base = (NSFileManager.defaultManager.URLsForDirectory(NSCachesDirectory, NSUserDomainMask).firstOrNull() as? NSURL)?.path
        ?: return null
    val dir = "$base/diagnostics".toPath()
    val files = FileSystem.SYSTEM
    files.createDirectories(dir)
    files.list(dir).filter { it.name.endsWith(".zip") }.sortedByDescending { it.name }.drop(MAX_ZIPS - 1).forEach { files.delete(it) }
    val path = dir / "dexxicon-logs-$stamp.zip"
    val bytes = ProblemReport.zip(device, captured, log)
    files.write(path) { write(bytes) }
    path.toString()
}.onFailure { Logger.w(TAG, "Couldn't write the log zip: $it") }.getOrNull()

private const val TAG = "Report"
private const val MAX_ZIPS = 3

@OptIn(ExperimentalForeignApi::class)
private fun appleDevice(): AppleDevice {
    val info = NSBundle.mainBundle.infoDictionary
    val device = UIDevice.currentDevice
    val simulatorModel = NSProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] as? String
    return AppleDevice(
        appVersion = info?.get("CFBundleShortVersionString") as? String ?: "unknown",
        build = info?.get("CFBundleVersion") as? String ?: "unknown",
        bundleId = NSBundle.mainBundle.bundleIdentifier ?: "unknown",
        systemName = device.systemName,
        systemVersion = device.systemVersion,
        model = device.model,
        modelId = simulatorModel ?: machine(),
        simulator = simulatorModel != null,
        locale = NSLocale.currentLocale.localeIdentifier,
        appMemoryMb = footprintBytes()?.let { it / MB },
        deviceMemoryMb = NSProcessInfo.processInfo.physicalMemory.toLong() / MB,
        appleIntelligence = AppleAiStatus.describe(appleAiCode()),
    )
}

private const val MB = 1024L * 1024

/** The hardware's identifier, such as "iPhone17,2". */
@OptIn(ExperimentalForeignApi::class)
private fun machine(): String = memScoped {
    val name = alloc<utsname>()
    if (uname(name.ptr) == 0) name.machine.toKString() else "unknown"
}

/** The app's memory footprint, the figure iOS judges it by. */
@OptIn(ExperimentalForeignApi::class)
private fun footprintBytes(): Long? = memScoped {
    val vm = alloc<task_vm_info_data_t>()
    val count = alloc<mach_msg_type_number_tVar>()
    count.value = (sizeOf<task_vm_info_data_t>() / sizeOf<integer_tVar>()).toUInt()
    val result = task_info(mach_task_self_, TASK_VM_INFO.toUInt(), vm.ptr.reinterpret(), count.ptr)
    if (result == KERN_SUCCESS) vm.phys_footprint.toLong() else null
}

private fun format(date: NSDate, pattern: String): String {
    val formatter = NSDateFormatter()
    formatter.locale = NSLocale("en_US_POSIX")
    formatter.dateFormat = pattern
    return formatter.stringFromDate(date)
}
