package net.dexxicon.reader.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import net.dexxicon.reader.core.database.entity.SyncServerEntity

/** issue #542 */
@Dao
interface SyncServerDao {
    @Query("SELECT * FROM sync_servers ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<SyncServerEntity>>

    @Query("SELECT * FROM sync_servers ORDER BY createdAt ASC")
    suspend fun getAll(): List<SyncServerEntity>

    @Query("SELECT * FROM sync_servers WHERE id = :id")
    suspend fun findById(id: String): SyncServerEntity?

    @Upsert
    suspend fun upsert(server: SyncServerEntity)

    @Query("DELETE FROM sync_servers WHERE id = :id")
    suspend fun deleteById(id: String)
}
