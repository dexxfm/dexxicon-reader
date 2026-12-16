package net.dexxicon.reader.core.common.ebook

/*
 * issue #620 — reading Mobipocket files (MOBI 6, KF8/AZW3 and the two combined). The record
 * layout, header fields, Huffman/CDIC and index (INDX/TAGX/CNCX) decoding follow foliate-js's
 * mobi.js (https://github.com/johnfactotum/foliate-js, MIT licence, see docs/licenses/), ported
 * to Kotlin. Nothing here decrypts anything: a copy-protected file is refused ([MobiHeader.isProtected]).
 */

/** A Palm database: the container MOBI files use, a list of records. */
internal class Pdb(val data: ByteArray) {
    val type: String = data.latin1(60, 68.coerceAtMost(data.size).coerceAtLeast(60))
    val count: Int = data.u16(76)
    private val starts = IntArray(count) { data.i32(78 + 8 * it) }

    init {
        if (data.size < 78 + 8 * count || count == 0) throw EbookException.Damaged("not a Palm database")
    }

    fun start(index: Int): Int = starts.getOrElse(index) { data.size }

    fun end(index: Int): Int = if (index + 1 < count) starts[index + 1] else data.size

    /** Record [index]; empty when the file doesn't have it. */
    fun record(index: Int): ByteArray {
        if (index !in 0 until count) return ByteArray(0)
        val s = start(index)
        val e = end(index)
        if (s < 0 || e < s || e > data.size) throw EbookException.Damaged("bad record $index")
        return data.copyOfRange(s, e)
    }

    fun magic(index: Int): String {
        if (index !in 0 until count) return ""
        val s = start(index)
        return if (s in 0..data.size - 4) data.latin1(s, s + 4) else ""
    }
}

/** EXTH metadata from a MOBI header. */
internal class Exth(
    val strings: Map<Int, List<String>>,
    val numbers: Map<Int, Long>,
) {
    fun string(type: Int): String? = strings[type]?.firstOrNull()?.takeIf { it.isNotBlank() }
    fun all(type: Int): List<String> = strings[type].orEmpty().filter { it.isNotBlank() }
    fun number(type: Int): Long? = numbers[type]?.takeIf { it != 0xFFFFFFFFL }

    companion object {
        private val NUMERIC = setOf(115, 116, 121, 125, 131, 201, 202, 203)

        fun parse(bytes: ByteArray, at: Int, encoding: String): Exth? {
            if (bytes.latin1(at, (at + 4).coerceAtMost(bytes.size)) != "EXTH") return null
            val count = bytes.i32(at + 8)
            val strings = HashMap<Int, MutableList<String>>()
            val numbers = HashMap<Int, Long>()
            var p = at + 12
            repeat(count.coerceIn(0, 10_000)) {
                val type = bytes.i32(p)
                val length = bytes.i32(p + 4)
                if (length < 8 || p + length > bytes.size) return Exth(strings, numbers)
                if (type in NUMERIC && length >= 12) {
                    numbers[type] = bytes.u32(p + 8)
                } else {
                    strings.getOrPut(type) { ArrayList() } += TextCodecs.decode(bytes, encoding, p + 8, p + length)
                }
                p += length
            }
            return Exth(strings, numbers)
        }
    }
}

/** The PalmDOC + MOBI header at the start of a MOBI (or KF8) part, record 0 of that part. */
internal class MobiHeader(val record: ByteArray) {
    val compression = record.u16(0)
    val textLength = record.u32(4)
    val textRecordCount = record.u16(8)
    val encryption = record.u16(12)
    val hasMobi = record.latin1(16, 20.coerceAtMost(record.size).coerceAtLeast(16)) == "MOBI"
    private val headerLength = if (hasMobi) record.i32(20) else 0
    private fun field(at: Int): Long = if (hasMobi && at + 4 <= 16 + headerLength) record.u32(at) else 0xFFFFFFFFL
    private fun index(at: Int): Int = field(at).let { if (it == 0xFFFFFFFFL || it == 0L) -1 else it.toInt() }

