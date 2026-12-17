package net.dexxicon.reader.core.data.backup

import io.ktor.http.URLBuilder
import io.ktor.http.Url
import net.dexxicon.reader.core.network.NetworkStatus

/**
 * issue #628 — what never goes into a backup. Passwords, tokens and cookies live in the
 * credential store, which a backup never reads; this catches the places a secret could still
 * ride along inside an ordinary value: an address with a user name and password in it
 * (`https://me:secret@host`), or a cover or file address with a key in its query
 * (`…/cover?apiKey=…`).
 */
object BackupSecrets {
    private val secretParams = setOf(
        "apikey", "api_key", "api-key", "key", "token", "access_token", "refresh_token", "auth",
        "authorization", "password", "pass", "pwd", "secret", "sig", "signature", "session",
        "sessionid", "jwt", "code",
    )

    fun isSecretParam(name: String): Boolean {
        val n = name.lowercase()
        return n in secretParams || "token" in n || "password" in n || "secret" in n || "apikey" in n
    }

    /** [url] without a user name and password in it, and without secret query values. */
    fun scrubUrl(url: String?): String? {
        if (url.isNullOrBlank()) return url
        val parsed = runCatching { Url(url) }.getOrNull() ?: return url
        val hasUser = parsed.user != null || parsed.password != null
        val secrets = parsed.parameters.names().filter(::isSecretParam)
        if (!hasUser && secrets.isEmpty()) return url
        return URLBuilder(url).apply {
            user = null
            password = null
            secrets.forEach { parameters.remove(it) }
        }.buildString()
    }

    fun scrub(server: BackupServer): BackupServer = server.copy(
        baseUrl = scrubUrl(server.baseUrl) ?: server.baseUrl,
        koSyncUrl = scrubUrl(server.koSyncUrl),
    )

    fun scrub(progress: BackupProgress): BackupProgress = progress.copy(
        coverUrl = scrubUrl(progress.coverUrl),
        digestUrl = scrubUrl(progress.digestUrl),
    )

    fun scrub(sync: BackupSyncServer): BackupSyncServer = sync.copy(url = scrubUrl(sync.url) ?: sync.url)

    fun scrub(file: BackupFile): BackupFile = file.copy(
        servers = file.servers.map(::scrub),
        syncServers = file.syncServers.map(::scrub),
        progress = file.progress.map(::scrub),
    )
}

enum class RestoreMode {
    /** Owner's default (2026-12-10): add the backup to what's here; the further-on place wins per book. */
    MERGE,

    /** This device ends up matching the backup exactly. */
    REPLACE,
}

/** What a restore changes on this device, worked out before anything is written. */
data class RestorePlan(
    val mode: RestoreMode,
    val serversToSave: List<BackupServer>,
    val serverIdsToRemove: List<String>,
    val syncServersToSave: List<BackupSyncServer>,
    val syncServerIdsToRemove: List<String>,
    val progressToSave: List<BackupProgress>,
    val highlightsToSave: List<BackupHighlight>,
    val bookmarksToSave: List<BackupBookmark>,
    /** issue #619 */
    val savedWordsToSave: List<BackupSavedWord>,
    /** Replace: clear reading places first. */
    val clearProgress: Boolean,
    /** Replace: clear highlights, bookmarks and saved words first. */
    val clearAnnotations: Boolean,
    /** Null when the backup left settings out: then they aren't touched, even by Replace. */
    val settings: Map<String, List<BackupPref>>?,
    /** Servers new to this device: each needs its password (or sign-in) again. */
    val needSignIn: List<BackupServer>,
)

/** For the line after a restore: "Restored 4 servers, 212 reading positions and 96 highlights." */
data class RestoreSummary(val servers: Int, val positions: Int, val highlights: Int, val needSignIn: Int)

/**
 * issue #628 — merging a backup into what's on the device, or replacing it. Pure, so the rules
 * are tested without a database.
 *
 * Merge:
 *  - A server in the backup that's already here (the same id, or the same kind at the same
 *    address with the same user, issue #578) isn't added twice; the backup's progress and
 *    highlights for it are moved onto the one that's here.
 *  - Other servers are added, signed out.
 *  - Per book, the further-on reading place wins (ties go to the newer one).
 *  - Highlights, bookmarks and saved words are added; one that's on both sides keeps its newer edit.
 *  - Settings this device has already set stay; the backup fills in the rest.
 *
 * Replace: the device ends up with exactly the backup's servers, places, highlights,
 * bookmarks and settings. A server on both sides keeps its saved password.
 */
