package net.dexxicon.reader.core.data.webdav

import okio.Buffer
import okio.Inflater
import okio.InflaterSource
import okio.buffer

/** issue #616 — reads [length] bytes of a remote file from [offset] (fewer at its end). */
fun interface RangeReader {
    suspend fun read(offset: Long, length: Int): ByteArray
}

/**
 * issue #616 — a ZIP archive (EPUB, CBZ) on a server, read a few byte ranges at a time: the
 * central directory at the end, then only the entries wanted. A book's details come from two or
 * three small reads instead of downloading the whole file. ZIP64 offsets are followed.
 */
class RemoteZip private constructor(
    private val reader: RangeReader,
    val entries: List<Entry>,
) {
    data class Entry(
        val name: String,
        val method: Int,
        val compressedSize: Long,
        val size: Long,
        val localHeaderOffset: Long,
    )

    fun entry(name: String): Entry? = entries.firstOrNull { it.name == name }
        ?: entries.firstOrNull { it.name.equals(name, ignoreCase = true) }

    /** [entry]'s contents, or null when it's bigger than [maxBytes] or can't be read. */
    suspend fun read(entry: Entry, maxBytes: Long = DEFAULT_MAX_ENTRY): ByteArray? {
        if (entry.size > maxBytes || entry.compressedSize > maxBytes) return null
        if (entry.method != STORED && entry.method != DEFLATED) return null
        // One read for the local header and data together; the local header's own name and
        // extra lengths may differ from the central directory's, so leave room for that.
        val guess = LOCAL_HEADER + entry.name.encodeToByteArray().size + 512 + entry.compressedSize
        var bytes = reader.read(entry.localHeaderOffset, guess.toInt())
        if (bytes.size < LOCAL_HEADER || u32(bytes, 0) != LOCAL_SIG) return null
        val dataStart = LOCAL_HEADER + u16(bytes, 26) + u16(bytes, 28)
        val dataEnd = dataStart + entry.compressedSize
        if (dataEnd > bytes.size) {
            val rest = reader.read(entry.localHeaderOffset + bytes.size, (dataEnd - bytes.size).toInt())
            bytes += rest
            if (dataEnd > bytes.size) return null
        }
        val data = bytes.copyOfRange(dataStart, dataEnd.toInt())
        return when (entry.method) {
            STORED -> data
            else -> inflate(data, maxBytes)
        }
    }

    companion object {
        const val STORED = 0
        const val DEFLATED = 8
        const val DEFAULT_MAX_ENTRY = 8L * 1024 * 1024
        private const val LOCAL_HEADER = 30
        private const val LOCAL_SIG = 0x04034b50L
        private const val CENTRAL_SIG = 0x02014b50L
        private const val END_SIG = 0x06054b50L
        private const val ZIP64_LOCATOR_SIG = 0x07064b50L
        private const val ZIP64_END_SIG = 0x06064b50L
        private const val TAIL = 64 * 1024 + 22
        private const val MAX_DIRECTORY = 16 * 1024 * 1024

        /** Opens the archive of [size] bytes, or null when it isn't a ZIP. */
        suspend fun open(reader: RangeReader, size: Long): RemoteZip? {
            if (size < 22) return null
            val tailLength = minOf(size, TAIL.toLong()).toInt()
            val tailStart = size - tailLength
            val tail = reader.read(tailStart, tailLength)
            val end = (tail.size - 22 downTo 0).firstOrNull { u32(tail, it) == END_SIG } ?: return null
            var count = u16(tail, end + 10).toLong()
            var dirSize = u32(tail, end + 12)
            var dirOffset = u32(tail, end + 16)
            if (dirOffset == 0xFFFFFFFFL || dirSize == 0xFFFFFFFFL || count == 0xFFFFL) {
                // ZIP64: a locator just before the end record points at the ZIP64 end record.
                val loc = end - 20
                if (loc < 0 || u32(tail, loc) != ZIP64_LOCATOR_SIG) return null
                val recordOffset = u64(tail, loc + 8)
                val record = reader.read(recordOffset, 56)
                if (record.size < 56 || u32(record, 0) != ZIP64_END_SIG) return null
                count = u64(record, 32)
                dirSize = u64(record, 40)
                dirOffset = u64(record, 48)
            }
            if (dirSize <= 0 || dirSize > MAX_DIRECTORY || dirOffset + dirSize > size) return null
            val directory = if (dirOffset >= tailStart) {
                val from = (dirOffset - tailStart).toInt()
                tail.copyOfRange(from, minOf(tail.size, from + dirSize.toInt()))
            } else {
                reader.read(dirOffset, dirSize.toInt())
            }
            return RemoteZip(reader, parseDirectory(directory, count))
        }

        internal fun parseDirectory(dir: ByteArray, count: Long): List<Entry> {
            val out = ArrayList<Entry>()
            var p = 0
            while (p + 46 <= dir.size && u32(dir, p) == CENTRAL_SIG && out.size < count) {
                val method = u16(dir, p + 10)
                var compressed = u32(dir, p + 20)
                var size = u32(dir, p + 24)
                val nameLength = u16(dir, p + 28)
                val extraLength = u16(dir, p + 30)
                val commentLength = u16(dir, p + 32)
                var offset = u32(dir, p + 42)
                if (p + 46 + nameLength > dir.size) break
                val name = dir.copyOfRange(p + 46, p + 46 + nameLength).decodeToString()
                // ZIP64 extra field: the 8-byte values, in this order, for each field that overflowed.
                var e = p + 46 + nameLength
                val extraEnd = minOf(dir.size, e + extraLength)
                while (e + 4 <= extraEnd) {
                    val id = u16(dir, e)
                    val len = u16(dir, e + 2)
                    if (id == 1) {
                        var q = e + 4
                        if (size == 0xFFFFFFFFL && q + 8 <= extraEnd) { size = u64(dir, q); q += 8 }
                        if (compressed == 0xFFFFFFFFL && q + 8 <= extraEnd) { compressed = u64(dir, q); q += 8 }
                        if (offset == 0xFFFFFFFFL && q + 8 <= extraEnd) { offset = u64(dir, q) }
                    }
                    e += 4 + len
                }
                if (!name.endsWith("/")) out += Entry(name, method, compressed, size, offset)
                p += 46 + nameLength + extraLength + commentLength
            }
            return out
        }

        internal fun inflate(data: ByteArray, maxBytes: Long): ByteArray? = runCatching {
            val source = InflaterSource(Buffer().write(data), Inflater(true)).buffer()
            val out = Buffer()
            while (out.size <= maxBytes && source.read(out, 64 * 1024) != -1L) Unit
            if (out.size > maxBytes) null else out.readByteArray()
        }.getOrNull()

        private fun u16(b: ByteArray, i: Int): Int = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)

        private fun u32(b: ByteArray, i: Int): Long =
            if (i < 0 || i + 4 > b.size) -1L
            else (u16(b, i).toLong()) or (u16(b, i + 2).toLong() shl 16)

        private fun u64(b: ByteArray, i: Int): Long = u32(b, i) or (u32(b, i + 4) shl 32)
    }
}
