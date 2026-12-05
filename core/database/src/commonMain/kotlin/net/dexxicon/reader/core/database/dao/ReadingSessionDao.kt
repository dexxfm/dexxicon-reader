package net.dexxicon.reader.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import net.dexxicon.reader.core.database.entity.ReadingSessionEntity

/** issue #534 — the outbox of reading sessions not yet reported to their server. */
@Dao
interface ReadingSessionDao {

    @Query("SELECT * FROM reading_session_outbox ORDER BY startedAt")
    suspend fun all(): List<ReadingSessionEntity>

    @Query("SELECT * FROM reading_session_outbox WHERE id = :id")
    suspend fun find(id: String): ReadingSessionEntity?

    @Upsert
    suspend fun upsert(entity: ReadingSessionEntity)

    @Query("DELETE FROM reading_session_outbox WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM reading_session_outbox")
    suspend fun deleteAll()

    /** Sessions another app process left open end where they were last saved. */
    @Query(
        "UPDATE reading_session_outbox SET closed = 1 " +
            "WHERE closed = 0 AND (processToken IS NULL OR processToken != :processToken)",
    )
    suspend fun closeLeftOpen(processToken: String)

    @Query("UPDATE reading_session_outbox SET sentSeconds = :sentSeconds WHERE id = :id")
    suspend fun markSent(id: String, sentSeconds: Int)

    @Query("UPDATE reading_session_outbox SET attempts = attempts + 1 WHERE id = :id")
    suspend fun countAttempt(id: String)
}
