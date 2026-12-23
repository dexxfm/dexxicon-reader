package net.dexxicon.reader.core.common.ebook

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

// A new decoder reports bytes its charset doesn't have rather than guessing at them.
internal actual fun decodeCharset(bytes: ByteArray, charset: String): String? = try {
    Charset.forName(wideCharset(charset)).newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    null
} catch (_: IllegalArgumentException) {
    null
}
