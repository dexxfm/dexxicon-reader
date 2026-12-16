package net.dexxicon.reader.shared.backup

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import net.dexxicon.reader.core.common.currentTimeMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.dexxicon.reader.shared.appContainer
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import net.dexxicon.reader.core.data.backup.AccessTokens
import net.dexxicon.reader.core.data.backup.BackupDestination
import net.dexxicon.reader.core.data.backup.BackupFrequency
import net.dexxicon.reader.core.data.backup.BackupNames
import net.dexxicon.reader.core.data.backup.BackupNotReadyException
import net.dexxicon.reader.core.data.backup.BackupPlatform
import net.dexxicon.reader.core.data.backup.ICloudOffException
import net.dexxicon.reader.core.serverapi.backup.CloudStorageFullException
import net.dexxicon.reader.core.serverapi.backup.ICloudBackup
import net.dexxicon.reader.core.data.backup.RemoteBackup
import net.dexxicon.reader.core.datastore.BackupSettings
import net.dexxicon.reader.core.network.ConnectivityMonitor
import net.dexxicon.reader.core.network.NetworkStatus
import platform.BackgroundTasks.BGProcessingTask
import platform.BackgroundTasks.BGProcessingTaskRequest
import platform.BackgroundTasks.BGTaskScheduler
import platform.Foundation.NSData
import platform.Foundation.NSDataWritingAtomic
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSURLUbiquitousItemUploadingErrorKey
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.writeToURL
import platform.UIKit.UIDevice
import platform.posix.memcpy

/** issue #628 — iOS's part of backups: iCloud Drive, and a background task for the schedule. */
class IosBackupPlatform : BackupPlatform {
    override val platformName = "ios"
    override val deviceName: String = UIDevice.currentDevice.model
    override val playServicesGoogle: AccessTokens? = null
    override val iCloud: BackupDestination = ICloudDestination()

    // issue #696 — off until the App Store profile includes iCloud; then restore the iCloud
    // entitlements in Dexxicon.entitlements and turn on ICloudBackup.ENABLED (issue #756).
    override val iCloudSetUp: Boolean = ICloudBackup.ENABLED

    override fun schedule(settings: BackupSettings) = BackupTask.schedule(settings)
}

/**
 * iCloud Drive › Dexxicon Reader: the app's own iCloud container (`iCloud.net.dexxicon.reader`),
 * whose Documents folder shows in the Files app and iCloud Drive under the app's name (see
 * `NSUbiquitousContainers` in Info.plist). No sign-in: it's the iCloud account on the device.
 *
 * A file iCloud hasn't kept on this device shows as `.name.icloud`; it's listed under its real
 * name and downloaded before it's read.
 */
@OptIn(ExperimentalForeignApi::class)
class ICloudDestination(private val containerId: String = CONTAINER_ID) : BackupDestination {
    private val files get() = NSFileManager.defaultManager

    private fun folder(): NSURL {
        // issue #756 — no iCloud account, or iCloud Drive off: the "iCloud Drive is off" card.
        if (files.ubiquityIdentityToken == null) throw ICloudOffException(ICLOUD_OFF)
        val base = files.URLForUbiquityContainerIdentifier(containerId) ?: throw ICloudOffException(ICLOUD_OFF)
        val docs = base.URLByAppendingPathComponent("Documents") ?: base
        files.createDirectoryAtURL(docs, withIntermediateDirectories = true, attributes = null, error = null)
        return docs
    }

    private fun realName(name: String): String =
        if (name.startsWith(".") && name.endsWith(".icloud")) name.drop(1).removeSuffix(".icloud") else name

    override suspend fun list(): List<RemoteBackup> = withContext(Dispatchers.Default) {
        val dir = folder()
        val names = files.contentsOfDirectoryAtPath(dir.path ?: "", error = null).orEmpty().filterIsInstance<String>()
        names.mapNotNull { raw ->
            val name = realName(raw)
            val (at, device) = BackupNames.parse(name) ?: return@mapNotNull null
            val size = if (name == raw) {
                (files.attributesOfItemAtPath("${dir.path}/$name", error = null)?.get("NSFileSize") as? NSNumber)?.longLongValue
            } else {
                null
            }
            RemoteBackup(name, name, at, device, size)
        }.distinctBy { it.name }.sortedByDescending { it.createdAt }
    }

