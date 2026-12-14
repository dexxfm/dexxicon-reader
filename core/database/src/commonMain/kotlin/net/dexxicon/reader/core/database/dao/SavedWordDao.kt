package net.dexxicon.reader.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import net.dexxicon.reader.core.database.entity.SavedWordEntity

/** issue #619 — words saved from the reader's dictionary. */
@Dao
interface SavedWordDao {
    @Query("SELECT * FROM saved_words WHERE serverId = :serverId AND bookId = :bookId ORDER BY createdAt DESC")
    fun observeForBook(serverId: String, bookId: String): Flow<List<SavedWordEntity>>

    @Query("SELECT * FROM saved_words")
    suspend fun all(): List<SavedWordEntity>

    @Upsert
    suspend fun upsert(entity: SavedWordEntity)

    @Query("DELETE FROM saved_words WHERE serverId = :serverId AND bookId = :bookId AND word = :word AND language = :language")
    suspend fun delete(serverId: String, bookId: String, word: String, language: String)

    @Query("DELETE FROM saved_words")
    suspend fun deleteAll()

    @Query("DELETE FROM saved_words WHERE serverId = :serverId")
    suspend fun deleteForServer(serverId: String)

    @Query("DELETE FROM saved_words WHERE serverId NOT IN (SELECT id FROM servers)")
    suspend fun deleteOrphaned()
}
