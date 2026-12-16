package net.dexxicon.reader.core.data.backup

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.datastore.BackupSettings
import net.dexxicon.reader.core.datastore.BackupStore
import net.dexxicon.reader.core.network.NetworkStatus
import net.dexxicon.reader.core.serverapi.backup.CloudAccessDeniedException
import net.dexxicon.reader.core.serverapi.backup.CloudAuthException
import net.dexxicon.reader.core.serverapi.backup.CloudOAuthApi
import net.dexxicon.reader.core.serverapi.backup.CloudStorageFullException
import net.dexxicon.reader.core.serverapi.backup.CloudTokens
import net.dexxicon.reader.core.serverapi.backup.GoogleDriveApi
import net.dexxicon.reader.core.serverapi.backup.OneDriveApi
import org.junit.Test

/**
 * issue #756 — a change of place backs up there at once and leaves the earlier place alone;
 * problems that stop backups are kept (and said once) until a backup works again.
 */
class BackupPlaceChangeTest {
    private class Folder : BackupDestination {
        val files = linkedMapOf<String, ByteArray>()
        var failWith: Throwable? = null
        var deletes = 0

        override suspend fun list(): List<RemoteBackup> = files.map { (name, bytes) ->
            val (at, device) = BackupNames.parse(name)!!
            RemoteBackup(name, name, at, device, bytes.size.toLong())
        }.sortedByDescending { it.createdAt }

        override suspend fun upload(name: String, bytes: ByteArray) {
            failWith?.let { throw it }
            files[name] = bytes
        }

        override suspend fun download(backup: RemoteBackup) = files.getValue(backup.id)
        override suspend fun delete(backup: RemoteBackup) { deletes++; files.remove(backup.id) }
    }

    private class Platform(
        override val iCloud: BackupDestination,
        override val playServicesGoogle: AccessTokens? = null,
    ) : BackupPlatform {
        override val platformName = "android"
        override val deviceName = "Pixel"
        override fun schedule(settings: BackupSettings) = Unit
    }

    private class Local : BackupLocalData {
        override suspend fun read() = BackupFile()
        override suspend fun apply(plan: RestorePlan) = Unit
    }

    private class Slot : SecretSlot {
        var value: String? = null
        override suspend fun get() = value
        override suspend fun put(value: String?) { this.value = value }
    }

    private var clock = 1_765_800_000_000L
    private val http = HttpClient(MockEngine { respond("", HttpStatusCode.OK) })
    private val folders = mutableMapOf<String, Folder>()
    private fun folder(url: String) = folders.getOrPut(url) { Folder() }
    private val iCloud = Folder()
    private val googleSlot = Slot()
    private val store = BackupStore(File.createTempFile("backup756", ".preferences_pb").also { it.delete() }.absolutePath)

    private fun manager(platform: BackupPlatform) = BackupManager(
        store = store,
        local = Local(),
        platform = platform,
        appVersion = "2.4.0",
        googleRefresh = RefreshTokenSource(googleSlot, CloudOAuthApi(http), "https://t", { "g" }, null) { clock },
        oneDriveRefresh = RefreshTokenSource(Slot(), CloudOAuthApi(http), "https://t", { "m" }, "s") { clock },
        driveApi = GoogleDriveApi(http),
        oneDriveApi = OneDriveApi(http),
        now = { clock },
        webDav = { folder(it.webDavUrl!!) },
    )

    private val manager = manager(Platform(iCloud))

    private suspend fun backUp(): Result<Unit> {
        clock += 60_000
        return manager.backUpNow()
    }

    private suspend fun settings() = store.current()

    @Test
    fun `the first place picked makes no change to back up after`() = runTest {
        manager.useWebDav("https://nas.example.org/a/", "reader", null)
        assertThat(manager.placeChange.value).isNull()
        assertThat(manager.backUpAfterChange()).isNull()
        assertThat(folder("https://nas.example.org/a/").files).isEmpty()
    }

