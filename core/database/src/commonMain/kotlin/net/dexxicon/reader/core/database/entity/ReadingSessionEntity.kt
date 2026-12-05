package net.dexxicon.reader.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * issue #534 — a reading or listening session waiting to be reported to its server (the
 * outbox). A row is written while the session is still open ([closed] false, a checkpoint that
 * survives the app being killed) and again when it ends; it's deleted once the server has it.
 *
 * Percentages are 0–100, the unit both servers take. [processToken] names the app process that
 * wrote an open row, so the next process can tell a session it left open from one of its own.
 * [sentSeconds] is how much of the session BookOrbit already has (it takes checkpoints of an
 * open session under the same id); [attempts] counts sends the server answered with an error.
 */
@Entity(tableName = "reading_session_outbox")
data class ReadingSessionEntity(
    @PrimaryKey val id: String,
    val serverId: String,
    val bookId: String,
    val format: String,
    val kind: String,
    val fileUrl: String?,
    val startedAt: Long,
    val endedAt: Long,
    val durationSeconds: Int,
    val startPercent: Double?,
    val endPercent: Double?,
    val startLocation: String?,
    val endLocation: String?,
    val closed: Boolean,
    val processToken: String?,
    val sentSeconds: Int,
    val attempts: Int,
    val updatedAt: Long,
)
