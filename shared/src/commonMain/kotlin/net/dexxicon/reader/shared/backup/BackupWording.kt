package net.dexxicon.reader.shared.backup

import io.ktor.http.decodeURLPart
import net.dexxicon.reader.core.data.backup.BackupFrequency
import net.dexxicon.reader.core.data.backup.BackupLocation
import net.dexxicon.reader.core.data.backup.BackupText
import net.dexxicon.reader.core.data.backup.WebDavBackups
import net.dexxicon.reader.core.datastore.BackupSettings

/**
 * issue #628 — the Backup screens' words, from the owner-approved mockups (revised to read more
 * formally, 2026-12-09). Google Drive's lines say "a hidden app folder": backups go in Drive's
 * app data folder, which can't be opened in Drive (owner, 2026-12-10).
 */
object BackupWording {
    /** "phone", "iPhone" or "iPad": "You can restore it on a new phone…". */
    fun deviceWord(ios: Boolean, deviceName: String): String = when {
        !ios -> "phone"
        deviceName.contains("iPad", ignoreCase = true) -> "iPad"
        else -> "iPhone"
    }

    fun intro(ios: Boolean, deviceName: String) =
        "Save a copy of your settings, reading progress and highlights. You can restore it on a new " +
            "${deviceWord(ios, deviceName)} or after reinstalling the app."

    fun placeSubtitle(location: BackupLocation, ios: Boolean): String = when (location) {
        BackupLocation.ICLOUD -> "No sign-in required. Saved in iCloud Drive › Dexxicon Reader."
        BackupLocation.GOOGLE_DRIVE ->
            if (ios) "Requires a Google account." else "Requires a Google account. Saved in a hidden app folder in Google Drive."
        BackupLocation.ONEDRIVE ->
            if (ios) "Requires a Microsoft account." else "Requires a Microsoft account. Saved in OneDrive › Apps › Dexxicon Reader."
        BackupLocation.WEBDAV ->
            if (ios) "Nextcloud, ownCloud or a network drive (NAS)." else "A WebDAV server you have already added, or a new WebDAV address."
    }

    const val NOT_SET_UP = "Not set up in this version of the app yet."

    /** issue #660 — under a WebDAV book server in the backup folder choice. */
    fun serverFolderNote(serverAddress: String) =
        "Uses this server's sign-in. Saved in $serverAddress/${WebDavBackups.SERVER_FOLDER}."


    fun systemNote(ios: Boolean) = if (ios) {
        "If iCloud Backup is turned on, your iPhone already includes this app in its own backup. " +
            "A Dexxicon Reader backup can also be viewed, created and restored from within the app."
    } else {
        "Android already backs up this app to Google about once a day, but that backup cannot be viewed " +
            "or restored from within the app. A Dexxicon Reader backup can."
    }

    fun continueLabel(location: BackupLocation) = when (location) {
        BackupLocation.GOOGLE_DRIVE -> "Continue with Google"
        BackupLocation.ONEDRIVE -> "Continue with Microsoft"
        BackupLocation.ICLOUD -> "Continue with iCloud"
        BackupLocation.WEBDAV -> "Continue with WebDAV"
    }

    /** Under "Backup location: Google Drive" on the main screen. */
    fun whereSaved(settings: BackupSettings): String {
        val who = settings.account?.takeIf { it.isNotBlank() }?.let { "Signed in as $it. " }.orEmpty()
        return when (BackupLocation.of(settings.location)) {
            BackupLocation.GOOGLE_DRIVE -> who + "Saved in a hidden app folder in Google Drive."
            BackupLocation.ONEDRIVE -> who + "Saved in OneDrive › Apps › Dexxicon Reader."
            BackupLocation.ICLOUD -> "Saved in iCloud Drive › Dexxicon Reader."
            // issue #660 — the address as people read it ("Dexxicon Reader backups", not "%20").
            BackupLocation.WEBDAV -> who + "Saved in ${settings.webDavUrl.orEmpty().let { runCatching { it.decodeURLPart() }.getOrDefault(it) }}"
            null -> ""
        }
    }

    const val NOT_INCLUDED =
        "Passwords and sign-ins are not included. Downloaded books are not included; you can download them again from your servers."

    fun frequencyLabel(frequency: BackupFrequency) = when (frequency) {
        BackupFrequency.OFF -> "Off"
        BackupFrequency.DAILY -> "Daily"
        BackupFrequency.WEEKLY -> "Weekly"
    }

    fun keepLabel(keep: Int) = if (keep <= 0) "All" else keep.toString()

    /** issue #669 — "Each backup is about 7 KB.", from the last backup; null before the first. */
    fun sizeNote(settings: BackupSettings): String? =
        settings.lastBackupBytes?.let { "Each backup is about ${BackupText.size(it)}." }

    /** "Last backup: today at 09:12 (184 KB). 5 backups stored." */
    fun lastBackup(settings: BackupSettings, now: Long): String {
        val at = settings.lastBackupAt
        val stored = settings.storedCount?.let { if (it == 1) " 1 backup stored." else " $it backups stored." }.orEmpty()
        val line = if (at == null) {
            "No backup yet."
        } else {
            val size = settings.lastBackupBytes?.let { " (${BackupText.size(it)})" }.orEmpty()
            "Last backup: ${BackupText.whenDone(at, now)}$size.$stored"
        }
        val failed = settings.lastError?.takeIf { settings.lastAttemptAt != null && settings.lastAttemptAt != at }
        return if (failed != null) "$line The last attempt failed: $failed" else line
    }

    /** Settings › Backup's row. */
    fun settingsRow(settings: BackupSettings, ios: Boolean, now: Long): String {
        val place = BackupLocation.of(settings.location)
            ?: return if (ios) {
                "Off. Save your settings, reading progress and highlights to iCloud, Google Drive, OneDrive or a WebDAV folder."
            } else {
                "Off. Save your settings, reading progress and highlights to Google Drive, OneDrive or a WebDAV folder."
            }
        val often = frequencyLabel(BackupFrequency.of(settings.frequency))
        val last = settings.lastBackupAt?.let { " Last backup: ${BackupText.whenDone(it, now)}." } ?: " No backup yet."
        return "${place.title}. Automatic backup: $often.$last"
    }

    fun restoreFromBackupSubtitle(ios: Boolean) = if (ios) {
        "Use a backup saved in Google Drive, OneDrive, iCloud or a WebDAV folder."
    } else {
        "Use a backup saved in Google Drive, OneDrive or a WebDAV folder."
    }

    const val MERGE_TITLE = "Merge with the data on this device"
    const val MERGE_SUB = "Servers and highlights from the backup are added. For each book, the furthest reading position is kept."
    const val REPLACE_TITLE = "Replace all data on this device"
    const val REPLACE_SUB = "This device will match the backup exactly. Data that exists only on this device will be deleted."
}