    @Test
    fun `a new place is backed up to at once and the earlier backups stay where they were`() = runTest {
        manager.useWebDav("https://nas.example.org/a/", "reader", null)
        backUp()
        backUp()
        val a = folder("https://nas.example.org/a/")
        val before = a.files.toMap()
        assertThat(before).hasSize(2)

        clock += 60_000
        manager.useICloud()
        assertThat(manager.placeChange.value).isEqualTo(PlaceChange(BackupLocation.WEBDAV, BackupLocation.ICLOUD, samePlace = false))
        val done = manager.backUpAfterChange()!!
        assertThat(done.result.isSuccess).isTrue()
        assertThat(done.change.to).isEqualTo(BackupLocation.ICLOUD)
        assertThat(iCloud.files).hasSize(1)
        // Untouched: the same two files, nothing deleted.
        assertThat(a.files).isEqualTo(before)
        assertThat(a.deletes).isEqualTo(0)
        // Taken once.
        assertThat(manager.placeChange.value).isNull()
        assertThat(manager.backUpAfterChange()).isNull()
        assertThat(settings().lastBackupAt).isEqualTo(clock)
        assertThat(settings().storedCount).isEqualTo(1)
    }

    @Test
    fun `a second WebDAV folder is a change too`() = runTest {
        manager.useWebDav("https://nas.example.org/a/", "reader", null)
        backUp()
        manager.useWebDav("https://nas.example.org/b/", "reader", null)
        assertThat(manager.placeChange.value).isEqualTo(PlaceChange(BackupLocation.WEBDAV, BackupLocation.WEBDAV, samePlace = false))
        manager.backUpAfterChange()
        assertThat(folder("https://nas.example.org/b/").files).hasSize(1)
        assertThat(folder("https://nas.example.org/a/").files).hasSize(1)
    }

    @Test
    fun `signing in again to the same place keeps its history and clears the problem`() = runTest {
        manager.useWebDav("https://nas.example.org/a/", "reader", null)
        backUp()
        val last = settings().lastBackupAt
        folder("https://nas.example.org/a/").failWith = CloudAuthException("sign in")
        backUp()
        assertThat(settings().problem).isEqualTo("SIGN_IN")

        manager.useWebDav("https://nas.example.org/a/", "reader", null)
        assertThat(settings().problem).isNull()
        assertThat(settings().lastBackupAt).isEqualTo(last)
        assertThat(manager.placeChange.value!!.samePlace).isTrue()
        folder("https://nas.example.org/a/").failWith = null
        assertThat(manager.backUpAfterChange()!!.result.isSuccess).isTrue()
    }

    @Test
    fun `a failed backup after a change is reported and its problem kept`() = runTest {
        manager.useWebDav("https://nas.example.org/a/", "reader", null)
        backUp()
        folder("https://nas.example.org/b/").failWith = CloudStorageFullException("full")
        manager.useWebDav("https://nas.example.org/b/", "reader", null)
        val done = manager.backUpAfterChange()!!
        assertThat(done.result.exceptionOrNull()).isInstanceOf(CloudStorageFullException::class.java)
        assertThat(settings().problem).isEqualTo("STORAGE_FULL")
    }

    @Test
    fun `a stop is noted once, kept through repeats and plain failures, and cleared by a backup`() = runTest {
        manager.useWebDav("https://nas.example.org/a/", "reader", null)
        val a = folder("https://nas.example.org/a/")
        a.failWith = CloudAuthException("sign in")
        backUp()
        val since = clock
        assertThat(settings().problem).isEqualTo("SIGN_IN")
        assertThat(settings().problemSince).isEqualTo(since)
        assertThat(settings().problemNoticed).isNull()

        manager.markProblemNoticed()
        assertThat(settings().problemNoticed).isEqualTo(since)

        // The same stop again (the next automatic backup): not a new stop, so not said again.
        backUp()
        assertThat(settings().problemSince).isEqualTo(since)
        assertThat(settings().problemNoticed).isEqualTo(since)

        // No connection: the stop is still there.
        a.failWith = IOException("offline")
        backUp()
        assertThat(settings().problem).isEqualTo("SIGN_IN")
        assertThat(settings().problemSince).isEqualTo(since)

        // Fixed: all of it goes.
        a.failWith = null
        backUp()
        assertThat(settings().problem).isNull()
        assertThat(settings().problemSince).isNull()
        assertThat(settings().problemNoticed).isNull()

        // A later stop is a new one, not yet said.
        a.failWith = CloudAuthException("sign in")
        backUp()
        assertThat(settings().problemSince).isEqualTo(clock)
        assertThat(settings().problemNoticed).isNull()
    }

