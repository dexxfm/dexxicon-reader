package net.dexxicon.reader.core.data.media

import net.dexxicon.reader.core.media.CastBlock
import net.dexxicon.reader.core.model.ServerType

/**
 * issue #432 — what stops a book being cast, or null if nothing does. A Cast receiver fetches the
 * book from the server itself, so a copy downloaded to this phone makes no difference.
 */
internal fun castBlockFor(serverType: ServerType?, fileCount: Int): CastBlock? = when {
    serverType == null -> CastBlock.UNAVAILABLE
    // BookOrbit accepts a sign-in only in a header or its own cookie, neither of which a
    // receiver can send.
    serverType == ServerType.BOOKORBIT -> CastBlock.SERVER_REFUSES
    fileCount > 1 -> CastBlock.SEVERAL_FILES
    else -> null
}

/**
 * The type to give a Cast receiver, from the server's media type or else the file's extension.
 * Grimmory only calls an audiobook "AUDIOBOOK", which says nothing about the file.
 */
internal fun castMimeType(mediaType: String?, extension: String?): String? =
    mimeTypeOf(mediaType) ?: mimeTypeOf(extension)

private fun mimeTypeOf(type: String?): String? = when {
    type.isNullOrBlank() -> null
    type.contains("m4b", true) || type.contains("m4a", true) ||
        type.contains("mp4", true) || type.contains("aac", true) -> "audio/mp4"
    type.contains("mpeg", true) || type.contains("mp3", true) -> "audio/mpeg"
    type.contains("ogg", true) || type.contains("opus", true) -> "audio/ogg"
    type.contains("flac", true) -> "audio/flac"
    type.startsWith("audio/") -> type
    else -> null
}
