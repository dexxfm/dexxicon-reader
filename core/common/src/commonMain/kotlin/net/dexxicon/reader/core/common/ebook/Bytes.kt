package net.dexxicon.reader.core.common.ebook

/** Big-endian reads that never throw: a read past the end gives 0, as a damaged file can ask for one. */
internal fun ByteArray.u8(at: Int): Int = if (at in indices) this[at].toInt() and 0xFF else 0

internal fun ByteArray.u16(at: Int): Int = (u8(at) shl 8) or u8(at + 1)

internal fun ByteArray.u32(at: Int): Long =
    (u8(at).toLong() shl 24) or (u8(at + 1).toLong() shl 16) or (u8(at + 2).toLong() shl 8) or u8(at + 3).toLong()

/** [u32] as an Int, for offsets and counts; 0xFFFFFFFF (the format's "none") comes back as -1. */
internal fun ByteArray.i32(at: Int): Int = u32(at).toInt()

/** The bytes from [from] to [to], clamped to the array. */
internal fun ByteArray.slice(from: Int, to: Int): ByteArray {
    val start = from.coerceIn(0, size)
    val end = to.coerceIn(start, size)
    return copyOfRange(start, end)
}

/** Latin-1: one char per byte, so regular expressions can find byte offsets. */
internal fun ByteArray.latin1(from: Int = 0, to: Int = size): String {
    val chars = CharArray((to - from).coerceAtLeast(0))
    for (i in chars.indices) chars[i] = (this[from + i].toInt() and 0xFF).toChar()
    return chars.concatToString()
}

internal fun String.ascii(): ByteArray = ByteArray(length) { this[it].code.toByte() }

/** A growable byte buffer. */
internal class ByteBuilder(capacity: Int = 1024) {
    private var bytes = ByteArray(capacity.coerceAtLeast(16))
    var size = 0
        private set

    private fun ensure(extra: Int) {
        if (size + extra <= bytes.size) return
        var next = bytes.size * 2
        while (next < size + extra) next *= 2
        bytes = bytes.copyOf(next)
    }

    fun add(byte: Int) {
        ensure(1)
        bytes[size++] = byte.toByte()
    }

    fun add(source: ByteArray, from: Int = 0, to: Int = source.size) {
        val length = to - from
        if (length <= 0) return
        ensure(length)
        source.copyInto(bytes, size, from, to)
        size += length
    }

    /** Copies [length] bytes from [distance] back, one at a time, so the copy may overlap itself. */
    fun copyBack(distance: Int, length: Int) {
        if (distance <= 0 || distance > size) throw EbookException.Damaged("bad back-reference")
        ensure(length)
        var from = size - distance
        repeat(length) { bytes[size++] = bytes[from++] }
    }

    fun u16(value: Int) {
        add(value shr 8)
        add(value)
    }

    fun u32(value: Long) {
        add((value shr 24).toInt())
        add((value shr 16).toInt())
        add((value shr 8).toInt())
        add(value.toInt())
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)
}
