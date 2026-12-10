package net.dexxicon.reader.core.data.webdav

import java.io.ByteArrayOutputStream

/** issue #642 — tiny audio files built byte by byte, as much as the readers look at. */
object AudioFixtures {

    val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3, 4)

    // ---- MP3 ----

    fun id3Text(id: String, text: String, encoding: Int = 3): ByteArray {
        val body = when (encoding) {
            1 -> byteArrayOf(1) + byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
            0 -> byteArrayOf(0) + text.toByteArray(Charsets.ISO_8859_1)
            else -> byteArrayOf(3) + text.toByteArray(Charsets.UTF_8)
        }
        return frame23(id, body)
    }

    fun frame23(id: String, body: ByteArray): ByteArray = id.toByteArray() + be32(body.size) + byteArrayOf(0, 0) + body

    fun txxx(description: String, value: String) = frame23("TXXX", byteArrayOf(3) + description.toByteArray() + 0 + value.toByteArray())

    fun apic(image: ByteArray) = frame23("APIC", byteArrayOf(0) + "image/png".toByteArray() + 0 + 3 + 0 + image)

    fun chap(id: String, startMs: Int, endMs: Int, title: String) =
        frame23("CHAP", id.toByteArray() + 0 + be32(startMs) + be32(endMs) + be32(-1) + be32(-1) + id3Text("TIT2", title))

    /** An ID3v2.3 tag of [frames], with [padding] zero bytes after them. */
    fun id3(vararg frames: ByteArray, padding: Int = 0): ByteArray {
        val body = frames.fold(ByteArray(0)) { a, b -> a + b } + ByteArray(padding)
        return "ID3".toByteArray() + byteArrayOf(3, 0, 0) + syncSafe(body.size) + body
    }

    /**
     * An MPEG-1 Layer III stream: one stereo 128 kbps 44.1 kHz frame header, with a Xing header
     * counting [xingFrames] frames when given, padded out to [audioBytes].
     */
    fun mp3Audio(audioBytes: Int, xingFrames: Int? = null): ByteArray {
        val out = ByteArray(audioBytes)
        // FF FB: sync, MPEG-1, Layer III, no CRC. 0x90: 128 kbps, 44.1 kHz. 0x00: stereo.
        out[0] = 0xFF.toByte(); out[1] = 0xFB.toByte(); out[2] = 0x90.toByte(); out[3] = 0x00
        if (xingFrames != null) {
            val at = 4 + 32
            "Xing".toByteArray().copyInto(out, at)
            be32(1).copyInto(out, at + 4)
            be32(xingFrames).copyInto(out, at + 8)
        }
        return out
    }

    // ---- MP4 ----

    fun box(type: String, vararg children: ByteArray): ByteArray {
        val body = children.fold(ByteArray(0)) { a, b -> a + b }
        return be32(8 + body.size) + type.toByteArray(Charsets.ISO_8859_1) + body
    }

    fun fullBox(type: String, version: Int, body: ByteArray): ByteArray = box(type, byteArrayOf(version.toByte(), 0, 0, 0) + body)

    fun mvhd(timescale: Int, duration: Int) = fullBox("mvhd", 0, be32(0) + be32(0) + be32(timescale) + be32(duration) + ByteArray(80))

    fun ilstText(type: String, text: String) = box(type, box("data", be32(1) + be32(0) + text.toByteArray()))

    fun ilstCover(image: ByteArray) = box("covr", box("data", be32(14) + be32(0) + image))

    fun ilstTrack(track: Int) = box("trkn", box("data", be32(0) + be32(0) + byteArrayOf(0, 0) + be16(track) + be16(0) + byteArrayOf(0, 0)))

    fun chpl(vararg chapters: Pair<Long, String>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(be32(0)) // the extra four bytes of version 1
        out.write(chapters.size)
        chapters.forEach { (ms, title) ->
            out.write(be64(ms * 10_000))
            out.write(title.toByteArray().size)
            out.write(title.toByteArray())
        }
        return fullBox("chpl", 1, out.toByteArray())
    }

    fun meta(vararg items: ByteArray) = fullBox("meta", 0, box("hdlr", ByteArray(4) + ByteArray(4) + "mdir".toByteArray() + ByteArray(12)) + box("ilst", *items))

    /** A QuickTime chapter track whose two samples (titles) sit at [sampleOffset] in the file. */
    fun textTrak(timescale: Int, durations: List<Int>, sizes: List<Int>, sampleOffset: Int): ByteArray {
        val stts = fullBox("stts", 0, be32(durations.size) + durations.fold(ByteArray(0)) { a, d -> a + be32(1) + be32(d) })
        val stsz = fullBox("stsz", 0, be32(0) + be32(sizes.size) + sizes.fold(ByteArray(0)) { a, s -> a + be32(s) })
        val stsc = fullBox("stsc", 0, be32(1) + be32(1) + be32(sizes.size) + be32(1))
        val stco = fullBox("stco", 0, be32(1) + be32(sampleOffset))
        val mdhd = fullBox("mdhd", 0, be32(0) + be32(0) + be32(timescale) + be32(durations.sum()) + ByteArray(4))
        val hdlr = fullBox("hdlr", 0, be32(0) + "text".toByteArray() + ByteArray(12))
        return box("trak", box("mdia", mdhd, hdlr, box("minf", box("stbl", stts, stsz, stsc, stco))))
    }

    fun qtSample(text: String): ByteArray = be16(text.toByteArray().size) + text.toByteArray()

    // ---- FLAC ----

    fun flac(sampleRate: Int, samples: Long, comments: List<String>, picture: ByteArray? = null): ByteArray {
        val info = ByteArray(34)
        // Sample rate (20 bits), channels-1 (3), bits-1 (5), total samples (36).
        info[10] = (sampleRate shr 12).toByte()
        info[11] = (sampleRate shr 4).toByte()
        info[12] = (((sampleRate and 0xF) shl 4) or (1 shl 1)).toByte()
        info[13] = ((15 shl 4) or ((samples shr 32).toInt() and 0xF)).toByte()
        be32((samples and 0xFFFFFFFFL).toInt()).copyInto(info, 14)
        val vc = ByteArrayOutputStream()
        vc.write(le32(6)); vc.write("tester".toByteArray()); vc.write(le32(comments.size))
        comments.forEach { vc.write(le32(it.toByteArray().size)); vc.write(it.toByteArray()) }
        val blocks = mutableListOf(0 to info, 4 to vc.toByteArray())
        if (picture != null) {
            blocks += 6 to (be32(3) + be32(9) + "image/png".toByteArray() + be32(0) + ByteArray(16) + be32(picture.size) + picture)
        }
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray())
        blocks.forEachIndexed { i, (type, body) ->
            out.write((if (i == blocks.lastIndex) 0x80 else 0) or type)
            out.write(byteArrayOf((body.size shr 16).toByte(), (body.size shr 8).toByte(), body.size.toByte()))
            out.write(body)
        }
        out.write(ByteArray(64))
        return out.toByteArray()
    }

    // ---- OGG ----

    /** One Ogg page holding whole [packets], ending at [granule]. */
    fun oggPage(granule: Long, sequence: Int, vararg packets: ByteArray): ByteArray {
        val lacing = ByteArrayOutputStream()
        packets.forEach { p ->
            repeat(p.size / 255) { lacing.write(255) }
            lacing.write(p.size % 255)
        }
        val out = ByteArrayOutputStream()
        out.write("OggS".toByteArray()); out.write(0); out.write(if (sequence == 0) 2 else 0)
        out.write(le32((granule and 0xFFFFFFFFL).toInt())); out.write(le32((granule shr 32).toInt()))
        out.write(le32(4242)); out.write(le32(sequence)); out.write(le32(0))
        val table = lacing.toByteArray()
        out.write(table.size); out.write(table)
        packets.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun comments(vendor: String, comments: List<String>): ByteArray {
        val vc = ByteArrayOutputStream()
        vc.write(le32(vendor.length)); vc.write(vendor.toByteArray()); vc.write(le32(comments.size))
        comments.forEach { vc.write(le32(it.toByteArray().size)); vc.write(it.toByteArray()) }
        return vc.toByteArray()
    }

    /** An Ogg Vorbis file of [samples] at [sampleRate], with [audioBytes] of stand-in audio. */
    fun oggVorbis(sampleRate: Int, samples: Long, comments: List<String>, audioBytes: Int = 1000): ByteArray {
        val id = byteArrayOf(1) + "vorbis".toByteArray() + le32(0) + byteArrayOf(2) + le32(sampleRate) + ByteArray(12) + byteArrayOf(0xB8.toByte(), 1)
        val comment = byteArrayOf(3) + "vorbis".toByteArray() + comments("tester", comments) + byteArrayOf(1)
        return oggPage(0, 0, id) + oggPage(0, 1, comment) + oggPage(samples / 2, 2, ByteArray(audioBytes)) + oggPage(samples, 3, ByteArray(200))
    }

    /** An Opus file of [ms] milliseconds after a pre-skip of [preSkip] samples. */
    fun opus(ms: Long, preSkip: Int, comments: List<String>): ByteArray {
        val id = "OpusHead".toByteArray() + byteArrayOf(1, 2) + byteArrayOf(preSkip.toByte(), (preSkip shr 8).toByte()) + le32(48_000) + byteArrayOf(0, 0, 0)
        val tags = "OpusTags".toByteArray() + comments("tester", comments)
        return oggPage(0, 0, id) + oggPage(0, 1, tags) + oggPage(preSkip + ms * 48, 2, ByteArray(500))
    }

    // ---- Bytes ----

    fun be16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    fun be32(v: Int) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    fun be64(v: Long) = be32((v shr 32).toInt()) + be32(v.toInt())
    fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
    fun syncSafe(v: Int) = byteArrayOf(((v shr 21) and 0x7F).toByte(), ((v shr 14) and 0x7F).toByte(), ((v shr 7) and 0x7F).toByte(), (v and 0x7F).toByte())

    private operator fun ByteArray.plus(b: Int): ByteArray = this + byteArrayOf(b.toByte())

    /** A [RangeReader] over [bytes] that records what was asked for. */
    class Reader(private val bytes: ByteArray) : RangeReader {
        val reads = mutableListOf<Pair<Long, Int>>()
        val bytesRead: Long get() = reads.sumOf { (o, l) -> minOf(l.toLong(), bytes.size - o).coerceAtLeast(0) }
        override suspend fun read(offset: Long, length: Int): ByteArray {
            reads += offset to length
            if (offset >= bytes.size) return ByteArray(0)
            return bytes.copyOfRange(offset.toInt(), minOf(bytes.size.toLong(), offset + length).toInt())
        }
    }
}
