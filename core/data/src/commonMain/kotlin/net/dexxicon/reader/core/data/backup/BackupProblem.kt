package net.dexxicon.reader.core.data.backup

import io.ktor.client.plugins.ResponseException
import net.dexxicon.reader.core.serverapi.backup.CloudAccessDeniedException
import net.dexxicon.reader.core.serverapi.backup.CloudAuthException
import net.dexxicon.reader.core.serverapi.backup.CloudStorageFullException

/**
 * issue #756 — a reason backups can't go on that only the user can fix, kept in the backup
 * settings until a backup works again or the place changes. The Backup page shows a card for
 * it; Settings › Backup's row names it; [stopsBackups] ones are also said once when the app opens.
 */
enum class BackupProblem {
    /** The sign-in ran out or was taken back (Google/OneDrive token, WebDAV password). */
    SIGN_IN,

    /** Signed in, but the box for the app's folder wasn't ticked. */
    NO_ACCESS,

    /** The place has no space left. */
    STORAGE_FULL,

    /** iCloud Drive is turned off (or signed out) on this iPhone or iPad. */
    ICLOUD_OFF,
    ;

    /** Backups won't start again without a new sign-in: the ones said once when the app opens. */
    val stopsBackups: Boolean get() = this == SIGN_IN || this == NO_ACCESS

    companion object {
        fun of(name: String?): BackupProblem? = entries.firstOrNull { it.name == name }

        /** Which problem [e] is, or null when it's one that may go away by itself (no connection, a server error). */
        fun of(e: Throwable): BackupProblem? = when (e) {
            is CloudAuthException -> SIGN_IN
            is CloudAccessDeniedException -> NO_ACCESS
            is CloudStorageFullException -> STORAGE_FULL
            is ICloudOffException -> ICLOUD_OFF
            is ResponseException -> when (e.response.status.value) {
                401 -> SIGN_IN
                507 -> STORAGE_FULL
                else -> null
            }
            else -> null
        }
    }
}

/** issue #756 — iCloud Drive is off on this device, or no one is signed in to iCloud. */
class ICloudOffException(message: String) : Exception(message)

/**
 * issue #756 — the backup place was just picked again: [from] is where backups went before,
 * [to] where they go now. [samePlace] when it's the same place signed in to again.
 */
data class PlaceChange(val from: BackupLocation, val to: BackupLocation, val samePlace: Boolean)

/** issue #756 — the backup made straight after a [PlaceChange], and how it went. */
data class PlaceChangeBackup(val change: PlaceChange, val result: Result<Unit>)
