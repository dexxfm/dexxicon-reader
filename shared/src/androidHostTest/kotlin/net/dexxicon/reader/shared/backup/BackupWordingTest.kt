package net.dexxicon.reader.shared.backup

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.data.backup.BackupLocation
import net.dexxicon.reader.core.datastore.BackupSettings
import net.dexxicon.reader.core.model.Server
import org.junit.Test

/** issue #628 — the Backup screens say what the mockups say, with Drive's folder hidden. */
class BackupWordingTest {
    private val now = 1_765_271_520_000L

    @Test
    fun `Google Drive is never described as a folder you can open`() {
        BackupLocation.entries.forEach { place ->
            listOf(true, false).forEach { ios ->
                assertThat(BackupWording.placeSubtitle(place, ios)).doesNotContain("My Drive")
            }
        }
        assertThat(BackupWording.placeSubtitle(BackupLocation.GOOGLE_DRIVE, ios = false)).contains("hidden app folder")
        assertThat(BackupWording.whereSaved(BackupSettings(location = "GOOGLE_DRIVE", account = "sam@example.org")))
            .isEqualTo("Signed in as sam@example.org. Saved in a hidden app folder in Google Drive.")
    }

    @Test
    fun `the Settings row says off, and where it would go on each platform`() {
        assertThat(BackupWording.settingsRow(BackupSettings(), ios = false, now = now))
            .isEqualTo("Off. Save your settings, reading progress and highlights to Google Drive, OneDrive or a WebDAV folder.")
        assertThat(BackupWording.settingsRow(BackupSettings(), ios = true, now = now)).contains("iCloud")
        assertThat(BackupWording.settingsRow(BackupSettings(location = "ONEDRIVE"), ios = false, now = now))
            .isEqualTo("OneDrive. Automatic backup: Daily. No backup yet.")
    }

    @Test
    fun `the last backup line has its size, the count, and a failure after it`() {
        val ok = BackupSettings(location = "ICLOUD", lastBackupAt = now, lastBackupBytes = 188_416, storedCount = 5, lastAttemptAt = now)
        assertThat(BackupWording.lastBackup(ok, now)).matches("Last backup: today at \\d\\d:\\d\\d \\(184 KB\\)\\. 5 backups stored\\.")
        val failed = ok.copy(lastAttemptAt = now + 1, lastError = "OneDrive needs you to sign in again.")
        assertThat(BackupWording.lastBackup(failed, now)).endsWith("The last attempt failed: OneDrive needs you to sign in again.")
        assertThat(BackupWording.lastBackup(BackupSettings(location = "ICLOUD"), now)).isEqualTo("No backup yet.")
    }

    @Test
    fun `the device word follows the device`() {
        assertThat(BackupWording.intro(ios = false, deviceName = "Pixel 9")).contains("on a new phone or")
        assertThat(BackupWording.intro(ios = true, deviceName = "iPad")).contains("on a new iPad or")
        assertThat(BackupWording.intro(ios = true, deviceName = "iPhone")).contains("on a new iPhone or")
    }

    @Test
    fun `a server to sign in to shows its address and user name`() {
        val server = Server(id = "s", displayName = "Kavita", baseUrl = "https://comics.example.org/", username = "reader")
        assertThat(serverLine(server)).isEqualTo("comics.example.org · reader")
    }
}