    val encoding: String = when (if (hasMobi) record.i32(28) else 1252) {
        65001 -> "utf-8"
        else -> "windows-1252"
    }
    val uid = field(32)
    val version = if (hasMobi) record.i32(36) else 0
    val resourceStart = index(108)
    val huffRecord = index(112)
    val huffCount = field(116).toInt()
    private val drmOffset = field(168)
    private val drmCount = field(172)
    val trailingFlags = if (hasMobi && headerLength >= 0xE4) record.u16(242) else 0
    val ncxIndex = index(244)
    val fdst = index(192)
    val fragIndex = index(248)
    val skelIndex = index(252)
    val guideIndex = index(260)

    val exth: Exth? = if (hasMobi && field(128) != 0xFFFFFFFFL && (field(128) and 0x40L) != 0L) {
        Exth.parse(record, 16 + headerLength, encoding)
    } else null

    val fullName: String? = run {
        val offset = field(84).toInt()
        val length = field(88).toInt()
        if (!hasMobi || offset <= 0 || length <= 0 || offset + length > record.size) null
        else TextCodecs.decode(record, encoding, offset, offset + length)
    }

    /** A language tag from the header's Windows locale code, e.g. `en` or `de-AT`. */
    val language: String? = if (!hasMobi) null else run {
        val lang = record.u8(95)
        val region = record.u8(94) shr 2
        MobiLanguages.tag(lang, region)
    }

    /** Copy protection: an encryption type, or DRM records named in the header. */
    val isProtected: Boolean
        get() = encryption != 0 || (drmCount != 0xFFFFFFFFL && drmCount > 0 && drmOffset != 0xFFFFFFFFL)
}

/** The text records of one part, decompressed and joined. */
internal object MobiText {
    fun read(pdb: Pdb, header: MobiHeader, partStart: Int): ByteArray {
        val decompress: (ByteArray) -> ByteArray = when (header.compression) {
            1 -> { r -> r }
            2 -> PalmDoc::decompress
            17480 -> HuffCdic(pdb, partStart + header.huffRecord, header.huffCount)::decompress
            else -> throw EbookException.Unsupported("compression ${header.compression}")
        }
        val out = ByteBuilder((header.textLength.coerceIn(1024, 256L * 1024 * 1024)).toInt())
        for (i in 1..header.textRecordCount) {
            val record = pdb.record(partStart + i)
            val trimmed = stripTrailing(record, header.trailingFlags)
            out.add(decompress(trimmed))
        }
        return out.toByteArray()
    }

    /** Removes the extra data a text record may carry at its end ("trailing entries"). */
    fun stripTrailing(record: ByteArray, flags: Int): ByteArray {
        var end = record.size
        var f = flags shr 1
        while (f != 0) {
            if (f and 1 != 0) {
                // A backward variable-length size: the byte with its top bit set starts it.
                var value = 0
                var shift = 0
                for (k in 0 until 4) {
                    val b = record.u8(end - 1 - k)
                    value = value or ((b and 0x7F) shl shift)
                    shift += 7
                    if (b and 0x80 != 0) break
                }
                end -= value
            }
            f = f shr 1
        }
        if (flags and 1 != 0 && end > 0) end -= (record.u8(end - 1) and 0x3) + 1
        return if (end == record.size) record else record.copyOfRange(0, end.coerceIn(0, record.size))
    }
}

/** PalmDOC's LZ77 compression (compression type 2). */
internal object PalmDoc {
    fun decompress(data: ByteArray): ByteArray {
        val out = ByteBuilder(4096 + data.size)
        var i = 0
        while (i < data.size) {
            val c = data[i++].toInt() and 0xFF
            when {
                c == 0 || c in 0x09..0x7F -> out.add(c)
                c <= 0x08 -> {
                    val end = (i + c).coerceAtMost(data.size)
                    out.add(data, i, end)
                    i = end
                }
                c <= 0xBF -> {
                    if (i >= data.size) break
                    val pair = (c shl 8) or (data[i++].toInt() and 0xFF)
                    val distance = (pair and 0x3FFF) shr 3
                    val length = (pair and 0x7) + 3
                    if (distance == 0 || distance > out.size) throw EbookException.Damaged("bad PalmDOC data")
                    out.copyBack(distance, length)
                }
                else -> {
                    out.add(0x20)
                    out.add(c xor 0x80)
                }
            }
        }
        return out.toByteArray()
    }
}

/** Huffman/CDIC compression (compression type 17480, "DH"), as Mobipocket Creator wrote it. */
internal class HuffCdic(pdb: Pdb, huffIndex: Int, count: Int) {
    private class Entry(var bytes: ByteArray, var done: Boolean)

