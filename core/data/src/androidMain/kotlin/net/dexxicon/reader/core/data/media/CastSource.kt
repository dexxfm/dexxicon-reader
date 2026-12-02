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

/**
 * The type of a downloaded copy, from how the file begins: a download is named `.m4b` whatever
 * it holds. Null if the start isn't one of the known formats.
 */
internal fun audioTypeOfHeader(header: ByteArray): String? {
    fun has(text: String, at: Int = 0) = header.size >= at + text.length &&
        text.indices.all { header[at + it].toInt().toChar() == text[it] }
    val first = header.getOrNull(0)?.toInt()?.and(0xff)
    val second = header.getOrNull(1)?.toInt()?.and(0xff) ?: 0
    return when {
        has("ftyp", at = 4) -> "audio/mp4"
        has("ID3") -> "audio/mpeg"
        has("OggS") -> "audio/ogg"
        has("fLaC") -> "audio/flac"
        has("RIFF") && has("WAVE", at = 8) -> "audio/wav"
        // Frames with no tag before them: AAC marks no layer, MPEG audio does.
        first == 0xff && second and 0xf6 == 0xf0 -> "audio/aac"
        first == 0xff && second and 0xe0 == 0xe0 && second and 0x06 != 0 -> "audio/mpeg"
        else -> null
    }
}

/** [audioTypeOfHeader] of [file], or null if it can't be read. */
internal fun audioTypeOfFile(file: java.io.File): String? = runCatching {
    file.inputStream().use { input ->
        val header = ByteArray(HEADER_BYTES)
        var read = 0
        while (read < header.size) {
            val n = input.read(header, read, header.size - read)
            if (n < 0) break
            read += n
        }
        audioTypeOfHeader(header.copyOf(read))
    }
}.getOrNull()

private const val HEADER_BYTES = 12