    @OptIn(BetaInteropApi::class)
    override suspend fun upload(name: String, bytes: ByteArray) = withContext(Dispatchers.Default) {
        val dir = folder()
        // issue #756 — an earlier backup that iCloud couldn't upload for want of space means the
        // account is full: say so rather than pile up copies that never leave this device.
        if (overQuota(dir)) throw CloudStorageFullException(ICLOUD_FULL)
        val url = dir.URLByAppendingPathComponent(name) ?: throw BackupNotReadyException("iCloud Drive couldn't be written to.")
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        val code = memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            if (data.writeToURL(url, options = NSDataWritingAtomic, error = error.ptr)) null else (error.value?.code ?: -1L)
        }
        when (code) {
            null -> Unit
            // NSFileWriteOutOfSpaceError: this device has no room for the file.
            FILE_WRITE_OUT_OF_SPACE -> throw CloudStorageFullException("This device is full, so the backup wasn't saved.")
            else -> throw BackupNotReadyException("iCloud Drive couldn't save the backup.")
        }
    }

    /** Whether any backup here is waiting with NSUbiquitousFileNotUploadedDueToQuotaError. */
    private fun overQuota(dir: NSURL): Boolean {
        val names = files.contentsOfDirectoryAtPath(dir.path ?: "", error = null).orEmpty().filterIsInstance<String>()
        return names.filter { BackupNames.parse(it) != null }.any { name ->
            val url = dir.URLByAppendingPathComponent(name) ?: return@any false
            val values = url.resourceValuesForKeys(listOf(NSURLUbiquitousItemUploadingErrorKey), error = null)
            (values?.get(NSURLUbiquitousItemUploadingErrorKey) as? NSError)?.code == NOT_UPLOADED_DUE_TO_QUOTA
        }
    }

    override suspend fun download(backup: RemoteBackup): ByteArray = withContext(Dispatchers.Default) {
        val dir = folder()
        val url = dir.URLByAppendingPathComponent(backup.name) ?: throw BackupNotReadyException("That backup isn't in iCloud Drive.")
        if (!files.fileExistsAtPath(url.path ?: "")) {
            files.startDownloadingUbiquitousItemAtURL(url, error = null)
            withTimeoutOrNull(DOWNLOAD_WAIT_MS) {
                while (!files.fileExistsAtPath(url.path ?: "")) delay(500)
            } ?: throw BackupNotReadyException("iCloud is still downloading that backup. Try again in a moment.")
        }
        val data = NSData.dataWithContentsOfURL(url) ?: throw BackupNotReadyException("That backup couldn't be read from iCloud Drive.")
        data.toByteArray()
    }

    override suspend fun delete(backup: RemoteBackup) = withContext(Dispatchers.Default) {
        val dir = folder()
        val real = dir.URLByAppendingPathComponent(backup.name)
        val placeholder = dir.URLByAppendingPathComponent(".${backup.name}.icloud")
        if (real != null && files.fileExistsAtPath(real.path ?: "")) {
            files.removeItemAtURL(real, error = null)
        } else if (placeholder != null) {
            files.removeItemAtURL(placeholder, error = null)
        }
        Unit
    }

    companion object {
        const val CONTAINER_ID = "iCloud.net.dexxicon.reader"
        private const val ICLOUD_OFF = "iCloud Drive is off on this device."
        private const val ICLOUD_FULL = "Your iCloud storage is full, so the backup wasn't saved."
        private const val FILE_WRITE_OUT_OF_SPACE = 640L
        private const val NOT_UPLOADED_DUE_TO_QUOTA = 4354L
        private const val DOWNLOAD_WAIT_MS = 30_000L
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val result = ByteArray(size)
    if (size > 0) result.usePinned { pinned -> memcpy(pinned.addressOf(0), bytes, length) }
    return result
}

/**
 * The automatic backup on iOS: a background processing task (BGProcessingTask) that iOS runs
 * when it suits it, with a network connection. Its identifier is listed in Info.plist
 * (`BGTaskSchedulerPermittedIdentifiers`) and registered at launch from `AppDelegate`
 * ([registerBackupTask]); each run asks for the next one, and checks the schedule and Wi-Fi
 * rule itself, since iOS only promises "not before".
 */
object BackupTask {
    const val IDENTIFIER = "net.dexxicon.reader.backup"

    @OptIn(ExperimentalForeignApi::class)
    fun schedule(settings: BackupSettings) {
        val every = BackupFrequency.of(settings.frequency).millis
        val scheduler = BGTaskScheduler.sharedScheduler
        if (settings.location == null || every == null) {
            scheduler.cancelTaskRequestWithIdentifier(IDENTIFIER)
            return
        }
        val last = settings.lastBackupAt
        val nowMs = currentTimeMillis()
        val waitSeconds = if (last == null) 15.0 * 60 else ((last + every - nowMs) / 1000.0).coerceAtLeast(15.0 * 60)
        val request = BGProcessingTaskRequest(IDENTIFIER).apply {
            requiresNetworkConnectivity = true
            requiresExternalPower = false
            earliestBeginDate = NSDate.dateWithTimeIntervalSinceNow(waitSeconds)
        }
        scheduler.submitTaskRequest(request, error = null)
    }
}

/** Called from AppDelegate's didFinishLaunching: iOS wants it registered before launch ends. */
fun registerBackupTask() {
    BGTaskScheduler.sharedScheduler.registerForTaskWithIdentifier(BackupTask.IDENTIFIER, usingQueue = null) { task ->
        val processing = task as? BGProcessingTask ?: return@registerForTaskWithIdentifier
        val job = CoroutineScope(Dispatchers.Default).launch {
            val done = runCatching {
                val manager = appContainer.backupManager ?: return@runCatching true
                val status = withTimeoutOrNull(5_000) { ConnectivityMonitor().status.first() } ?: NetworkStatus.AVAILABLE
                val result = manager.runScheduled(status)
                manager.ensureScheduled()
                result
            }.getOrDefault(false)
            processing.setTaskCompletedWithSuccess(done)
        }
        processing.expirationHandler = { job.cancel() }
    }
}
