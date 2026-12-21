package net.dexxicon.reader.core.media

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/**
 * issue #872 — a small M4B written box by box: one AAC track (and, if asked, a chapter text
 * track), each sample filled with bytes that say which sample it is.
 */
internal class TestMp4(
    val sampleCount: Int,
    private val samplesPerChunk: Int = 3,
    /** Junk between chunks, as an interleaved track would leave. */
    private val gapBetweenChunks: Int = 0,
    private val moovAtEnd: Boolean = false,
    private val longOffsets: Boolean = false,
    private val chapterTrackFirst: Boolean = false,
    /** Length of every sample but the last, which is half as long (a second `stts` run). */
    private val delta: Int = 1024,
) {
    val timescale = 44_100

    fun sizeOf(sample: Int): Int = 10 + (sample * 7) % 40

    fun byteOf(sample: Int, at: Int): Byte = (sample * 31 + at).toByte()

    fun durationOf(sample: Int): Int = if (sample == sampleCount - 1) delta / 2 else delta

    /** When [sample] starts, in microseconds. */
    fun timeUsOf(sample: Int): Long = sample.toLong() * delta * 1_000_000L / timescale

    fun bytes(): ByteArray {
        val ftyp = box("ftyp", bytesOf("M4B ") + int(512) + bytesOf("isomiso2M4A mp42"))
        // The layout doesn't depend on the offsets' values, so one pass finds where mdat starts.
        val firstMoov = moov(List(chunkCount()) { 0L }, 0L)
        val mdatStart = if (moovAtEnd) ftyp.size.toLong() else (ftyp.size + firstMoov.size).toLong()
        val (mdat, offsets, chapterOffset) = mdat(mdatStart)
        val moov = moov(offsets, chapterOffset)
        check(moov.size == firstMoov.size)
        return if (moovAtEnd) ftyp + mdat + moov else ftyp + moov + mdat
    }

    private fun chunkCount() = (sampleCount + samplesPerChunk - 1) / samplesPerChunk

    private fun mdat(start: Long): Triple<ByteArray, List<Long>, Long> {
        val body = ByteArrayOutputStream()
        val payloadStart = start + 8
        val offsets = ArrayList<Long>()
        // The chapter track's one sample comes first.
        val chapterOffset = payloadStart
        body.write(chapterSample())
        var sample = 0
        while (sample < sampleCount) {
            repeat(gapBetweenChunks) { body.write(0xEE) }
            offsets += payloadStart + body.size()
            repeat(minOf(samplesPerChunk, sampleCount - sample)) {
                repeat(sizeOf(sample)) { at -> body.write(byteOf(sample, at).toInt()) }
                sample++
            }
        }
        return Triple(box("mdat", body.toByteArray()), offsets, chapterOffset)
    }

    private fun chapterSample(): ByteArray = short(5) + bytesOf("Intro")

    private fun moov(offsets: List<Long>, chapterOffset: Long): ByteArray {
        val audio = audioTrak(offsets)
        val chapters = chapterTrak(chapterOffset)
        val traks = if (chapterTrackFirst) chapters + audio else audio + chapters
        return box("moov", mvhd() + traks + box("udta", box("free", ByteArray(4))))
    }

    private fun mvhd(): ByteArray = fullBox(
        "mvhd",
        int(0) + int(0) + int(1000) + int(0) + int(0x00010000) + short(0x0100) + ByteArray(10) +
            matrix() + ByteArray(24) + int(3),
    )

    private fun tkhd(id: Int): ByteArray = fullBox(
        "tkhd",
        int(0) + int(0) + int(id) + int(0) + int(0) + ByteArray(8) + short(0) + short(0) + short(0x0100) +
            short(0) + matrix() + int(0) + int(0),
        flags = 7,
    )

    private fun mdhd(): ByteArray =
        fullBox("mdhd", int(0) + int(0) + int(timescale) + int(0) + short(0x55C4) + short(0))

    private fun hdlr(type: String): ByteArray =
        fullBox("hdlr", int(0) + bytesOf(type) + ByteArray(12) + bytesOf("Track") + ByteArray(1))

    private fun audioTrak(offsets: List<Long>): ByteArray {
        val runs = if (sampleCount > 1) int(2) + int(sampleCount - 1) + int(delta) + int(1) + int(delta / 2)
        else int(1) + int(1) + int(delta / 2)
        val stts = fullBox("stts", runs)
        val stsc = fullBox("stsc", int(1) + int(1) + int(samplesPerChunk) + int(1))
        val stsz = fullBox("stsz", int(0) + int(sampleCount) + (0 until sampleCount).fold(ByteArray(0)) { acc, i -> acc + int(sizeOf(i)) })
        val chunkOffsets = if (longOffsets) {
            fullBox("co64", int(offsets.size) + offsets.fold(ByteArray(0)) { acc, o -> acc + long(o) })
        } else {
            fullBox("stco", int(offsets.size) + offsets.fold(ByteArray(0)) { acc, o -> acc + int(o.toInt()) })
        }
        val stbl = box("stbl", stsd() + stts + stsc + stsz + chunkOffsets)
        val minf = box("minf", fullBox("smhd", int(0)) + dinf() + stbl)
        return box("trak", tkhd(1) + box("mdia", mdhd() + hdlr("soun") + minf))
    }

    private fun chapterTrak(offset: Long): ByteArray {
        val textEntry = box("text", ByteArray(6) + short(1) + ByteArray(51))
        val stbl = box(
            "stbl",
            fullBox("stsd", int(1) + textEntry) +
                fullBox("stts", int(1) + int(1) + int(sampleCount * delta)) +
                fullBox("stsc", int(1) + int(1) + int(1) + int(1)) +
                fullBox("stsz", int(0) + int(1) + int(chapterSample().size)) +
                fullBox("stco", int(1) + int(offset.toInt())),
        )
        val minf = box("minf", box("gmhd", ByteArray(0)) + dinf() + stbl)
        return box("trak", tkhd(2) + box("mdia", mdhd() + hdlr("text") + minf))
    }

    private fun dinf(): ByteArray = box("dinf", fullBox("dref", int(1) + fullBox("url ", ByteArray(0), flags = 1)))

    private fun stsd(): ByteArray {
        // AAC-LC, 44.1 kHz, stereo.
        val config = byteArrayOf(0x12, 0x10)
        val decoderSpecific = byteArrayOf(0x05, config.size.toByte()) + config
        val decoderConfig = byteArrayOf(0x40, 0x15) + ByteArray(3) + int(64_000) + int(64_000) + decoderSpecific
        val es = short(0) + byteArrayOf(0) + byteArrayOf(0x04, decoderConfig.size.toByte()) + decoderConfig +
            byteArrayOf(0x06, 1, 2)
        val esds = fullBox("esds", byteArrayOf(0x03, es.size.toByte()) + es)
        val mp4a = box(
            "mp4a",
            ByteArray(6) + short(1) + short(0) + short(0) + int(0) + short(2) + short(16) + short(0) + short(0) +
                int(timescale shl 16) + esds,
        )
        return fullBox("stsd", int(1) + mp4a)
    }

    private fun matrix(): ByteArray =
        int(0x00010000) + int(0) + int(0) + int(0) + int(0x00010000) + int(0) + int(0) + int(0) + int(0x40000000)

    private fun box(type: String, payload: ByteArray): ByteArray = int(8 + payload.size) + bytesOf(type) + payload

    private fun fullBox(type: String, payload: ByteArray, version: Int = 0, flags: Int = 0): ByteArray =
        box(type, int((version shl 24) or flags) + payload)

    private fun bytesOf(text: String): ByteArray = text.toByteArray(Charsets.ISO_8859_1)

    private fun int(value: Int): ByteArray = ByteArrayOutputStream().also { DataOutputStream(it).writeInt(value) }.toByteArray()

    private fun long(value: Long): ByteArray = ByteArrayOutputStream().also { DataOutputStream(it).writeLong(value) }.toByteArray()

    private fun short(value: Int): ByteArray = byteArrayOf((value shr 8).toByte(), value.toByte())
}
