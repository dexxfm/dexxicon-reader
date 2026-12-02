package net.dexxicon.reader.core.media

import kotlin.coroutines.cancellation.CancellationException

/** The type given a Cast item whose own isn't known: a Cast player rejects an item without one. */
internal const val FALLBACK_CAST_MIME_TYPE = "audio/mp4"

/** Why a book can't be cast (issues #432, #434). */
enum class CastBlock {
    /** A receiver would only play the first file (issue #352). */
    SEVERAL_FILES,

    /** The phone has no address on a network a Cast device could reach it by. */
    NO_NETWORK,

    /** Android 17: without local network access the device couldn't connect to the phone. */
    NO_PERMISSION,

    /** The book couldn't be looked up just now. */
    UNAVAILABLE,
}

/** What the user is told when a Cast session has to be left. */
internal fun castRefusalMessage(block: CastBlock): String = when (block) {
    CastBlock.SEVERAL_FILES -> "A book made of several files can't be cast yet, so it plays on your phone."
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
)

/**
 * issue #434 — a Cast receiver fetches the book from this phone, so while casting it's given the
 * address [relay] serves [PlayableAudiobook.uri] at. [relay] is only asked for a book that can
 * be cast, and answers with the reason where it can't serve it.
 */
internal fun PlayableAudiobook.streamFor(casting: Boolean, relay: (String, String) -> Relayed): StreamChoice {
    if (!casting) return StreamChoice(uri, mimeType = null)
    val type = mimeType ?: FALLBACK_CAST_MIME_TYPE
    castBlock?.let { return StreamChoice(uri, type, it) }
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
