package net.dexxicon.reader.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import net.dexxicon.reader.core.model.SyncServer

/** issue #542 — a KOReader sync server, picked per library ([ServerEntity.syncServerId]). */
@Entity(tableName = "sync_servers")
data class SyncServerEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val url: String,
    val username: String,
    val createdAt: Long,
) {
    fun toDomain(): SyncServer = SyncServer(id, displayName, url, username, createdAt)

    companion object {
        fun fromDomain(s: SyncServer) = SyncServerEntity(s.id, s.displayName, s.url, s.username, s.createdAt)
    }
}
