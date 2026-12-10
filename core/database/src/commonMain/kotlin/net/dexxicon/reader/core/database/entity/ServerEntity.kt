package net.dexxicon.reader.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.SyncProviderKind

@Entity(tableName = "servers")
data class ServerEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val baseUrl: String,
    val type: String,
    val authMode: String,
    val username: String,
    val opdsPath: String,
    val koSyncPath: String?,
    val koSyncUrl: String? = null,
    val koSyncUsername: String? = null,
    val koboEndpoint: String?,
    val enabledProviders: String,
    val createdAt: Long,
    @ColumnInfo(defaultValue = "0") val sortOrder: Int = 0,
    /** issue #507 — the server is turned off (kept, but not used). */
    @ColumnInfo(defaultValue = "1") val enabled: Boolean = true,
    /** issue #544 — the last connection test's failure, and when it ran. */
    val lastError: String? = null,
    val lastTestedAt: Long? = null,
    /** issue #542 — the sync server this library uses. */
    val syncServerId: String? = null,
    /** issue #616 — a WebDAV server's library folders, one path per line. */
    val libraryPaths: String? = null,
    /** issue #616 — reading progress kept in a file beside each book on the WebDAV server. */
    @ColumnInfo(defaultValue = "1") val progressFile: Boolean = true,
    /** issue #616 — that file also carries highlights and bookmarks. */
    @ColumnInfo(defaultValue = "1") val progressAnnotations: Boolean = true,
) {
    fun toDomain(): Server = Server(
        id = id,
        displayName = displayName,
        baseUrl = baseUrl,
        type = runCatching { ServerType.valueOf(type) }.getOrDefault(ServerType.GENERIC),
        authMode = runCatching { AuthMode.valueOf(authMode) }.getOrDefault(AuthMode.NATIVE),
        username = username,
        opdsPath = opdsPath,
        koSyncPath = koSyncPath,
        koSyncUrl = koSyncUrl,
        koSyncUsername = koSyncUsername,
        koboEndpoint = koboEndpoint,
        enabledProviders = enabledProviders.split(',')
            .filter { it.isNotBlank() }
            .mapNotNull { runCatching { SyncProviderKind.valueOf(it) }.getOrNull() }
            .toSet(),
        createdAt = createdAt,
        sortOrder = sortOrder,
        enabled = enabled,
        lastError = lastError,
        lastTestedAt = lastTestedAt,
        syncServerId = syncServerId,
        libraryPaths = libraryPaths.orEmpty().split('\n').filter { it.isNotBlank() },
        progressFile = progressFile,
        progressAnnotations = progressAnnotations,
    )

    companion object {
        fun fromDomain(server: Server): ServerEntity = ServerEntity(
            id = server.id,
            displayName = server.displayName,
            baseUrl = server.baseUrl,
            type = server.type.name,
            authMode = server.authMode.name,
            username = server.username,
            opdsPath = server.opdsPath,
            koSyncPath = server.koSyncPath,
            koSyncUrl = server.koSyncUrl,
            koSyncUsername = server.koSyncUsername,
            koboEndpoint = server.koboEndpoint,
            enabledProviders = server.enabledProviders.joinToString(",") { it.name },
            createdAt = server.createdAt,
            sortOrder = server.sortOrder,
            enabled = server.enabled,
            lastError = server.lastError,
            lastTestedAt = server.lastTestedAt,
            syncServerId = server.syncServerId,
            libraryPaths = server.libraryPaths.takeIf { it.isNotEmpty() }?.joinToString("\n"),
            progressFile = server.progressFile,
            progressAnnotations = server.progressAnnotations,
        )
    }
}
