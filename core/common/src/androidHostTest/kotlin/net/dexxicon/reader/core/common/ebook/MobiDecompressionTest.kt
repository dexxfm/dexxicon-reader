package net.dexxicon.reader.core.common.ebook

import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** issue #620 — PalmDOC and Huffman/CDIC text, trailing entries. */
class MobiDecompressionTest {
    @Test
    fun `PalmDOC literals, runs, back references and space pairs`() {
        // 'a' 'b' 'c', a 3-byte run of 0x01 0x02 0xE9, " d" as one byte, then "abc" again from 6 back.
        val packed = byteArrayOf(
            'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte(),
            3, 1, 2, 0xE9.toByte(),
            ('d'.code xor 0x80).toByte(),
            (0x80 or (8 shr 5)).toByte(), ((8 shl 3) and 0xFF).toByte(), // distance 8, length 3
        )
        val expected = byteArrayOf('a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte(), 1, 2, 0xE9.toByte(), ' '.code.toByte(), 'd'.code.toByte()) +
            byteArrayOf('a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte())
        assertContentEquals(expected, PalmDoc.decompress(packed))
    }

    @Test
    fun `PalmDOC round trip of text and random bytes`() {
        val text = ("The keeper counted ships by the harbour lamp. ".repeat(80) + "Ünïcödé — “quotes”").toByteArray()
        assertContentEquals(text, PalmDoc.decompress(PalmDocEncoder.compress(text)))
        val random = Random(620).nextBytes(3000)
        assertContentEquals(random, PalmDoc.decompress(PalmDocEncoder.compress(random)))
    }

    @Test
    fun `a back reference before the start is damage, not a crash`() {
        assertFailsWith<EbookException.Damaged> { PalmDoc.decompress(byteArrayOf(0x80.toByte(), 0x40)) }
    }

    @Test
    fun `trailing entries and multibyte overlap are removed`() {
        // Text "hello", then a 3-byte multibyte tail (flag 1: last byte's low bits + 1 = 3),
        // then a trailing entry of 4 bytes whose size is written backwards in its last byte.
        val record = "hello".toByteArray() + byteArrayOf(9, 9, 2) + byteArrayOf(7, 7, 7, (0x80 or 4).toByte())
        assertContentEquals("hello".toByteArray(), MobiText.stripTrailing(record, flags = 0b11))
        assertContentEquals(record, MobiText.stripTrailing(record, flags = 0))
    }

    @Test
    fun `Huffman CDIC text, including a dictionary entry that is itself compressed`() {
        val huff = HuffmanFixture()
        val text = "the keeper saw the lamp by the harbour. the harbour lamp, the keeper's lamp.\n".repeat(30)
        val records = text.toByteArray().toList().chunked(500).map { huff.encode(it.toByteArray()) }
        val mobi = MobiBuilder(
            textRecords = records,
            textLength = text.length,
            compression = 17480,
            extraRecords = huff.records(),
            huffRecord = 1 + records.size,
            huffCount = 3,
        ).build()
        val pdb = Pdb(mobi)
        val header = MobiHeader(pdb.record(0))
        assertEquals(17480, header.compression)
        assertEquals(text, MobiText.read(pdb, header, 0).decodeToString())
        assertTrue(huff.usedCompressedEntry, "the test text used the compressed dictionary entry")
    }

    @Test
    fun `a Huffman-compressed MOBI converts like any other`() {
        val huff = HuffmanFixture()
        val html = "<html><body><p>the keeper saw the lamp</p><mbp:pagebreak/><p>by the harbour</p></body></html>"
        val records = listOf(huff.encode(html.toByteArray()))
        val mobi = MobiBuilder(records, html.length, 17480, huff.records(), huffRecord = 2, huffCount = 3).build()
        val epub = Epub(EbookConverter.convert(mobi))
        epub.assertValid()
        assertTrue(epub.allText.contains("the keeper saw the lamp"))
        assertTrue(epub.allText.contains("by the harbour"))
        assertEquals(2, epub.spine.size)
    }
}

/**
 * A HUFF record and two CDIC records for a made-up code: dictionary entries 0-255 are the bytes
 * themselves under 9-bit codes (first bit 1, found through the HUFF record's second table);
 * entries 256 and on are words under 8-bit codes (first bit 0, found in the first table), and one
 * of them is stored compressed, so decoding it needs the code again.
 */
internal class HuffmanFixture {
    private val words = listOf("the ", "keeper", "lamp", "harbour", "COMPRESSED")
    private val compressedWord = "harbour"
    var usedCompressedEntry = false
        private set

    private fun code(index: Int): Pair<Int, Int> = if (index < 256) (0x1FF - index) to 9 else (383 - index) to 8

    private fun bits(entries: List<Int>): ByteArray {
        val out = ByteArrayOutputStream()
        var acc = 0L
        var n = 0
        for (e in entries) {
            val (c, len) = code(e)
            acc = (acc shl len) or c.toLong()
            n += len
            while (n >= 8) {
                out.write(((acc shr (n - 8)) and 0xFF).toInt())
                n -= 8
            }
        }
        if (n > 0) out.write(((acc shl (8 - n)) and 0xFF).toInt())
        return out.toByteArray()
    }

    fun encode(text: ByteArray): ByteArray {
        val entries = ArrayList<Int>()
        var i = 0
        val s = String(text, Charsets.ISO_8859_1)
        while (i < text.size) {
            val w = words.indexOfFirst { it != "COMPRESSED" && s.startsWith(it, i) }
            if (w >= 0) {
                entries += 256 + w
                if (words[w] == compressedWord) usedCompressedEntry = true
                i += words[w].length
            } else {
                entries += text[i].toInt() and 0xFF
                i++
            }
        }
        return bits(entries)
    }

    fun records(): List<ByteArray> {
        val huff = ByteArray(24 + 1024 + 256)
        "HUFF".toByteArray().copyInto(huff, 0)
        MobiBuilder.be32(24).copyInto(huff, 4)
        MobiBuilder.be32(24).copyInto(huff, 8)
        MobiBuilder.be32(24 + 1024).copyInto(huff, 12)
        for (b in 0 until 256) {
            val v = if (b < 0x80) (383L shl 8) or 0x80L or 8L else 9L
            MobiBuilder.be32(v).copyInto(huff, 24 + 4 * b)
        }
        // Second table: (min, max) per code length 1..32; only length 9 is used.
        MobiBuilder.be32(0x100).copyInto(huff, 24 + 1024 + 8 * 8)
        MobiBuilder.be32(0x1FF).copyInto(huff, 24 + 1024 + 8 * 8 + 4)

        val entries = (0 until 256).map { byteArrayOf(it.toByte()) to true } +
            words.map { w ->
                if (w == compressedWord) bits(w.map { it.code }) to false else w.toByteArray() to true
            }
        // 256 entries in the first CDIC record (8 bits of index), the rest in the second.
        return listOf(huff, cdic(entries.take(256), entries.size), cdic(entries.drop(256), entries.size))
    }

    private fun cdic(entries: List<Pair<ByteArray, Boolean>>, total: Int): ByteArray {
        val header = 16
        val table = ByteArrayOutputStream()
        val data = ByteArrayOutputStream()
        val tableSize = entries.size * 2
        for ((bytes, literal) in entries) {
            val offset = tableSize + data.size()
            table.write(offset shr 8)
            table.write(offset and 0xFF)
            val word = bytes.size or (if (literal) 0x8000 else 0)
            data.write(word shr 8)
            data.write(word and 0xFF)
            data.write(bytes)
        }
        return "CDIC".toByteArray() + MobiBuilder.be32(header.toLong()) + MobiBuilder.be32(total.toLong()) +
            MobiBuilder.be32(8) + table.toByteArray() + data.toByteArray()
    }
}
