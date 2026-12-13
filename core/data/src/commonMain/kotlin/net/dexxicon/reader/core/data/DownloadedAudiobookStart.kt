package net.dexxicon.reader.core.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.Audiobook
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.RESUME_CONFLICT_TOLERANCE_MS
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.audiobookStartMs
import kotlin.math.abs

/**
 * issue #738 — how long a downloaded audiobook waits for the server's place before it plays from
 * this device's. Long enough for a server close by, so the book still starts in the right place
 * there, and short enough not to be noticed: the file is being opened meanwhile.
 */
const val SERVER_PLACE_GRACE_MS = 400L

/**
 * issue #738 — starts a downloaded audiobook without waiting for its server. [askServer] is asked
 * for its place (null: it has none, or couldn't say). If it answers at once, [inTime] starts the
 * book with that; otherwise [start] starts it from this device's place, and [late] gets the
 * answer whenever it comes.
 */
suspend fun startDownloadedAudiobook(
    askServer: suspend () -> Long?,
    inTime: suspend (serverMs: Long?) -> Unit,
    start: suspend () -> Unit,
    late: suspend (serverMs: Long?) -> Unit,
) = coroutineScope {
    val asked = async { askServer() }
    withTimeoutOrNull(SERVER_PLACE_GRACE_MS) { asked.join() }
    if (asked.isCompleted) {
        inTime(asked.await())
    } else {
        start()
        late(asked.await())
    }
}

/** What to do with a server's place that came after the book had started playing. */
enum class LateServerPlace {
    /** Carry on: it's the same place, or an older one. */
    CARRY_ON,

    /** The two differ: ask which one to use. */
    ASK,

    /** The server is further on: go there. */
    GO_THERE,
}

/**
 * The rule for a late answer: [serverMs] against [startedMs], where this device started the book.
 * Where there's no screen to ask on ([canAsk] false: an iPhone, a car, or a player that was closed
 * meanwhile) it only ever moves forward, so nothing listened to elsewhere is lost. A place at the
 * very end isn't gone to then: that would start the book over in mid-sentence.
 */
fun lateServerPlace(serverMs: Long?, startedMs: Long, durationMs: Long, canAsk: Boolean): LateServerPlace = when {
    serverMs == null || abs(serverMs - startedMs) <= RESUME_CONFLICT_TOLERANCE_MS -> LateServerPlace.CARRY_ON
    canAsk -> LateServerPlace.ASK
    serverMs > startedMs && audiobookStartMs(serverMs, durationMs) == serverMs -> LateServerPlace.GO_THERE
    else -> LateServerPlace.CARRY_ON
}

/**
 * issue #738 — a downloaded audiobook as the player takes it: what the [download] remembers, with
 * the server's [detail] laid over it once there is one. [tracks] are the files of a copy kept as
 * several (issue #674), else the book is the one at [fileUrl].
 */
fun downloadedAudiobook(
    serverId: String,
    bookId: String,
    download: Download?,
    fileUrl: String,
    tracks: List<AudioTrack>,
    detail: BookDetail?,
): Audiobook = Audiobook(
    serverId = serverId,
    bookId = bookId,
    title = detail?.summary?.title ?: download?.title ?: "Audiobook",
    author = detail?.summary?.authorLine ?: download?.authorLine.orEmpty(),
    coverUrl = detail?.summary?.coverUrl ?: download?.coverUrl,
    streamUrl = tracks.firstOrNull()?.url ?: fileUrl,
    durationMs = detail?.audio?.durationMs?.takeIf { it > 0L }
        ?: tracks.sumOf { it.durationMs }.takeIf { it > 0L }
        ?: download?.durationMs
        ?: 0L,
    narrator = detail?.narratorLine?.takeIf { it.isNotBlank() },
    // A copy of several files plays with the chapters saved alongside it, which match its files
    // even if the server's book has changed since.
    chapters = download?.chapters?.takeIf { it.isNotEmpty() } ?: detail?.audio?.chapters.orEmpty(),
    tracks = tracks,
)

/**
 * issue #738 — places that aren't saved yet. A book that plays before its server has said where
 * it is mustn't save its own place: that goes to the server, over a later one from another
 * device. The last place is kept here until then. Not thread-safe: callers take turns.
 */
internal class HeldPlaces {
    private val held = mutableMapOf<String, ReadingProgress?>()

    fun hold(key: String) {
        if (key !in held) held[key] = null
    }

    /** True when [progress] is kept here instead of being saved. One without a place (just a
     *  book's title or cover) never is. */
    fun keeps(progress: ReadingProgress): Boolean {
        if (progress.key !in held || (progress.percent == null && progress.locator == null)) return false
        held[progress.key] = progress
        return true
    }

    /** Ends the hold; the last place kept, if any. */
    fun release(key: String): ReadingProgress? = held.remove(key)
}
