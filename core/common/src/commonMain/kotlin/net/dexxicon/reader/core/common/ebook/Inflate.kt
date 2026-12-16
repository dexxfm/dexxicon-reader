package net.dexxicon.reader.core.common.ebook

/**
 * issue #620 — DEFLATE decompression (RFC 1951) in common code, for an FB2 in a ZIP (`.fb2.zip`)
 * and for KF8's zlib-compressed embedded fonts. Kotlin's common library has none, and the two
 * platforms' own (java.util.zip, Apple's zlib) would make the converter behave differently per
 * platform; this one is small and is checked against java.util.zip in the tests.
 */
internal object Inflate {
    /** A zlib stream (2-byte header, DEFLATE data, Adler-32), as KF8 fonts are compressed. */
    fun zlib(data: ByteArray): ByteArray {
        if (data.size < 2 || (data[0].toInt() and 0x0F) != 8) throw EbookException.Damaged("not zlib data")
        return raw(data, 2)
    }

    /** Raw DEFLATE data starting at [offset]. */
    fun raw(data: ByteArray, offset: Int = 0, sizeHint: Int = data.size * 3): ByteArray {
        val input = BitReader(data, offset)
        val out = ByteBuilder(sizeHint.coerceIn(64, 64 * 1024 * 1024))
        while (true) {
            val last = input.bits(1) == 1
            when (input.bits(2)) {
                0 -> stored(input, out)
                1 -> block(input, out, FIXED_LITERALS, FIXED_DISTANCES)
                2 -> {
                    val (literals, distances) = dynamicTables(input)
                    block(input, out, literals, distances)
                }
                else -> throw EbookException.Damaged("bad deflate block")
            }
            if (last) return out.toByteArray()
        }
    }

    private class BitReader(val data: ByteArray, var pos: Int) {
        private var buffer = 0
        private var count = 0

        fun bits(n: Int): Int {
            while (count < n) {
                if (pos >= data.size) throw EbookException.Damaged("deflate data ends early")
                buffer = buffer or ((data[pos++].toInt() and 0xFF) shl count)
                count += 8
            }
            val value = buffer and ((1 shl n) - 1)
            buffer = buffer ushr n
            count -= n
            return value
        }

        fun alignToByte() {
            buffer = 0
            count = 0
        }
    }

    /** A canonical Huffman code as counts per length and symbols in code order (as in zlib's puff). */
    private class Huffman(lengths: IntArray) {
        val counts = IntArray(16)
        val symbols = IntArray(lengths.size)

        init {
            for (len in lengths) counts[len]++
            counts[0] = 0
            val offsets = IntArray(16)
            for (len in 1 until 15) offsets[len + 1] = offsets[len] + counts[len]
            for (symbol in lengths.indices) if (lengths[symbol] != 0) symbols[offsets[lengths[symbol]]++] = symbol
        }

        fun decode(input: BitReader): Int {
            var code = 0
            var first = 0
            var index = 0
            for (len in 1..15) {
                code = code or input.bits(1)
                val count = counts[len]
                if (code - count < first) return symbols[index + (code - first)]
                index += count
                first += count
                first = first shl 1
                code = code shl 1
            }
            throw EbookException.Damaged("bad deflate code")
        }
    }

    private fun stored(input: BitReader, out: ByteBuilder) {
        input.alignToByte()
        val data = input.data
        var p = input.pos
        if (p + 4 > data.size) throw EbookException.Damaged("deflate data ends early")
        val len = data.u8(p) or (data.u8(p + 1) shl 8)
        p += 4
        if (p + len > data.size) throw EbookException.Damaged("deflate data ends early")
        out.add(data, p, p + len)
        input.pos = p + len
    }

    private fun block(input: BitReader, out: ByteBuilder, literals: Huffman, distances: Huffman) {
        while (true) {
            val symbol = literals.decode(input)
            when {
                symbol < 256 -> out.add(symbol)
                symbol == 256 -> return
                else -> {
                    val s = symbol - 257
                    if (s >= 29) throw EbookException.Damaged("bad deflate length")
                    val length = LENGTH_BASE[s] + input.bits(LENGTH_EXTRA[s])
                    val d = distances.decode(input)
                    if (d >= 30) throw EbookException.Damaged("bad deflate distance")
                    val distance = DIST_BASE[d] + input.bits(DIST_EXTRA[d])
                    out.copyBack(distance, length)
                }
            }
        }
    }

