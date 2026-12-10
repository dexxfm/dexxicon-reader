package net.dexxicon.reader.shared.backup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import net.dexxicon.reader.core.datastore.BackupSettings

/** issue #669 — the Wi-Fi option's size note comes from the last backup, not a fixed figure. */
class BackupSizeNoteTest {

    @Test
    fun theNoteUsesTheLastBackupsSize() {
        assertEquals("Each backup is about 7 KB.", BackupWording.sizeNote(BackupSettings(lastBackupBytes = 7_200)))
        assertEquals("Each backup is about 184 KB.", BackupWording.sizeNote(BackupSettings(lastBackupBytes = 188_400)))
    }

    @Test
    fun thereIsNoNoteBeforeTheFirstBackup() {
        assertNull(BackupWording.sizeNote(BackupSettings()))
    }
}