object BackupRestore {
    fun plan(local: BackupFile, backup: BackupFile, mode: RestoreMode): RestorePlan =
        if (mode == RestoreMode.REPLACE) replace(local, backup) else merge(local, backup)

    fun summary(plan: RestorePlan, backup: BackupFile): RestoreSummary = RestoreSummary(
        servers = backup.servers.size,
        positions = backup.progress.size,
        highlights = backup.highlights.size,
        needSignIn = plan.needSignIn.size,
    )

    private fun replace(local: BackupFile, backup: BackupFile): RestorePlan {
        val parts = BackupPart.of(backup.parts)
        // A part the backup left out stays as it is here, even when replacing.
        if (BackupPart.SERVERS !in parts) {
            return replace(local, backup.copy(servers = local.servers, syncServers = local.syncServers, parts = backup.parts + BackupPart.SERVERS.name))
                .copy(needSignIn = emptyList())
        }
        val backupIds = backup.servers.map { it.id }.toSet()
        val localIds = local.servers.map { it.id }.toSet()
        val backupSyncIds = backup.syncServers.map { it.id }.toSet()
        return RestorePlan(
            mode = RestoreMode.REPLACE,
            serversToSave = backup.servers,
            serverIdsToRemove = local.servers.map { it.id }.filter { it !in backupIds },
            syncServersToSave = backup.syncServers,
            syncServerIdsToRemove = local.syncServers.map { it.id }.filter { it !in backupSyncIds },
            progressToSave = if (BackupPart.READING in parts) backup.progress else emptyList(),
            highlightsToSave = if (BackupPart.HIGHLIGHTS in parts) backup.highlights else emptyList(),
            bookmarksToSave = if (BackupPart.HIGHLIGHTS in parts) backup.bookmarks else emptyList(),
            savedWordsToSave = if (BackupPart.HIGHLIGHTS in parts) backup.savedWords else emptyList(),
            clearProgress = BackupPart.READING in parts,
            clearAnnotations = BackupPart.HIGHLIGHTS in parts,
            settings = backup.settings.takeIf { BackupPart.SETTINGS in parts },
            needSignIn = backup.servers.filter { it.id !in localIds && it.hasAccount },
        )
    }

    private fun merge(local: BackupFile, backup: BackupFile): RestorePlan {
        val ids = serverIdMap(local.servers, backup.servers)
        val localIds = local.servers.map { it.id }.toSet()
        val newServers = backup.servers.filter { ids[it.id] == it.id && it.id !in localIds }
        fun move(serverId: String) = ids[serverId] ?: serverId

        val syncIds = local.syncServers.associateBy { it.id }
        val localSyncByAddress = local.syncServers.associateBy { addressKey(it.url, it.username) }
        val syncMap = backup.syncServers.associate { s ->
            s.id to (syncIds[s.id]?.id ?: localSyncByAddress[addressKey(s.url, s.username)]?.id ?: s.id)
        }
        val newSync = backup.syncServers.filter { syncMap[it.id] == it.id && it.id !in syncIds }

        val progress = backup.progress.map { it.copy(serverId = move(it.serverId)) }
        val localProgress = local.progress.associateBy { it.key }
        val progressToSave = progress
            .groupBy { it.key }
            .mapNotNull { (key, versions) ->
                val best = versions.reduce(::furtherOn)
                val here = localProgress[key]
                if (here == null || furtherOn(here, best) !== here) best else null
            }

        val localHighlights = local.highlights.associateBy { it.id }
        val highlights = backup.highlights.map { it.copy(serverId = move(it.serverId)) }.filter { h ->
            val here = localHighlights[h.id]
            here == null || h.updatedAt > here.updatedAt
        }
        val localBookmarks = local.bookmarks.map { it.id }.toSet()
        val bookmarks = backup.bookmarks.map { it.copy(serverId = move(it.serverId)) }.filter { it.id !in localBookmarks }

        val localWords = local.savedWords.associateBy { it.key }
        val words = backup.savedWords.map { it.copy(serverId = move(it.serverId)) }.filter { w ->
            val here = localWords[w.key]
            here == null || w.createdAt > here.createdAt
        }

        return RestorePlan(
            mode = RestoreMode.MERGE,
            serversToSave = newServers.map { s -> s.copy(syncServerId = s.syncServerId?.let { syncMap[it] ?: it }) },
            serverIdsToRemove = emptyList(),
            syncServersToSave = newSync,
            syncServerIdsToRemove = emptyList(),
            progressToSave = progressToSave,
            highlightsToSave = highlights,
            bookmarksToSave = bookmarks,
            savedWordsToSave = words,
            clearProgress = false,
            clearAnnotations = false,
            settings = backup.settings.takeIf { BackupPart.SETTINGS in BackupPart.of(backup.parts) },
            needSignIn = newServers.filter { it.hasAccount },
        )
    }