    private fun dynamicTables(input: BitReader): Pair<Huffman, Huffman> {
        val nlen = input.bits(5) + 257
        val ndist = input.bits(5) + 1
        val ncode = input.bits(4) + 4
        if (nlen > 286 || ndist > 30) throw EbookException.Damaged("bad deflate table")
        val codeLengths = IntArray(19)
        for (i in 0 until ncode) codeLengths[CODE_ORDER[i]] = input.bits(3)
        val lencode = Huffman(codeLengths)
        val lengths = IntArray(nlen + ndist)
        var index = 0
        while (index < nlen + ndist) {
            val symbol = lencode.decode(input)
            if (symbol < 16) {
                lengths[index++] = symbol
            } else {
                var repeat: Int
                var value = 0
                when (symbol) {
                    16 -> {
                        if (index == 0) throw EbookException.Damaged("bad deflate table")
                        value = lengths[index - 1]
                        repeat = 3 + input.bits(2)
                    }
                    17 -> repeat = 3 + input.bits(3)
                    else -> repeat = 11 + input.bits(7)
                }
                if (index + repeat > nlen + ndist) throw EbookException.Damaged("bad deflate table")
                while (repeat-- > 0) lengths[index++] = value
            }
        }
        return Huffman(lengths.copyOfRange(0, nlen)) to Huffman(lengths.copyOfRange(nlen, nlen + ndist))
    }

    private val CODE_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
    private val LENGTH_BASE = intArrayOf(
        3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258,
    )
    private val LENGTH_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
    private val DIST_BASE = intArrayOf(
        1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769,
        1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
    )
    private val DIST_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)

    private val FIXED_LITERALS = Huffman(IntArray(288) { if (it < 144) 8 else if (it < 256) 9 else if (it < 280) 7 else 8 })
    private val FIXED_DISTANCES = Huffman(IntArray(30) { 5 })
}

/** issue #620 — the entries of a ZIP file, read from its central directory (for `.fb2.zip`). */
internal object ZipReader {
    class Entry(val name: String, val method: Int, val compressedSize: Int, val size: Int, val localHeader: Int)

    fun isZip(data: ByteArray): Boolean = data.size > 4 && data.u8(0) == 0x50 && data.u8(1) == 0x4B && data.u8(2) == 3 && data.u8(3) == 4

    fun entries(data: ByteArray): List<Entry> {
        var end = data.size - 22
        val stop = (data.size - 22 - 65_535).coerceAtLeast(0)
        while (end >= stop && !(data.u8(end) == 0x50 && data.u8(end + 1) == 0x4B && data.u8(end + 2) == 5 && data.u8(end + 3) == 6)) end--
        if (end < stop) throw EbookException.Damaged("no ZIP directory")
        val count = le16(data, end + 10)
        var p = le32(data, end + 16)
        val entries = ArrayList<Entry>(count)
        repeat(count) {
            if (le32(data, p) != 0x02014B50) throw EbookException.Damaged("bad ZIP directory")
            val method = le16(data, p + 10)
            val compressed = le32(data, p + 20)
            val size = le32(data, p + 24)
            val nameLength = le16(data, p + 28)
            val extra = le16(data, p + 30)
            val comment = le16(data, p + 32)
            val local = le32(data, p + 42)
            val name = data.decodeToString(p + 46, (p + 46 + nameLength).coerceAtMost(data.size))
            entries += Entry(name, method, compressed, size, local)
            p += 46 + nameLength + extra + comment
        }
        return entries
    }

    fun read(data: ByteArray, entry: Entry): ByteArray {
        val p = entry.localHeader
        if (le32(data, p) != 0x04034B50) throw EbookException.Damaged("bad ZIP entry")
        val start = p + 30 + le16(data, p + 26) + le16(data, p + 28)
        return when (entry.method) {
            0 -> data.slice(start, start + entry.size)
            8 -> Inflate.raw(data, start, entry.size)
            else -> throw EbookException.Unsupported("ZIP compression ${entry.method}")
        }
    }

    private fun le16(d: ByteArray, at: Int) = d.u8(at) or (d.u8(at + 1) shl 8)
    private fun le32(d: ByteArray, at: Int) = le16(d, at) or (le16(d, at + 2) shl 16)
}

/** CRC-32 (the ZIP one), for the EPUB writer. */
internal object Crc32 {
    private val table = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    fun of(data: ByteArray): Long {
        var c = -1
        for (b in data) c = table[(c xor b.toInt()) and 0xFF] xor (c ushr 8)
        return (c.inv().toLong() and 0xFFFFFFFFL)
    }
}
