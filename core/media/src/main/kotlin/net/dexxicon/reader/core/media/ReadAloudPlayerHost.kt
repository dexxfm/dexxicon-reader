package net.dexxicon.reader.core.media

import androidx.media3.common.Player
import kotlinx.coroutines.flow.StateFlow

/**
 * issue #611 — the device voice reading an EPUB aloud, as the playback service sees it: while a
 * book is read aloud its player takes the media session from the audiobook player, so the
 * notification, the lock screen, headphone buttons and the car all control the voice. Implemented
 * beside the EPUB reader (Readium's text to speech); `:core:media` only swaps players.
 */
interface ReadAloudPlayerHost {
    /** The voice's player while a book is being read aloud (or paused mid-book); null otherwise. */
    val player: StateFlow<Player?>

    /**
     * The car picked [bookKey] ("serverId::bookId") to hear: opens the book at its reading position
     * and starts reading. False when it can't be read aloud (not reachable, no text, no voice).
     */
    suspend fun startFromLibrary(bookKey: String): Boolean

    /** Something else is to play (an audiobook): reading aloud stops and gives the session back. */
    fun stop()
}

/** issue #611 — media ids of the car's read-aloud books: this prefix, then "serverId::bookId". */
const val READ_ALOUD_MEDIA_PREFIX = "readaloud:"
