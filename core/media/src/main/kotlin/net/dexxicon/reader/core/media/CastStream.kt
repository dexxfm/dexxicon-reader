package net.dexxicon.reader.core.media

/** The type given a Cast item whose own isn't known: a Cast player rejects an item without one. */
internal const val FALLBACK_CAST_MIME_TYPE = "audio/mp4"

/** Why a book can't be cast (issue #432). */
enum class CastBlock {
    /** A receiver would only play the first file (issue #352). */
    SEVERAL_FILES,

    /** The server takes no sign-in from a receiver: BookOrbit reads it from a header or cookie only. */
    SERVER_REFUSES,

    /** Nothing to send just now: the server couldn't be reached or gave no sign-in. */
    UNAVAILABLE,
}

/** What the user is told when a Cast session has to be left. */
internal fun castRefusalMessage(block: CastBlock?): String = when (block) {
    CastBlock.SEVERAL_FILES -> "A book made of several files can't be cast yet, so it plays on your phone."
    CastBlock.SERVER_REFUSES -> "BookOrbit doesn't let a Cast device fetch books, so this plays on your phone."
    CastBlock.UNAVAILABLE, null -> "This book can't be cast right now, so it plays on your phone."
}

/** What a player is to load for a book. */
internal data class StreamChoice(
    val uri: String,
    /** Set for a Cast receiver only; the phone's player works the type out itself. */
    val mimeType: String?,
    /** A Cast session is on, but this book can't be cast: playback has to come back to the phone. */
    val mustLeaveCast: Boolean,
)

/**
 * issue #423 — a Cast receiver fetches the book itself, so it needs [PlayableAudiobook.castUri]
 * rather than the stream the phone plays. A downloaded book, a book of several files, and a
 * server that takes no token in the address have none.
 */
internal fun PlayableAudiobook.streamFor(casting: Boolean): StreamChoice {
    if (!casting) return StreamChoice(uri, mimeType = null, mustLeaveCast = false)
    return StreamChoice(
        uri = castUri ?: uri,
        mimeType = mimeType ?: FALLBACK_CAST_MIME_TYPE,
        mustLeaveCast = castUri == null,
    )
}
