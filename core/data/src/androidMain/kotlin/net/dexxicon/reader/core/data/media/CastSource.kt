package net.dexxicon.reader.core.data.media

import net.dexxicon.reader.core.media.CastBlock

/** What stops this book being cast, or null if nothing does (issue #432). */
internal fun castBlockFor(fileCount: Int): CastBlock? =
    if (fileCount > 1) CastBlock.SEVERAL_FILES else null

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
