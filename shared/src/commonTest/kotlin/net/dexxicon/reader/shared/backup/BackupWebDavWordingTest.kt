package net.dexxicon.reader.shared.backup

import kotlin.test.Test
import kotlin.test.assertEquals
import net.dexxicon.reader.core.datastore.BackupSettings

/** issue #660 — the wording for backups on a WebDAV server already added for books. */
class BackupWebDavWordingTest {

    @Test
    fun aServerChoiceSaysWhereBackupsGo() {
        assertEquals(
            "Uses this server's sign-in. Saved in https://nas.example.org/dav/Dexxicon Reader backups.",
            BackupWording.serverFolderNote("https://nas.example.org/dav"),
        )
    }

    @Test
    fun theFolderAddressIsShownAsPeopleReadIt() {
        val settings = BackupSettings(
            location = "WEBDAV",
            account = "reader",
            webDavUrl = "https://nas.example.org/dav/Dexxicon%20Reader%20backups/",
            webDavServerId = "w1",
        )
        assertEquals(
            "Signed in as reader. Saved in https://nas.example.org/dav/Dexxicon Reader backups/",
            BackupWording.whereSaved(settings),
        )
    }

    @Test
    fun anAddressThatIsntEncodedIsShownAsTyped() {
        val settings = BackupSettings(location = "WEBDAV", webDavUrl = "https://cloud.example.org/100%/")
        assertEquals("Saved in https://cloud.example.org/100%/", BackupWording.whereSaved(settings))
    }
}