    @Test
    fun `a different problem is a new stop`() = runTest {
        manager.useWebDav("https://nas.example.org/a/", "reader", null)
        val a = folder("https://nas.example.org/a/")
        a.failWith = CloudStorageFullException("full")
        backUp()
        manager.markProblemNoticed()
        a.failWith = CloudAccessDeniedException("no access")
        backUp()
        assertThat(settings().problem).isEqualTo("NO_ACCESS")
        assertThat(settings().problemSince).isEqualTo(clock)
        assertThat(settings().problemNoticed).isNull()
    }

    @Test
    fun `stopping backups forgets the problem`() = runTest {
        manager.useWebDav("https://nas.example.org/a/", "reader", null)
        folder("https://nas.example.org/a/").failWith = CloudAuthException("sign in")
        backUp()
        manager.disconnect()
        assertThat(settings().problem).isNull()
    }

    @Test
    fun `automatic backups don't retry what only the user can fix`() = runTest {
        manager.useWebDav("https://nas.example.org/a/", "reader", null)
        val a = folder("https://nas.example.org/a/")
        a.failWith = CloudStorageFullException("full")
        assertThat(manager.runScheduled(NetworkStatus.UNMETERED)).isTrue()
        a.failWith = IOException("offline")
        clock += 2 * 24 * 3600_000L
        assertThat(manager.runScheduled(NetworkStatus.UNMETERED)).isFalse()
    }

    @Test
    fun `Google without the Drive box ticked keeps nothing and leaves the place as it was`() = runTest {
        manager.useWebDav("https://nas.example.org/a/", "reader", null)
        val tokens = CloudTokens("ACCESS", "REFRESH", 3600, scope = "openid https://www.googleapis.com/auth/userinfo.email")
        val e = runCatching { manager.connectGoogle(tokens) }.exceptionOrNull()
        assertThat(e).isInstanceOf(CloudAccessDeniedException::class.java)
        assertThat(googleSlot.value).isNull()
        assertThat(settings().location).isEqualTo("WEBDAV")
        assertThat(manager.placeChange.value).isNull()
    }

    @Test
    fun `Play services without the Drive scope leaves the place as it was`() = runTest {
        manager.useWebDav("https://nas.example.org/a/", "reader", null)
        val android = manager(Platform(iCloud, AccessTokens { throw CloudAccessDeniedException("no access") }))
        val e = runCatching { android.connectGoogleWithPlayServices() }.exceptionOrNull()
        assertThat(e).isInstanceOf(CloudAccessDeniedException::class.java)
        assertThat(settings().location).isEqualTo("WEBDAV")
        assertThat(android.placeChange.value).isNull()
    }

    @Test
    fun `problems are told apart from passing errors`() = runTest {
        assertThat(BackupProblem.of(CloudAuthException("x"))).isEqualTo(BackupProblem.SIGN_IN)
        assertThat(BackupProblem.of(CloudAccessDeniedException("x"))).isEqualTo(BackupProblem.NO_ACCESS)
        assertThat(BackupProblem.of(CloudStorageFullException("x"))).isEqualTo(BackupProblem.STORAGE_FULL)
        assertThat(BackupProblem.of(ICloudOffException("x"))).isEqualTo(BackupProblem.ICLOUD_OFF)
        assertThat(BackupProblem.of(IOException("x"))).isNull()
        assertThat(BackupProblem.SIGN_IN.stopsBackups).isTrue()
        assertThat(BackupProblem.NO_ACCESS.stopsBackups).isTrue()
        assertThat(BackupProblem.STORAGE_FULL.stopsBackups).isFalse()
        assertThat(BackupProblem.ICLOUD_OFF.stopsBackups).isFalse()
    }

    @Test
    fun `a WebDAV folder answering 401 needs a sign-in, and 507 is full`() = runTest {
        fun dav(status: HttpStatusCode) = HttpClient(MockEngine { respond("", status) }) { expectSuccess = true }
        val unauthorized = runCatching { dav(HttpStatusCode.Unauthorized).get("https://nas.example.org/a/") }.exceptionOrNull()!!
        val full = runCatching { dav(HttpStatusCode.InsufficientStorage).get("https://nas.example.org/a/") }.exceptionOrNull()!!
        val other = runCatching { dav(HttpStatusCode.InternalServerError).get("https://nas.example.org/a/") }.exceptionOrNull()!!
        assertThat(BackupProblem.of(unauthorized)).isEqualTo(BackupProblem.SIGN_IN)
        assertThat(BackupProblem.of(full)).isEqualTo(BackupProblem.STORAGE_FULL)
        assertThat(BackupProblem.of(other)).isNull()
    }
}
