package net.dexxicon.reader.core.data.backup

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.data.profile.Profile
import net.dexxicon.reader.core.datastore.BackupSettings
import net.dexxicon.reader.core.datastore.BackupStore
import net.dexxicon.reader.core.network.NetworkStatus
import net.dexxicon.reader.core.serverapi.backup.CloudOAuthApi
import net.dexxicon.reader.core.serverapi.backup.CloudTokens
import net.dexxicon.reader.core.serverapi.backup.GoogleDriveApi
import net.dexxicon.reader.core.serverapi.backup.OneDriveApi
import org.junit.Test

/** issue #628 — backing up and restoring through a fake place, and what never goes in. */
class BackupManagerTest {
    /** A backup place kept in memory: the provider fake. */
    private class FakeDestination : BackupDestination {
        val files = linkedMapOf<String, ByteArray>()
        var uploads = 0

        override suspend fun list(): List<RemoteBackup> =
            files.map { (name, bytes) ->
                val (at, device) = BackupNames.parse(name)!!
                RemoteBackup(name, name, at, device, bytes.size.toLong())
            }.sortedByDescending { it.createdAt }

        override suspend fun upload(name: String, bytes: ByteArray) {
            uploads++
            files[name] = bytes
        }

        override suspend fun download(backup: RemoteBackup) = files.getValue(backup.id)
        override suspend fun delete(backup: RemoteBackup) { files.remove(backup.id) }
    }

    private class FakeLocal(var data: BackupFile) : BackupLocalData {
        var applied: RestorePlan? = null
        override suspend fun read() = data
        override suspend fun apply(plan: RestorePlan) {
            applied = plan
            val removed = plan.serverIdsToRemove.toSet()
            val saved = plan.serversToSave.associateBy { it.id }
            data = data.copy(
                servers = data.servers.filter { it.id !in removed && it.id !in saved } + plan.serversToSave,
                progress = (if (plan.clearProgress) emptyList() else data.progress.filter { p -> plan.progressToSave.none { it.key == p.key } }) +
                    plan.progressToSave,
                highlights = (if (plan.clearAnnotations) emptyList() else data.highlights) + plan.highlightsToSave,
            )
        }
    }

    private class FakePlatform(
        override val iCloud: BackupDestination,
        override val iCloudSetUp: Boolean = true,
    ) : BackupPlatform {
        override val platformName = "ios"
        override val deviceName = "iPad"
        override val playServicesGoogle: AccessTokens? = null
        val scheduled = mutableListOf<BackupSettings>()
        override fun schedule(settings: BackupSettings) { scheduled += settings }
    }

    private class MemorySlot : SecretSlot {
        var value: String? = null
        override suspend fun get() = value
        override suspend fun put(value: String?) { this.value = value }
    }

