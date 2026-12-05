package net.dexxicon.reader.core.data.sync.sessions

import net.dexxicon.reader.core.database.dao.ReadingSessionDao
import net.dexxicon.reader.core.database.entity.ReadingSessionEntity

/** The outbox table in memory, with the DAO's own semantics. */
class FakeReadingSessionDao : ReadingSessionDao {
    val rows = linkedMapOf<String, ReadingSessionEntity>()

    override suspend fun all(): List<ReadingSessionEntity> = rows.values.sortedBy { it.startedAt }
    override suspend fun find(id: String): ReadingSessionEntity? = rows[id]
    override suspend fun upsert(entity: ReadingSessionEntity) {
        rows[entity.id] = entity
    }
    override suspend fun delete(id: String) {
        rows.remove(id)
    }
    override suspend fun deleteAll() = rows.clear()
    override suspend fun closeLeftOpen(processToken: String) {
        rows.replaceAll { _, r -> if (!r.closed && r.processToken != processToken) r.copy(closed = true) else r }
    }
    override suspend fun markSent(id: String, sentSeconds: Int) {
        rows[id]?.let { rows[id] = it.copy(sentSeconds = sentSeconds) }
    }
    override suspend fun countAttempt(id: String) {
        rows[id]?.let { rows[id] = it.copy(attempts = it.attempts + 1) }
    }
}
