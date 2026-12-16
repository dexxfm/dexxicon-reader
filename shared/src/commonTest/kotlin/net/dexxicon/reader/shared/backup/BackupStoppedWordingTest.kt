package net.dexxicon.reader.shared.backup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import net.dexxicon.reader.core.data.backup.BackupLocation
import net.dexxicon.reader.core.data.backup.BackupProblem
import net.dexxicon.reader.core.data.backup.BackupText
import net.dexxicon.reader.core.data.backup.PlaceChange
import net.dexxicon.reader.core.datastore.BackupSettings

/** issue #756 — the words for a change of place, and for backups that have stopped (Back756 mockup). */
class BackupStoppedWordingTest {
    private val zone = TimeZone.currentSystemDefault()
    private fun at(month: Int, day: Int, hour: Int = 9) =
        LocalDateTime(2026, month, day, hour, 12).toInstant(zone).toEpochMilliseconds()

    private val now = at(12, 15)
    private val stopped = BackupSettings(
        location = "GOOGLE_DRIVE",
        account = "reader@example.org",
        lastBackupAt = at(12, 2),
        lastBackupBytes = 184 * 1024,
        storedCount = 5,
        lastAttemptAt = at(12, 14),
        lastError = "Google Drive needs you to sign in again.",
        problem = "SIGN_IN",
        problemSince = at(12, 14),
    )

    @Test
    fun aChangeOfPlaceNamesBoth() {
        assertEquals(
            "Backed up to Google Drive. Earlier backups stay in the WebDAV folder.",
            BackupWording.placeChanged(PlaceChange(BackupLocation.WEBDAV, BackupLocation.GOOGLE_DRIVE, samePlace = false)),
        )
        assertEquals(
            "Backed up to the WebDAV folder. Earlier backups stay in OneDrive.",
            BackupWording.placeChanged(PlaceChange(BackupLocation.ONEDRIVE, BackupLocation.WEBDAV, samePlace = false)),
        )
        assertEquals(
            "Backed up to the new WebDAV folder. Earlier backups stay in the old one.",
            BackupWording.placeChanged(PlaceChange(BackupLocation.WEBDAV, BackupLocation.WEBDAV, samePlace = false)),
        )
        assertEquals(
            "Backup saved.",
            BackupWording.placeChanged(PlaceChange(BackupLocation.GOOGLE_DRIVE, BackupLocation.GOOGLE_DRIVE, samePlace = true)),
        )
    }

    @Test
    fun theStoppedBannerSaysWhoAndWhen() {
        val card = BackupWording.card(stopped, now, "Pixel")!!
        assertTrue(card.warning)
        assertTrue(card.signsIn)
        assertEquals("Backups have stopped", card.title)
        assertEquals("Google Drive needs you to sign in again. The last backup was on 2 December.", card.body)
        assertEquals("Sign in again", card.action)
        // The failed attempt isn't repeated under it.
        assertEquals("Last backup: 2 Dec at 09:12 (184 KB). 5 backups stored.", BackupWording.lastBackup(stopped, now))
    }

    @Test
    fun aStopBeforeAnyBackupLeavesTheDateOut() {
        val card = BackupWording.card(stopped.copy(location = "WEBDAV", lastBackupAt = null), now, "Pixel")!!
        assertEquals("The WebDAV folder needs you to sign in again.", card.body)
    }

    @Test
    fun theOtherCards() {
        val noAccess = BackupWording.card(stopped.copy(problem = "NO_ACCESS"), now, "Pixel")!!
        assertEquals("You signed in, but didn't allow access", noAccess.title)
        assertEquals(
            "Google Drive wasn't allowed, so nothing can be saved there. Sign in again and tick the box for Google Drive.",
            noAccess.body,
        )
        assertTrue(noAccess.signsIn)
        assertFalse(noAccess.warning)

        val full = BackupWording.card(stopped.copy(location = "ONEDRIVE", problem = "STORAGE_FULL"), now, "Pixel")!!
        assertEquals("The storage is full", full.title)
        assertEquals("Your OneDrive is full, so the backup wasn't saved. Free some space, then try again.", full.body)
        assertEquals("Try again", full.action)
        assertFalse(full.signsIn)
        assertEquals(
            "The WebDAV server is full, so the backup wasn't saved. Free some space, then try again.",
            BackupWording.card(stopped.copy(location = "WEBDAV", problem = "STORAGE_FULL"), now, "Pixel")!!.body,
        )

        val iCloud = BackupWording.card(stopped.copy(location = "ICLOUD", problem = "ICLOUD_OFF"), now, "iPhone")!!
        assertEquals("iCloud Drive is off on this iPhone", iCloud.title)
        assertEquals("Turn on iCloud Drive in the iPhone's Settings, under your name, then try again.", iCloud.body)
        assertEquals("Try again", iCloud.action)
        assertEquals("iCloud Drive is off on this iPad", BackupWording.card(stopped.copy(location = "ICLOUD", problem = "ICLOUD_OFF"), now, "iPad")!!.title)
    }

    @Test
    fun noProblemNoCard() {
        assertNull(BackupWording.card(stopped.copy(problem = null), now, "Pixel"))
        assertNull(BackupWording.card(stopped.copy(location = null), now, "Pixel"))
    }

    @Test
    fun theSettingsRowSaysItUntilFixed() {
        assertEquals(
            "Backups have stopped. Google Drive needs you to sign in again.",
            BackupWording.settingsRow(stopped, ios = false, now = now),
        )
        assertEquals(
            "Backups have stopped. Google Drive needs you to sign in again.",
            BackupWording.settingsRow(stopped.copy(problemNoticed = stopped.problemSince), ios = false, now = now),
        )
        assertEquals(
            "Backups have stopped. Your OneDrive is full.",
            BackupWording.settingsRow(stopped.copy(location = "ONEDRIVE", problem = "STORAGE_FULL"), ios = true, now = now),
        )
        assertEquals(
            "Google Drive. Automatic backup: Daily. Last backup: 2 Dec at 09:12.",
            BackupWording.settingsRow(stopped.copy(problem = null), ios = false, now = now),
        )
    }

    @Test
    fun theMainScreenNoticeIsOncePerStop() {
        assertEquals("Backups have stopped. Google Drive needs you to sign in again.", BackupWording.startupNotice(stopped))
        assertNull(BackupWording.startupNotice(stopped.copy(problemNoticed = stopped.problemSince)))
        // A new stop after one that was shown.
        assertEquals(
            "Backups have stopped. Google Drive needs you to sign in again.",
            BackupWording.startupNotice(stopped.copy(problemNoticed = at(12, 1))),
        )
        assertEquals(
            "Backups have stopped. Google Drive needs you to sign in again.",
            BackupWording.startupNotice(stopped.copy(problem = "NO_ACCESS")),
        )
        // Only stops that need a sign-in; the rest are on the Backup page and Settings row.
        assertNull(BackupWording.startupNotice(stopped.copy(problem = "STORAGE_FULL")))
        assertNull(BackupWording.startupNotice(stopped.copy(problem = null)))
        assertNull(BackupWording.startupNotice(stopped.copy(location = null)))
    }

    @Test
    fun theLastBackupDay() {
        assertEquals("today", BackupText.onDay(at(12, 15, 8), now, zone))
        assertEquals("yesterday", BackupText.onDay(at(12, 14), now, zone))
        assertEquals("on 2 December", BackupText.onDay(at(12, 2), now, zone))
        assertEquals(BackupProblem.SIGN_IN, BackupProblem.of("SIGN_IN"))
    }
}