    private val term = BooleanArray(256)
    private val codeLength = IntArray(256)
    private val maxCode1 = LongArray(256)
    private val minCode = LongArray(33)
    private val maxCode = LongArray(33)
    private val dictionary = ArrayList<Entry>()

    init {
        val huff = pdb.record(huffIndex)
        if (huff.latin1(0, 4.coerceAtMost(huff.size)) != "HUFF") throw EbookException.Damaged("no HUFF record")
        val off1 = huff.i32(8)
        val off2 = huff.i32(12)
        for (b in 0 until 256) {
            val v = huff.u32(off1 + 4 * b)
            term[b] = v and 0x80L != 0L
            codeLength[b] = (v and 0x1FL).toInt()
            maxCode1[b] = v ushr 8
        }
        for (len in 1..32) {
            minCode[len] = huff.u32(off2 + (len - 1) * 8)
            maxCode[len] = huff.u32(off2 + (len - 1) * 8 + 4)
        }
        for (r in 1 until count) {
            val cdic = pdb.record(huffIndex + r)
            if (cdic.latin1(0, 4.coerceAtMost(cdic.size)) != "CDIC") throw EbookException.Damaged("no CDIC record")
            val headerLength = cdic.i32(4)
            val total = cdic.i32(8)
            val bits = cdic.i32(12)
            val n = minOf(1 shl bits.coerceIn(0, 20), total - dictionary.size)
            for (k in 0 until n) {
                val offset = headerLength + cdic.u16(headerLength + k * 2)
                val x = cdic.u16(offset)
                val length = x and 0x7FFF
                dictionary += Entry(cdic.slice(offset + 2, offset + 2 + length), x and 0x8000 != 0)
            }
        }
    }

    fun decompress(data: ByteArray): ByteArray {
        val out = ByteBuilder(data.size * 3)
        unpack(data, out, 0)
        return out.toByteArray()
    }

    private fun bits32(data: ByteArray, bit: Long): Long {
        val first = (bit ushr 3).toInt()
        var v = 0L
        for (k in 0 until 5) v = (v shl 8) or data.u8(first + k).toLong()
        val shift = 8 - (bit and 7L).toInt()
        return (v ushr shift) and 0xFFFFFFFFL
    }

    private fun unpack(data: ByteArray, out: ByteBuilder, depth: Int) {
        if (depth > 32) throw EbookException.Damaged("Huffman entries nest too deep")
        val bitLength = data.size.toLong() * 8
        var i = 0L
        while (i < bitLength) {
            val code = bits32(data, i)
            val top = (code ushr 24).toInt()
            var len = codeLength[top]
            var max = maxCode1[top]
            if (!term[top]) {
                while (len in 1 until 32 && (code ushr (32 - len)) < minCode[len]) len++
                max = maxCode[len]
            }
            if (len == 0) throw EbookException.Damaged("bad Huffman code")
            i += len
            if (i > bitLength) break
            val index = (max - (code ushr (32 - len))).toInt()
            val entry = dictionary.getOrNull(index) ?: throw EbookException.Damaged("bad Huffman index")
            if (!entry.done) {
                val inner = ByteBuilder(entry.bytes.size * 3)
                unpack(entry.bytes, inner, depth + 1)
                entry.bytes = inner.toByteArray()
                entry.done = true
            }
            out.add(entry.bytes)
        }
    }
}

/** A MOBI index (INDX records with their TAGX table and CNCX strings): the NCX, KF8's skeleton/fragment tables and guide. */
internal class MobiIndex(val entries: List<Entry>, val strings: Map<Int, String>) {
    class Entry(val name: String, val tags: Map<Int, List<Long>>) {
        fun tag(t: Int, k: Int = 0): Long? = tags[t]?.getOrNull(k)
    }

