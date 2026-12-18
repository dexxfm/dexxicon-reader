package net.dexxicon.reader.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import net.dexxicon.reader.core.database.entity.HighlightEntity

/** issue #796 — one book's highlights, counted ([HighlightDao.bookCounts]). */
data class HighlightBookCount(val serverId: String, val bookId: String, val highlights: Int, val notes: Int)

@Dao
interface HighlightDao {

    /** issue #628 — every highlight still kept, for a backup. */
    @Query("SELECT * FROM highlights WHERE deleted = 0")
    suspend fun allKept(): List<HighlightEntity>

    /** issue #628 — Replace on restore. */
    @Query("DELETE FROM highlights")
    suspend fun deleteAll()

    @Query("SELECT * FROM highlights WHERE serverId = :serverId AND bookId = :bookId AND deleted = 0 ORDER BY progression")
    fun observeForBook(serverId: String, bookId: String): Flow<List<HighlightEntity>>

    @Query("SELECT * FROM highlights WHERE serverId = :serverId AND bookId = :bookId AND deleted = 0 ORDER BY progression")
    suspend fun forBook(serverId: String, bookId: String): List<HighlightEntity>

    @Query("SELECT * FROM highlights WHERE serverId = :serverId AND bookId = :bookId")
    suspend fun forBookIncludingDeleted(serverId: String, bookId: String): List<HighlightEntity>

    /** issue #796 — each book with highlights (and how many, and how many have notes), for Readwise. */
    @Query(
        "SELECT serverId, bookId, COUNT(*) AS highlights, " +
            "SUM(CASE WHEN note IS NOT NULL AND TRIM(note) != '' THEN 1 ELSE 0 END) AS notes " +
            "FROM highlights WHERE deleted = 0 AND TRIM(text) != '' GROUP BY serverId, bookId",
    )
    suspend fun bookCounts(): List<HighlightBookCount>

    @Query("SELECT * FROM highlights WHERE id = :id")
    suspend fun find(id: String): HighlightEntity?

    /** issue #506 — every book's highlights made in [from, to) (epoch millis), for Year in Review. */
    @Query("SELECT * FROM highlights WHERE deleted = 0 AND createdAt >= :from AND createdAt < :to")
    suspend fun createdBetween(from: Long, to: Long): List<HighlightEntity>

    @Query("SELECT * FROM highlights WHERE dirty = 1 OR deleted = 1")
    suspend fun pending(): List<HighlightEntity>

    @Upsert
    suspend fun upsert(entity: HighlightEntity)

    @Query("UPDATE highlights SET deleted = 1, dirty = 1, updatedAt = :now WHERE id = :id")
    suspend fun markDeleted(id: String, now: Long)

    @Query("DELETE FROM highlights WHERE id = :id")
    suspend fun hardDelete(id: String)

    /** issue #206 — server removal cascade; highlights otherwise outlive their server forever. */
    @Query("DELETE FROM highlights WHERE serverId = :serverId")
    suspend fun deleteForServer(serverId: String)

    /** issue #206 follow-up — one-time (safe to re-run) sweep for rows orphaned by a server
     *  deleted *before* [deleteForServer] existed, which never got cleaned up. */
    @Query("DELETE FROM highlights WHERE serverId NOT IN (SELECT id FROM servers)")
    suspend fun deleteOrphaned()
}
