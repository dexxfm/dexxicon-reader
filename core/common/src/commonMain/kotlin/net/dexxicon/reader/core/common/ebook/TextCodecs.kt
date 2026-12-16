package net.dexxicon.reader.core.common.ebook

/**
 * issue #620 — text in the encodings ebooks use: UTF-8, UTF-16 and the single-byte code pages
 * (windows-1251 for most Russian FB2 files, windows-1252 for older MOBI files, …). Kotlin's
 * common library only decodes UTF-8, so the code pages are tables ([SingleByteTables]).
 */
internal object TextCodecs {
    /** Whether [name] is an encoding this can decode. */
    fun isKnown(name: String): Boolean = canonical(name) != null

    /** [bytes] from [from] to [to] as text in [name]; an unknown encoding is read as UTF-8. */
    fun decode(bytes: ByteArray, name: String?, from: Int = 0, to: Int = bytes.size): String =
        when (val key = name?.let(::canonical) ?: "utf-8") {
            "utf-8" -> bytes.decodeToString(from, to)
            "utf-16le" -> utf16(bytes, from, to, littleEndian = true)
            "utf-16be" -> utf16(bytes, from, to, littleEndian = false)
            else -> singleByte(bytes, from, to, SingleByteTables.tables.getValue(key))
        }

    private fun canonical(name: String): String? {
        val n = name.trim().lowercase().replace('_', '-')
        return when {
            n == "utf-8" || n == "utf8" || n == "unicode-1-1-utf-8" -> "utf-8"
            n == "utf-16le" || n == "utf-16" || n == "unicode" -> "utf-16le"
            n == "utf-16be" -> "utf-16be"
            n == "us-ascii" || n == "ascii" -> "windows-1252"
            n in SingleByteTables.tables -> n
            else -> SingleByteTables.aliases[n] ?: SingleByteTables.aliases[n.replace("-", "")]
        }
    }

    private fun singleByte(bytes: ByteArray, from: Int, to: Int, upper: String): String {
        val chars = CharArray(to - from)
        for (i in chars.indices) {
            val b = bytes[from + i].toInt() and 0xFF
            chars[i] = if (b < 0x80) b.toChar() else upper[b - 0x80]
        }
        return chars.concatToString()
    }

    private fun utf16(bytes: ByteArray, from: Int, to: Int, littleEndian: Boolean): String {
        val sb = StringBuilder((to - from) / 2)
        var i = from
        while (i + 1 < to) {
            val a = bytes[i].toInt() and 0xFF
            val b = bytes[i + 1].toInt() and 0xFF
            sb.append((if (littleEndian) (b shl 8) or a else (a shl 8) or b).toChar())
            i += 2
        }
        return sb.toString()
    }
}
