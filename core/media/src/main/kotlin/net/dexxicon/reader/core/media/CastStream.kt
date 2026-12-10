package net.dexxicon.reader.core.media

import kotlin.coroutines.cancellation.CancellationException
import net.dexxicon.reader.core.model.AudioTrack

/** The type given a Cast item whose own isn't known: a Cast player rejects an item without one. */
internal const val FALLBACK_CAST_MIME_TYPE = "audio/mp4"

/** Why a book can't be cast (issues #432, #434). */
enum class CastBlock {
    /** The phone has no address on a network a Cast device could reach it by. */
    NO_NETWORK,

    /** Android 17: without local network access the device couldn't connect to the phone. */
    NO_PERMISSION,

    /** The book couldn't be looked up just now. */
    UNAVAILABLE,
}

/** What the user is told when a Cast session has to be left. */
internal fun castRefusalMessage(block: CastBlock): String = when (block) {
    CastBlock.NO_NETWORK -> "Connect your phone to Wi-Fi to cast. This plays on your phone."
    CastBlock.NO_PERMISSION -> "To cast, allow Nearby devices for Dexxicon Reader in the phone's settings."
    CastBlock.UNAVAILABLE -> "This book can't be cast right now, so it plays on your phone."
}

/**
 * issue #434 — [lookUp]'s answer, or null if it failed. A cancelled lookup stays cancelled: taken
 * for a failure, it ended the Cast session with "can't be cast right now" whenever a second
 * report of the same session cut the first handover short.
 */
internal suspend fun <T : Any> lookUpForCast(lookUp: suspend () -> T?): T? =
    try {
        lookUp()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

/** What a player is to load for a book. */
internal data class StreamChoice(
    val uri: String,
    /** Set for a Cast receiver only; the phone's player works the type out itself. */
    val mimeType: String?,
    /** A Cast session is on, but this can't be cast: playback has to come back to the phone. */
    val leaveCast: CastBlock? = null,
    /**
     * issue #614 — a book of several files: each one at the address this player fetches it from
     * (the relay's, for a Cast receiver). Empty for a single file.
     */
    val tracks: List<AudioTrack> = emptyList(),
    /** issue #614 — each of [tracks]' types, for a Cast receiver; empty on the phone. */
    val trackTypes: List<String> = emptyList(),
)

/**
 * issue #434 — a Cast receiver fetches the book from this phone, so while casting it's given the
 * address [relay] serves [PlayableAudiobook.uri] at; for a book of several files (issue #614),
 * each file's. [relay] answers with the reason where it can't serve one.
 */
internal fun PlayableAudiobook.streamFor(casting: Boolean, relay: (String, String) -> Relayed): StreamChoice {
    if (!casting) return StreamChoice(uri, mimeType = null, tracks = tracks)
    val type = mimeType ?: FALLBACK_CAST_MIME_TYPE
    if (tracks.size > 1) {
        val types = tracks.indices.map { trackMimeTypes.getOrNull(it) ?: type }
        return when (val served = relayFiles(tracks, types, relay)) {
            is RelayedFiles.At -> StreamChoice(served.tracks.first().url, types.first(), tracks = served.tracks, trackTypes = types)
            is RelayedFiles.No -> StreamChoice(uri, type, served.why)
        }
    }
    return when (val served = relay(uri, type)) {
        is Relayed.At -> StreamChoice(served.url, type)
        is Relayed.No -> StreamChoice(uri, type, served.why)
    }
}

/** What came of asking the relay to serve something. */
internal sealed interface Relayed {
    data class At(val url: String) : Relayed
    data class No(val why: CastBlock) : Relayed
}

/** What came of asking the relay to serve every file of a book (issue #614). */
internal sealed interface RelayedFiles {
    /** The files, each at the address the relay serves it at. */
    data class At(val tracks: List<AudioTrack>) : RelayedFiles
    data class No(val why: CastBlock) : RelayedFiles
}

/**
 * issue #614 — [tracks] served by [relay], each with its type from [types]: all of them, or the
 * reason the first that couldn't be served gives. Asking again for a file already served gives
 * the same address, so this can be asked more than once for the same book.
 */
internal fun relayFiles(
    tracks: List<AudioTrack>,
    types: List<String>,
    relay: (String, String) -> Relayed,
): RelayedFiles {
    val served = tracks.mapIndexed { i, track ->
        when (val answer = relay(track.url, types.getOrElse(i) { FALLBACK_CAST_MIME_TYPE })) {
            is Relayed.At -> track.copy(url = answer.url)
            is Relayed.No -> return RelayedFiles.No(answer.why)
        }
    }
    return RelayedFiles.At(served)
}
