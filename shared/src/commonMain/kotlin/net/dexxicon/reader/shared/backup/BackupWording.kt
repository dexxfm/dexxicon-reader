package net.dexxicon.reader.shared.backup

import io.ktor.http.decodeURLPart
import net.dexxicon.reader.core.data.backup.BackupFrequency
import net.dexxicon.reader.core.data.backup.BackupLocation
import net.dexxicon.reader.core.data.backup.BackupProblem
import net.dexxicon.reader.core.data.backup.BackupText
import net.dexxicon.reader.core.data.backup.PlaceChange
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

    /**
     * "Last backup: today at 09:12 (184 KB). 5 backups stored." The failed attempt is left out
     * while a problem card says what's wrong (issue #756).
     */
    fun lastBackup(settings: BackupSettings, now: Long): String {
        val at = settings.lastBackupAt
        val stored = settings.storedCount?.let { if (it == 1) " 1 backup stored." else " $it backups stored." }.orEmpty()
        val line = if (at == null) {
            "No backup yet."
        } else {
            val size = settings.lastBackupBytes?.let { " (${BackupText.size(it)})" }.orEmpty()
            "Last backup: ${BackupText.whenDone(at, now)}$size.$stored"
        }
        val failed = settings.lastError
            ?.takeIf { settings.lastAttemptAt != null && settings.lastAttemptAt != at && BackupProblem.of(settings.problem) == null }
        return if (failed != null) "$line The last attempt failed: $failed" else line
    }

    /** Settings › Backup's row; issue #756 — what's wrong, while backups have stopped. */
    fun settingsRow(settings: BackupSettings, ios: Boolean, now: Long, deviceName: String = ""): String {
        stoppedLine(settings, ios, deviceName)?.let { return it }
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

    // --- issue #756: a change of place, and backups that have stopped ---------------------------

    /** The place as a sentence names it: "Google Drive", "the WebDAV folder". */
    fun placeName(location: BackupLocation): String =
        if (location == BackupLocation.WEBDAV) "the WebDAV folder" else location.title

    /**
     * After the backup made at once in a new place: "Backed up to Google Drive. Earlier backups
     * stay in the WebDAV folder." The same place signed in to again just says the backup's saved.
     */
    fun placeChanged(change: PlaceChange): String = when {
        change.samePlace -> "Backup saved."
        change.from == BackupLocation.WEBDAV && change.to == BackupLocation.WEBDAV ->
            "Backed up to the new WebDAV folder. Earlier backups stay in the old one."
        else -> "Backed up to ${placeName(change.to)}. Earlier backups stay in ${placeName(change.from)}."
    }

    /** "Google Drive needs you to sign in again." */
    fun needsSignIn(location: BackupLocation): String =
        "${placeName(location).replaceFirstChar { it.uppercase() }} needs you to sign in again."

    const val STOPPED_TITLE = "Backups have stopped"
    const val SIGN_IN_AGAIN = "Sign in again"
    const val TRY_AGAIN = "Try again"
    const val NO_ACCESS_TITLE = "You signed in, but didn't allow access"
    const val FULL_TITLE = "The storage is full"

    /** "iPhone", "iPad": the device iCloud Drive is off on. */
    private fun appleDevice(deviceName: String) = if (deviceName.contains("iPad", ignoreCase = true)) "iPad" else "iPhone"

    fun iCloudOffTitle(deviceName: String) = "iCloud Drive is off on this ${appleDevice(deviceName)}"

    /** "Your OneDrive is full", "The WebDAV server is full". */
    private fun fullPlace(location: BackupLocation): String = when (location) {
        BackupLocation.GOOGLE_DRIVE -> "Your Google Drive is full"
        BackupLocation.ONEDRIVE -> "Your OneDrive is full"
        BackupLocation.ICLOUD -> "Your iCloud storage is full"
        BackupLocation.WEBDAV -> "The WebDAV server is full"
    }

    fun noAccessBody(location: BackupLocation): String = if (location == BackupLocation.GOOGLE_DRIVE) {
        "Google Drive wasn't allowed, so nothing can be saved there. Sign in again and tick the box for Google Drive."
    } else {
        "${location.title} wasn't allowed, so nothing can be saved there. Sign in again and allow access."
    }

    /**
     * Settings › Backup's row while backups have stopped: "Backups have stopped. Google Drive
     * needs you to sign in again." Null while they work.
     */
    fun stoppedLine(settings: BackupSettings, ios: Boolean, deviceName: String): String? {
        val place = BackupLocation.of(settings.location) ?: return null
        val reason = when (BackupProblem.of(settings.problem) ?: return null) {
            BackupProblem.SIGN_IN, BackupProblem.NO_ACCESS -> needsSignIn(place)
            BackupProblem.STORAGE_FULL -> "${fullPlace(place)}."
            BackupProblem.ICLOUD_OFF -> if (ios) "${iCloudOffTitle(deviceName)}." else "iCloud Drive is off."
        }
        return "$STOPPED_TITLE. $reason"
    }

    /**
     * The once-per-stop notice on the main screen (owner decision, 2026-12-15): only for a
     * stop that needs a sign-in, and only until it's been shown for this stop.
     */
    fun startupNotice(settings: BackupSettings): String? {
        val place = BackupLocation.of(settings.location) ?: return null
        val problem = BackupProblem.of(settings.problem) ?: return null
        if (!problem.stopsBackups || settings.problemSince == null || settings.problemNoticed == settings.problemSince) return null
        return "$STOPPED_TITLE. ${needsSignIn(place)}"
    }

    /** The card at the top of the Backup page for the current problem; null while backups work. */
    fun card(settings: BackupSettings, now: Long, deviceName: String): BackupCard? {
        val place = BackupLocation.of(settings.location) ?: return null
        return when (BackupProblem.of(settings.problem) ?: return null) {
            BackupProblem.SIGN_IN -> BackupCard(
                BackupProblem.SIGN_IN, STOPPED_TITLE,
                needsSignIn(place) + (settings.lastBackupAt?.let { " The last backup was ${BackupText.onDay(it, now)}." }.orEmpty()),
                SIGN_IN_AGAIN, warning = true,
            )
            BackupProblem.NO_ACCESS -> noAccessCard(place)
            BackupProblem.STORAGE_FULL -> BackupCard(
                BackupProblem.STORAGE_FULL, FULL_TITLE,
                "${fullPlace(place)}, so the backup wasn't saved. Free some space, then try again.",
                TRY_AGAIN,
            )
            BackupProblem.ICLOUD_OFF -> BackupCard(
                BackupProblem.ICLOUD_OFF, iCloudOffTitle(deviceName),
                "Turn on iCloud Drive in the ${appleDevice(deviceName)}'s Settings, under your name, then try again.",
                TRY_AGAIN,
            )
        }
    }

    /** "You signed in, but didn't allow access", also for a sign-in that came back without it. */
    fun noAccessCard(place: BackupLocation) =
        BackupCard(BackupProblem.NO_ACCESS, NO_ACCESS_TITLE, noAccessBody(place), SIGN_IN_AGAIN)

    const val MERGE_TITLE = "Merge with the data on this device"
    const val MERGE_SUB = "Servers and highlights from the backup are added. For each book, the furthest reading position is kept."
    const val REPLACE_TITLE = "Replace all data on this device"
    const val REPLACE_SUB = "This device will match the backup exactly. Data that exists only on this device will be deleted."
}

/**
 * issue #756 — a problem card on the Backup page: [action] is "Sign in again" or "Try again".
 * [warning] is the amber "Backups have stopped" banner; the others are plain cards.
 */
data class BackupCard(
    val problem: BackupProblem,
    val title: String,
    val body: String,
    val action: String,
    val warning: Boolean = false,
) {
    val signsIn: Boolean get() = action == BackupWording.SIGN_IN_AGAIN
}