    private val tokenJson = """{"access_token":"ACCESS-abc","refresh_token":"REFRESH-xyz","expires_in":3600}"""
    private val http = HttpClient(MockEngine { respond(tokenJson, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }

    private var clock = 1_765_271_520_000L
    private val destination = FakeDestination()
    private val platform = FakePlatform(destination)
    private val oneDriveSlot = MemorySlot()
    private val store = BackupStore(File.createTempFile("backup", ".preferences_pb").also { it.delete() }.absolutePath)

    private val secretUrlLocal = BackupFile(
        servers = listOf(
            BackupServer("s1", "Grimmory", "https://reader:hunter2@books.example.org", "GRIMMORY", "NATIVE", username = "reader"),
        ),
        progress = listOf(
            BackupProgress(
                "s1", "b1", percent = 0.3, updatedAt = 1,
                coverUrl = "https://books.example.org/cover/1?apiKey=SECRET-KEY&size=big",
                digestUrl = "https://books.example.org/file?token=SECRET-TOKEN",
            ),
        ),
    )
    private val local = FakeLocal(secretUrlLocal)

    private fun manager(platform: BackupPlatform = this.platform, profile: Profile? = null): BackupManager {
        val oauth = CloudOAuthApi(http)
        return BackupManager(
            store = store,
            local = local,
            platform = platform,
            appVersion = "2.2.0",
            googleRefresh = RefreshTokenSource(MemorySlot(), oauth, "https://t", { "g" }, null) { clock },
            oneDriveRefresh = RefreshTokenSource(oneDriveSlot, oauth, "https://t", { "m" }, "s") { clock },
            driveApi = GoogleDriveApi(http),
            oneDriveApi = OneDriveApi(http),
            now = { clock },
            profile = { profile },
        )
    }

    @Test
    fun `issue 696 - iCloud is listed but not set up while the build can't use it`() = runTest {
        val m = manager(FakePlatform(destination, iCloudSetUp = false))
        assertThat(m.locations).contains(BackupLocation.ICLOUD)
        assertThat(m.isSetUp(BackupLocation.ICLOUD)).isFalse()
        assertThat(manager().isSetUp(BackupLocation.ICLOUD)).isTrue()
    }

    @Test
    fun `backing up writes one file to the place and notes it`() = runTest {
        val m = manager()
        m.useICloud()
        assertThat(m.backUpNow().isSuccess).isTrue()
        assertThat(destination.files.keys.single()).isEqualTo("dexxicon-backup-$clock-iPad.json")
        val file = BackupCodec.decode(destination.files.values.single())
        assertThat(file.device).isEqualTo("iPad")
        assertThat(file.platform).isEqualTo("ios")
        assertThat(file.app).isEqualTo("2.2.0")
        val s = store.settings.first()
        assertThat(s.lastBackupAt).isEqualTo(clock)
        assertThat(s.storedCount).isEqualTo(1)
        assertThat(s.lastError).isNull()
    }

    @Test
    fun `once a place is picked, automatic backups are daily on Wi-Fi and scheduled`() = runTest {
        val m = manager()
        m.useICloud()
        val s = store.settings.first()
        assertThat(s.frequency).isEqualTo("DAILY")
        assertThat(s.wifiOnly).isTrue()
        assertThat(s.keep).isEqualTo(3)
        assertThat(platform.scheduled.last().location).isEqualTo("ICLOUD")
    }

    @Test
    fun `only the number kept stays, oldest going first`() = runTest {
        val m = manager()
        m.useICloud()
        repeat(5) {
            clock += 24L * 60 * 60 * 1000
            m.backUpNow()
        }
        assertThat(destination.files).hasSize(3)
        m.setKeep(0)
        repeat(2) {
            clock += 1000
            m.backUpNow()
        }
        assertThat(destination.files).hasSize(5)
    }

    @Test
    fun `issue 937 - a profile only thins out its own backups`() = runTest {
        val first = manager(profile = Profile("", "My profile"))
        first.useICloud()
        first.backUpNow()
        val theirs = destination.files.keys.toSet()
        val kids = manager(profile = Profile("1a2b3c4d", "Kids"))
        repeat(5) {
            clock += 24L * 60 * 60 * 1000
            kids.backUpNow()
        }
        assertThat(destination.files.keys).containsAtLeastElementsIn(theirs)
        assertThat(destination.files).hasSize(1 + 3)
    }

    @Test
    fun `nothing secret goes into a backup`() = runTest {
        val m = manager()
        // A OneDrive sign-in leaves tokens on the device; none of them may reach a backup.
        m.connectOneDrive(CloudTokens("ACCESS-abc", "REFRESH-xyz", 3600))
        assertThat(oneDriveSlot.value).isEqualTo("REFRESH-xyz")
        val text = BackupCodec.encode(m.makeBackup()).decodeToString()
        listOf("hunter2", "SECRET-KEY", "SECRET-TOKEN", "ACCESS-abc", "REFRESH-xyz").forEach {
            assertThat(text).doesNotContain(it)
        }
        // What isn't secret stays.
        assertThat(text).contains("books.example.org")
        assertThat(text).contains("size=big")
        assertThat(text).contains("\"username\":\"reader\"")
    }

    @Test
    fun `restoring merges by default and asks for sign-ins`() = runTest {
        val m = manager()
        m.useICloud()
        val backup = BackupFile(
            createdAt = clock,
            servers = listOf(BackupServer("s2", "Kavita", "https://comics.example.org", "KAVITA", "NATIVE", username = "reader")),
            progress = listOf(BackupProgress("s1", "b1", percent = 0.9, updatedAt = 2)),
        )
        destination.files[BackupNames.fileName(clock, "Pixel 9")] = BackupCodec.encode(backup)
        val listed = m.list().getOrThrow().single()
        assertThat(listed.device).isEqualTo("Pixel 9")
        val summary = m.restore(listed, RestoreMode.MERGE).getOrThrow()
        assertThat(summary.needSignIn).isEqualTo(1)
        assertThat(local.data.servers.map { it.id }).containsExactly("s1", "s2")
        assertThat(local.data.progress.single().percent).isEqualTo(0.9)
        assertThat(store.settings.first().restoreNotice).startsWith("Your data was restored from today's backup.")
    }

    @Test
    fun `a server signed in again leaves the list, and the notice goes with the last one`() = runTest {
        // issue #776 — RobinD42 and the owner: Sign in stayed after signing in, until Done.
        val m = manager()
        m.useICloud()
        val backup = BackupFile(
            createdAt = clock,
            servers = listOf(
                BackupServer("s2", "Kavita", "https://comics.example.org", "KAVITA", "NATIVE", username = "reader"),
                BackupServer("s3", "Home Library", "https://books.example.org", "BOOKORBIT", "OIDC"),
                BackupServer("s4", "Project Gutenberg", "https://www.gutenberg.org", "GENERIC", "BASIC"),
            ),
        )
        destination.files[BackupNames.fileName(clock, "Pixel 9")] = BackupCodec.encode(backup)
        val summary = m.restore(m.list().getOrThrow().single(), RestoreMode.MERGE).getOrThrow()
        // A catalog with no account needs no sign-in.
        assertThat(summary.needSignIn).isEqualTo(2)
        assertThat(store.settings.first().restoreSignIn).containsExactly("s2", "s3")

        m.signedIn("s2")
        assertThat(store.settings.first().restoreSignIn).containsExactly("s3")
        assertThat(store.settings.first().restoreNotice).isNotNull()
        m.signedIn("s9")
        assertThat(store.settings.first().restoreSignIn).containsExactly("s3")
        m.signedIn("s3")
        assertThat(store.settings.first().restoreSignIn).isEmpty()
        assertThat(store.settings.first().restoreNotice).isNull()
    }

    @Test
    fun `an automatic backup waits for Wi-Fi and runs only when due`() = runTest {
        val m = manager()
        m.useICloud()
        assertThat(m.runScheduled(NetworkStatus.AVAILABLE)).isTrue()
        assertThat(destination.uploads).isEqualTo(0)
        assertThat(m.runScheduled(NetworkStatus.UNMETERED)).isTrue()
        assertThat(destination.uploads).isEqualTo(1)
        // Not due again until tomorrow.
        clock += 60_000
        m.runScheduled(NetworkStatus.UNMETERED)
        assertThat(destination.uploads).isEqualTo(1)
        m.setWifiOnly(false)
        clock += 24L * 60 * 60 * 1000
        m.runScheduled(NetworkStatus.AVAILABLE)
        assertThat(destination.uploads).isEqualTo(2)
    }

    @Test
    fun `a part switched off stays out of the backup`() = runTest {
        val m = manager()
        m.setIncluded(BackupPart.READING, false)
        val file = m.makeBackup()
        assertThat(file.progress).isEmpty()
        assertThat(file.servers).hasSize(1)
        assertThat(file.parts).doesNotContain(BackupPart.READING.name)
    }

    @Test
    fun `with no place picked, backing up says so`() = runTest {
        val result = manager().backUpNow()
        assertThat(result.exceptionOrNull()).isInstanceOf(BackupNotReadyException::class.java)
        assertThat(store.settings.first().lastError).isEqualTo("Pick where to back up first.")
    }
}
