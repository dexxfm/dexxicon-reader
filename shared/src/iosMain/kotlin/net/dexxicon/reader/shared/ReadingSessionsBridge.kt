package net.dexxicon.reader.shared

import net.dexxicon.reader.core.data.sync.sessions.ReadingSessions
import net.dexxicon.reader.core.data.sync.sessions.SessionBook
import net.dexxicon.reader.core.data.sync.sessions.SessionPoint
import net.dexxicon.reader.core.data.sync.sessions.listeningLocation
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.shared.player.NowPlaying
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification

/**
 * issue #534 — the iOS readers' session events that don't already reach Kotlin through their
 * progress bridges (which report a book opening and each page): a reader closing, the app going
 * to and from the background, and the player's state.
 */

/** `FullScreenReaderPresentation` calls this when a reader (or the player screen) is closed:
 *  the reading session ends. A listening session goes on while the book plays. Readwise hears
 *  it too (issue #796). */
fun readingSessionReaderClosed() {
    appContainer.readingSessions.bookClosed()
    // issue #796 — new or changed highlights go to Readwise, when that's on.
    appContainer.readwise.readerClosed()
}

/** Reading time stops while the app is in the background; open sessions are saved then. */
internal fun watchAppLifecycle(sessions: ReadingSessions) {
    val center = NSNotificationCenter.defaultCenter
    center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) { _ ->
        sessions.background()
    }
    center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, NSOperationQueue.mainQueue) { _ ->
        sessions.foreground()
    }
}

/** The player's state, as `AudiobookPlaybackController` pushes it, for the listening session. */
internal fun ReadingSessions.notePlayback(nowPlaying: NowPlaying?) {
    if (nowPlaying == null) {
        playbackStopped()
        return
    }
    val duration = nowPlaying.durationMs.takeIf { it > 0L }
    playback(
        SessionBook(nowPlaying.serverId, nowPlaying.bookId, ContentFormat.AUDIOBOOK),
        nowPlaying.isPlaying,
        SessionPoint(
            duration?.let { (nowPlaying.positionMs.toDouble() / it).coerceIn(0.0, 1.0) },
            listeningLocation(nowPlaying.positionMs),
        ),
    )
}