    /**
     * Backup server id → the id it has on this device: its own when it's new or already here
     * under the same id, the local one when the same server was added here separately.
     */
    fun serverIdMap(local: List<BackupServer>, backup: List<BackupServer>): Map<String, String> {
        val byId = local.associateBy { it.id }
        val byAddress = local.associateBy { serverKey(it) }
        return backup.associate { s -> s.id to (byId[s.id]?.id ?: byAddress[serverKey(s)]?.id ?: s.id) }
    }

    /** The one with more of the book read; the newer one when they're level. */
    fun furtherOn(a: BackupProgress, b: BackupProgress): BackupProgress {
        val pa = a.percent ?: 0.0
        val pb = b.percent ?: 0.0
        return when {
            pa > pb -> a
            pb > pa -> b
            b.updatedAt > a.updatedAt -> b
            else -> a
        }
    }

    private fun serverKey(s: BackupServer) = s.type + "|" + addressKey(s.baseUrl, s.username)

    private fun addressKey(url: String, username: String) =
        url.trim().trimEnd('/').lowercase() + "|" + username.trim().lowercase()
}

/** issue #628 — which backups go once there are more than the user keeps. */
object BackupRetention {
    val CHOICES = listOf(3, 5, 10, 0)

    /** [keep] newest stay; 0 keeps them all. Files that aren't the app's backups are never listed here. */
    fun toDelete(backups: List<RemoteBackup>, keep: Int): List<RemoteBackup> =
        if (keep <= 0) emptyList() else backups.sortedByDescending { it.createdAt }.drop(keep)
}

enum class BackupFrequency(val millis: Long?) {
    OFF(null),
    DAILY(24L * 60 * 60 * 1000),
    WEEKLY(7L * 24 * 60 * 60 * 1000),
    ;

    companion object {
        fun of(name: String?): BackupFrequency = entries.firstOrNull { it.name == name } ?: DAILY
    }
}

/**
 * issue #628 — when an automatic backup runs. Android's WorkManager and iOS's background tasks
 * only wake the app roughly on time, so each run asks [shouldRun] first: a place is set, the
 * last backup is old enough (with an hour's slack, so a daily run that wakes a little early
 * still counts), and the network is one the user allows.
 */
object BackupSchedule {
    private const val SLACK = 60L * 60 * 1000

    fun isDue(location: String?, frequency: BackupFrequency, lastBackupAt: Long?, now: Long): Boolean {
        if (location == null) return false
        val every = frequency.millis ?: return false
        return lastBackupAt == null || now - lastBackupAt >= every - SLACK
    }

    /** Wi-Fi only means an unmetered network; otherwise any connection will do. */
    fun networkAllows(wifiOnly: Boolean, status: NetworkStatus): Boolean = when (status) {
        NetworkStatus.UNMETERED -> true
        NetworkStatus.AVAILABLE -> !wifiOnly
        NetworkStatus.UNAVAILABLE -> false
    }

    fun shouldRun(
        location: String?,
        frequency: BackupFrequency,
        lastBackupAt: Long?,
        wifiOnly: Boolean,
        status: NetworkStatus,
        now: Long,
    ): Boolean = isDue(location, frequency, lastBackupAt, now) && networkAllows(wifiOnly, status)
}

/**
 * issue #776 — whether the server was signed in to: a native or SSO sign-in, or a saved user. A
 * catalog with no account (Project Gutenberg, Open Library) works as soon as it's restored.
 */
internal val BackupServer.hasAccount: Boolean
    get() = authMode == "NATIVE" || authMode == "OIDC" || username.isNotBlank()
