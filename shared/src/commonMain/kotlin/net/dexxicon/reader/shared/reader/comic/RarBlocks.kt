package net.dexxicon.reader.shared.reader.comic

/**
 * issue #923 — where the pages of a CBR (RAR) are, read from the few bytes at the head of each of its
 * blocks. iOS needs it for a comic still on its server: the RAR library there only reads files, so
 * the parts it will want are put in place first (Android's reads from anywhere by itself).
 *
 * An archive is a signature, then blocks: one about the archive, one for each file (its header, then
 * the packed file) and some extras. Each block says how long it is, which is all that's read here.
 */
data class RarBlock(
    val kind: RarBlockKind,
    /** The block's header, which is where a file's packed data starts. */
    val headerSize: Long,
    /** What follows the header: a file's packed data. */
    val dataSize: Long,
) {
    val size: Long get() = headerSize + dataSize
}

enum class RarBlockKind { FILE, END, OTHER }

object RarBlocks {
    /** Enough of a block to read it: a header holds little beyond the file's name. */
    const val HEAD_BYTES = 4096

    /** How long the signature [head] starts with is, or 0 when this isn't a RAR. */
    fun signatureSize(head: ByteArray): Int = when {
        head.size < 8 || RAR.indices.any { head[it] != RAR[it] } -> 0
        head[6].toInt() == 0 -> 7
        head[6].toInt() == 1 && head[7].toInt() == 0 -> 8
        else -> 0
    }

    /**
     * The block that [head] starts with, in an archive whose signature is [signatureSize] long. Null
     * when it can't be followed: damaged, or its headers are encrypted.
     */
    fun block(head: ByteArray, signatureSize: Int): RarBlock? {
        val bytes = Bytes(head)
        val block = if (signatureSize == 7) rar4(bytes) else rar5(bytes)
        return block?.takeIf { !bytes.ranOut && it.dataSize >= 0 }
    }

    /** checksum (2), type (1), flags (2), header size (2), then the data's size (4) when there is any. */
    private fun rar4(bytes: Bytes): RarBlock? {
        bytes.skip(2)
        val type = bytes.little(1).toInt()
        val flags = bytes.little(2).toInt()
        val headerSize = bytes.little(2)
        if (headerSize < 7 || type !in 0x72..0x7B) return null
        if (type == 0x73 && flags and 0x0080 != 0) return null // encrypted headers
        val isFile = type == 0x74
        var dataSize = if (flags and 0x8000 != 0 || isFile) bytes.little(4) else 0
        // Over 4 GB: the rest of the size comes after the fixed part of the header.
        if ((isFile || type == 0x7A) && flags and 0x0100 != 0) {
            bytes.skip(32 - 11)
            dataSize += bytes.little(4) shl 32
        }
        val kind = if (isFile) RarBlockKind.FILE else if (type == 0x7B) RarBlockKind.END else RarBlockKind.OTHER
        return RarBlock(kind, headerSize, dataSize)
    }

    /** checksum (4), then numbers of any length: header size, type, flags, extras' size, data's size. */
    private fun rar5(bytes: Bytes): RarBlock? {
        bytes.skip(4)
        val rest = bytes.number()
        val headerSize = bytes.at + rest
        val type = bytes.number().toInt()
        val flags = bytes.number().toInt()
        if (rest <= 0 || type !in 1..5 || type == 4) return null // 4: encrypted headers
        if (flags and 0x01 != 0) bytes.number()
        val dataSize = if (flags and 0x02 != 0) bytes.number() else 0
        val kind = if (type == 2) RarBlockKind.FILE else if (type == 5) RarBlockKind.END else RarBlockKind.OTHER
        return RarBlock(kind, headerSize, dataSize)
    }

    private class Bytes(private val bytes: ByteArray) {
        var at = 0
            private set
        var ranOut = false
            private set

        fun skip(count: Int) {
            at += count
        }

        private fun next(): Long {
            val value = bytes.getOrNull(at++)
            if (value == null) ranOut = true
            return (value?.toLong() ?: 0) and 0xFF
        }

        fun little(count: Int): Long = (0 until count).fold(0L) { sum, i -> sum or (next() shl (8 * i)) }

        /** Seven bits to a byte, the smallest first; the top bit says there's more. */
        fun number(): Long {
            var value = 0L
            for (shift in 0..63 step 7) {
                val byte = next()
                value = value or ((byte and 0x7F) shl shift)
                if (byte and 0x80 == 0L) break
            }
            return value
        }
    }

    private val RAR = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07)
}
