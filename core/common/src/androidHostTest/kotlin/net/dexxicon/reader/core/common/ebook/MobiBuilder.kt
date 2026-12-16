package net.dexxicon.reader.core.common.ebook

import java.io.ByteArrayOutputStream

/** Builds small MOBI 6 files for tests: PalmDOC header, MOBI header, EXTH, text and extra records. */
internal class MobiBuilder(
    private val textRecords: List<ByteArray>,
    private val textLength: Int,
    private val compression: Int,
    private val extraRecords: List<ByteArray> = emptyList(),
    private val huffRecord: Int = -1,
    private val huffCount: Int = 0,
    private val encryption: Int = 0,
    private val drmCount: Int = 0,
    private val title: String = "Built Book",
    private val exth: Map<Int, ByteArray> = mapOf(503 to "Built Book".toByteArray(), 100 to "Test Writer".toByteArray()),
) {
    fun build(): ByteArray {
        val records = listOf(record0()) + textRecords + extraRecords
        val headerSize = 78 + records.size * 8 + 2
        val out = ByteArrayOutputStream()
        val name = ByteArray(32).also { "built".toByteArray().copyInto(it) }
        out.write(name)
        out.write(ByteArray(28)) // attributes, version, dates, ids
        out.write("BOOKMOBI".toByteArray())
        out.write(ByteArray(8)) // uid seed, next record list
        out.write(byteArrayOf((records.size shr 8).toByte(), records.size.toByte()))
        var offset = headerSize
        records.forEachIndexed { i, r ->
            out.write(be32(offset.toLong()))
            out.write(be32((i * 2).toLong()))
            offset += r.size
        }
        out.write(ByteArray(2))
        records.forEach(out::write)
        return out.toByteArray()
    }

    private fun record0(): ByteArray {
        val headerLength = 232
        val exthBytes = ByteArrayOutputStream().apply {
            write("EXTH".toByteArray())
            val body = ByteArrayOutputStream()
            for ((type, value) in exth) {
                body.write(be32(type.toLong()))
                body.write(be32((value.size + 8).toLong()))
                body.write(value)
            }
            val b = body.toByteArray()
            write(be32((12 + b.size).toLong()))
            write(be32(exth.size.toLong()))
            write(b)
        }.toByteArray()
        val titleBytes = title.toByteArray()
        val r = ByteArray(16 + headerLength + exthBytes.size + titleBytes.size + 4)
        fun u16(at: Int, v: Int) {
            r[at] = (v shr 8).toByte()
            r[at + 1] = v.toByte()
        }
        fun u32(at: Int, v: Long) = be32(v).copyInto(r, at)
        u16(0, compression)
        u32(4, textLength.toLong())
        u16(8, textRecords.size)
        u16(10, 4096)
        u16(12, encryption)
        "MOBI".toByteArray().copyInto(r, 16)
        for (at in 24 until 16 + headerLength step 4) u32(at, 0xFFFFFFFFL)
        u32(20, headerLength.toLong())
        u32(24, 2)
        u32(28, 65001)
        u32(32, 4242)
        u32(36, 6)
        u32(84, (16 + headerLength + exthBytes.size).toLong())
        u32(88, titleBytes.size.toLong())
        u32(92, 9) // English
        u32(108, if (extraRecords.isEmpty()) 0xFFFFFFFFL else (1 + textRecords.size).toLong())
        u32(112, if (huffRecord < 0) 0 else huffRecord.toLong())
        u32(116, huffCount.toLong())
        u32(128, 0x40)
        u32(168, if (drmCount > 0) 300 else 0xFFFFFFFFL)
        u32(172, drmCount.toLong())
        u32(176, 0)
        u32(180, 0)
        u32(240, 0) // no trailing entries
        u32(244, 0xFFFFFFFFL) // no NCX
        exthBytes.copyInto(r, 16 + headerLength)
        titleBytes.copyInto(r, 16 + headerLength + exthBytes.size)
        return r
    }

    companion object {
        fun be32(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

        /** A plain PalmDOC-compressed MOBI 6 of [html], in 4096-byte records. */
        fun palmDoc(html: String, encryption: Int = 0, drmCount: Int = 0): ByteArray {
            val bytes = html.toByteArray()
            val records = bytes.toList().chunked(4096).map { PalmDocEncoder.compress(it.toByteArray()) }
            return MobiBuilder(records, bytes.size, 2, encryption = encryption, drmCount = drmCount).build()
        }
    }
}

/** A simple PalmDOC (LZ77) compressor, the inverse of [PalmDoc.decompress], for tests. */
internal object PalmDocEncoder {
    fun compress(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < input.size) {
            var bestLen = 0
            var bestDist = 0
            val windowStart = maxOf(0, i - 2047)
            for (j in windowStart until i) {
                var len = 0
                while (len < 10 && i + len < input.size && input[j + len] == input[i + len]) len++
                if (len > bestLen) {
                    bestLen = len
                    bestDist = i - j
                }
            }
            val c = input[i].toInt() and 0xFF
            if (bestLen >= 3) {
                val pair = 0x8000 or (bestDist shl 3) or (bestLen - 3)
                out.write(pair shr 8)
                out.write(pair and 0xFF)
                i += bestLen
            } else if (c == 0x20 && i + 1 < input.size && (input[i + 1].toInt() and 0xFF) in 0x40..0x7F) {
                out.write((input[i + 1].toInt() and 0xFF) xor 0x80)
                i += 2
            } else if (c in 0x01..0x08 || c >= 0x80) {
                val end = minOf(i + 8, input.size)
                var k = i
                while (k < end && (input[k].toInt() and 0xFF).let { it in 0x01..0x08 || it >= 0x80 }) k++
                out.write(k - i)
                out.write(input, i, k - i)
                i = k
            } else {
                out.write(c)
                i++
            }
        }
        return out.toByteArray()
    }
}
