package net.dexxicon.reader.core.media

/**
 * Where the player writes listening position. Implemented in `:core:data` (which owns the
 * reading-progress store) so `:core:media` stays a pure playback module.
 */
interface PlaybackProgressSink {
    suspend fun save(serverId: String, bookId: String, positionMs: Long, percent: Double?)

    /**
     * issue #534 — the book is [playing] or paused at [positionMs] (of [durationMs], when known),
     * for its listening session. Called on the player's thread whenever that may have changed,
     * and every few seconds while it plays; must return at once.
     */
    fun playbackChanged(serverId: String, bookId: String, playing: Boolean, positionMs: Long, durationMs: Long?) {}
}