    companion object {
        fun read(pdb: Pdb, index: Int): MobiIndex {
            val head = pdb.record(index)
            if (head.latin1(0, 4.coerceAtMost(head.size)) != "INDX") throw EbookException.Damaged("no INDX record")
            val headerLength = head.i32(4)
            val recordCount = head.i32(24)
            val encoding = if (head.i32(28) == 65001) "utf-8" else "windows-1252"
            val cncxCount = head.i32(52)
            val tagx = headerLength
            if (head.latin1(tagx, tagx + 4) != "TAGX") throw EbookException.Damaged("no TAGX")
            val tagxLength = head.i32(tagx + 4)
            val controlBytes = head.i32(tagx + 8)
            val tagTable = (0 until ((tagxLength - 12) / 4).coerceAtLeast(0)).map { k ->
                val p = tagx + 12 + k * 4
                intArrayOf(head.u8(p), head.u8(p + 1), head.u8(p + 2), head.u8(p + 3))
            }
            val strings = HashMap<Int, String>()
            var cncxBase = 0
            for (c in 0 until cncxCount) {
                val record = pdb.record(index + recordCount + c + 1)
                var pos = 0
                while (pos < record.size) {
                    val start = pos
                    val (value, length) = varLen(record, pos)
                    if (length == 0) break
                    pos += length
                    strings[cncxBase + start] = TextCodecs.decode(record, encoding, pos, (pos + value).coerceAtMost(record.size))
                    pos += value
                }
                cncxBase += 0x10000
            }
            val entries = ArrayList<Entry>()
            for (r in 0 until recordCount) {
                val record = pdb.record(index + 1 + r)
                if (record.latin1(0, 4.coerceAtMost(record.size)) != "INDX") throw EbookException.Damaged("bad INDX record")
                val idxt = record.i32(20)
                val count = record.i32(24)
                for (j in 0 until count) {
                    val offset = record.u16(idxt + 4 + 2 * j)
                    val nameLength = record.u8(offset)
                    val name = record.latin1(offset + 1, (offset + 1 + nameLength).coerceAtMost(record.size))
                    val startPos = offset + 1 + nameLength
                    var controlIndex = 0
                    var pos = startPos + controlBytes
                    // (tag, count of value groups or null, byte length or null, values per group)
                    val found = ArrayList<LongArray>()
                    for (t in tagTable) {
                        val tag = t[0]
                        val perGroup = t[1]
                        val mask = t[2]
                        val end = t[3]
                        if (end and 1 != 0) {
                            controlIndex++
                            continue
                        }
                        if (mask == 0) continue
                        val value = record.u8(startPos + controlIndex) and mask
                        if (value == mask) {
                            if (mask.countOneBits() > 1) {
                                val (v, l) = varLen(record, pos)
                                pos += l
                                found += longArrayOf(tag.toLong(), -1, v.toLong(), perGroup.toLong())
                            } else {
                                found += longArrayOf(tag.toLong(), 1, -1, perGroup.toLong())
                            }
                        } else if (value != 0) {
                            found += longArrayOf(tag.toLong(), (value shr mask.countTrailingZeroBits()).toLong(), -1, perGroup.toLong())
                        }
                    }
                    val tags = HashMap<Int, List<Long>>()
                    for (f in found) {
                        val values = ArrayList<Long>()
                        if (f[1] >= 0) {
                            repeat((f[1] * f[3]).toInt().coerceIn(0, 1024)) {
                                val (v, l) = varLen(record, pos)
                                values += v.toLong()
                                pos += l
                            }
                        } else {
                            var read = 0
                            while (read < f[2]) {
                                val (v, l) = varLen(record, pos)
                                if (l == 0) break
                                values += v.toLong()
                                pos += l
                                read += l
                            }
                        }
                        tags[f[0].toInt()] = values
                    }
                    entries += Entry(name, tags)
                }
            }
            return MobiIndex(entries, strings)
        }

        /** A forward variable-length number: 7 bits a byte, the last byte's top bit set. (value, bytes read) */
        fun varLen(bytes: ByteArray, at: Int): Pair<Int, Int> {
            var value = 0
            var length = 0
            while (length < 4 && at + length < bytes.size) {
                val b = bytes.u8(at + length)
                value = (value shl 7) or (b and 0x7F)
                length++
                if (b and 0x80 != 0) break
            }
            return value to length
        }
    }
}

/** An embedded font (a `FONT` record): unobfuscated and decompressed. This is font packing, not copy protection. */
internal object MobiFont {
    fun decode(record: ByteArray): ByteArray {
        val flags = record.i32(8)
        val dataStart = record.i32(12)
        val keyLength = record.i32(16)
        val keyStart = record.i32(20)
        val data = record.slice(dataStart, record.size)
        if (flags and 2 != 0 && keyLength > 0) {
            val key = record.slice(keyStart, keyStart + keyLength)
            val n = minOf(if (keyLength == 16) 1024 else 1040, data.size)
            for (k in 0 until n) data[k] = (data[k].toInt() xor key[k % key.size].toInt()).toByte()
        }
        if (flags and 1 != 0) {
            return runCatching { Inflate.zlib(data) }.getOrDefault(data)
        }
        return data
    }
}

