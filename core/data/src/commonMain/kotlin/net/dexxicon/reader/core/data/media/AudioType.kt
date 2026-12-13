package net.dexxicon.reader.core.data.media

/** How much of a file [audioTypeOfHeader] looks at. */
internal const val AUDIO_HEADER_BYTES = 12

/**
 * The type of a downloaded copy, from how the file begins: Android names a download `.m4b`
 * whatever it holds. Null if the start isn't one of the known formats.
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

/** The names a file of [type] (from [audioTypeOfHeader]) can end in, the usual one first. */
internal fun audioExtensionsOf(type: String): List<String> = AUDIO_EXTENSIONS[type].orEmpty()

internal val ALL_AUDIO_EXTENSIONS: List<String> get() = AUDIO_EXTENSIONS.values.flatten()

private val AUDIO_EXTENSIONS = mapOf(
    "audio/mp4" to listOf("m4b", "m4a", "mp4"),
    "audio/mpeg" to listOf("mp3"),
    "audio/aac" to listOf("aac"),
    "audio/flac" to listOf("flac"),
    "audio/ogg" to listOf("ogg", "oga", "opus"),
    "audio/wav" to listOf("wav"),
)
