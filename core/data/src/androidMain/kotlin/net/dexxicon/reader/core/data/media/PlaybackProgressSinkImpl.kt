package net.dexxicon.reader.core.data.media

import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.sync.sessions.ReadingSessions
import net.dexxicon.reader.core.data.sync.sessions.SessionBook
import net.dexxicon.reader.core.data.sync.sessions.SessionPoint
import net.dexxicon.reader.core.data.sync.sessions.listeningLocation
import net.dexxicon.reader.core.media.PlaybackProgressSink
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingProgress
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlaybackProgressSinkImpl @Inject constructor(
    private val progressRepository: ReadingProgressRepository,
    private val readingSessions: ReadingSessions,
) : PlaybackProgressSink {

    override suspend fun save(serverId: String, bookId: String, positionMs: Long, percent: Double?) {
        progressRepository.save(
            ReadingProgress(
                serverId = serverId,
                bookId = bookId,
                percent = percent,
                locator = "{\"position\":$positionMs}",
            ),
        )
    }

    /** issue #534 — the listening session follows the player, whoever drives it. */
    override fun playbackChanged(serverId: String, bookId: String, playing: Boolean, positionMs: Long, durationMs: Long?) {
        readingSessions.playback(
            SessionBook(serverId, bookId, ContentFormat.AUDIOBOOK),
            playing,
            SessionPoint(durationMs?.let { positionMs.toDouble() / it }, listeningLocation(positionMs)),
        )
    }
}