/** Windows locale codes (as MOBI headers store a language) to language tags. */
internal object MobiLanguages {
    private val CODES: Map<Int, List<String?>> = mapOf(
        1 to listOf("ar", "ar-SA", "ar-IQ", "ar-EG", "ar-LY", "ar-DZ", "ar-MA", "ar-TN", "ar-OM", "ar-YE", "ar-SY", "ar-JO", "ar-LB", "ar-KW", "ar-AE", "ar-BH", "ar-QA"),
        2 to listOf("bg"), 3 to listOf("ca"), 4 to listOf("zh", "zh-TW", "zh-CN", "zh-HK", "zh-SG"), 5 to listOf("cs"),
        6 to listOf("da"), 7 to listOf("de", "de-DE", "de-CH", "de-AT", "de-LU", "de-LI"), 8 to listOf("el"),
        9 to listOf("en", "en-US", "en-GB", "en-AU", "en-CA", "en-NZ", "en-IE", "en-ZA", "en-JM", null, "en-BZ", "en-TT", "en-ZW", "en-PH"),
        10 to listOf("es", "es-ES", "es-MX", null, "es-GT", "es-CR", "es-PA", "es-DO", "es-VE", "es-CO", "es-PE", "es-AR", "es-EC", "es-CL", "es-UY", "es-PY", "es-BO", "es-SV", "es-HN", "es-NI", "es-PR"),
        11 to listOf("fi"), 12 to listOf("fr", "fr-FR", "fr-BE", "fr-CA", "fr-CH", "fr-LU", "fr-MC"),
        13 to listOf("he"), 14 to listOf("hu"), 15 to listOf("is"), 16 to listOf("it", "it-IT", "it-CH"),
        17 to listOf("ja"), 18 to listOf("ko"), 19 to listOf("nl", "nl-NL", "nl-BE"), 20 to listOf("no", "nb", "nn"),
        21 to listOf("pl"), 22 to listOf("pt", "pt-BR", "pt-PT"), 23 to listOf("rm"), 24 to listOf("ro"), 25 to listOf("ru"),
        26 to listOf("hr", null, "sr"), 27 to listOf("sk"), 28 to listOf("sq"), 29 to listOf("sv", "sv-SE", "sv-FI"),
        30 to listOf("th"), 31 to listOf("tr"), 32 to listOf("ur"), 33 to listOf("id"), 34 to listOf("uk"), 35 to listOf("be"),
        36 to listOf("sl"), 37 to listOf("et"), 38 to listOf("lv"), 39 to listOf("lt"), 41 to listOf("fa"), 42 to listOf("vi"),
        43 to listOf("hy"), 44 to listOf("az"), 45 to listOf("eu"), 46 to listOf("hsb"), 47 to listOf("mk"), 48 to listOf("st"),
        49 to listOf("ts"), 50 to listOf("tn"), 52 to listOf("xh"), 53 to listOf("zu"), 54 to listOf("af"), 55 to listOf("ka"),
        56 to listOf("fo"), 57 to listOf("hi"), 58 to listOf("mt"), 59 to listOf("se"), 62 to listOf("ms"), 63 to listOf("kk"),
        65 to listOf("sw"), 67 to listOf("uz", null, "uz-UZ"), 68 to listOf("tt"), 69 to listOf("bn"), 70 to listOf("pa"),
        71 to listOf("gu"), 72 to listOf("or"), 73 to listOf("ta"), 74 to listOf("te"), 75 to listOf("kn"), 76 to listOf("ml"),
        77 to listOf("as"), 78 to listOf("mr"), 79 to listOf("sa"), 82 to listOf("cy", "cy-GB"), 83 to listOf("gl", "gl-ES"),
        87 to listOf("kok"), 97 to listOf("ne"), 98 to listOf("fy"),
    )

    fun tag(language: Int, region: Int): String? {
        val names = CODES[language] ?: return null
        return names.getOrNull(region) ?: names.firstOrNull()
    }
}
