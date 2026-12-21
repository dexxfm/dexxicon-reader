package net.dexxicon.reader.core.media

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.Mp4Box
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.BoxParser

/**
 * issue #872 — plays an MP4 audiobook (M4B, M4A) whose sample tables don't fit in memory the
 * way Media3's own reader holds them.
 *
 * It reads the file's `moov` box itself, keeping the one audio track's tables in a
 * [CompactSampleTable] instead of whole. As soon as the audio track's sample count shows the file
 * is short (under [minSamples]), or anything turns out to be other than one plain audio track, it
 * hands the file to [fallback] (Media3's own reader, as the default factory made it) from the
 * start, so ordinary files play exactly as before. Edit lists, embedded metadata and other tracks
 * (a chapter text track, say) are left out in the long-file case: the server's chapters and cover
 * are the ones the app shows.
 */
@OptIn(UnstableApi::class)
internal class LongAudioMp4Extractor(
    private val fallback: Extractor,
    private val minSamples: Int = DEFAULT_MIN_SAMPLES,
) : Extractor {

    private lateinit var output: ExtractorOutput
    private var delegated = false

    // Reading the boxes.
    private val header = ParsableByteArray(Mp4Box.LONG_HEADER_SIZE)
    private val containerTypes = ArrayList<Int>()
    private val containerEnds = ArrayList<Long>()
    private var state = STATE_HEADER
    private var leafType = 0
    private var leafEnd = 0L
    private var leafHeaderSize = 0
    private var entriesLeft = -1L
    private val scratch = ParsableByteArray(BATCH_ENTRIES * 12)
    private var moovDone = false
    private var isQuickTime = false
    private var mvhd: ByteArray? = null
    private var trak: TrakParts? = null
    private var audio: TrakParts? = null

    // Reading the samples.
    private var table: CompactSampleTable? = null
    private var cursor: CompactSampleTable.Cursor? = null
    private var trackOutput: TrackOutput? = null
    private var sampleBytesWritten = 0
    private var pendingSeekUs = 0L

    override fun sniff(input: ExtractorInput): Boolean = fallback.sniff(input)

    override fun getSniffFailureDetails(): List<SniffFailure> = fallback.sniffFailureDetails

    override fun init(output: ExtractorOutput) {
        this.output = output
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (delegated) return fallback.read(input, seekPosition)
        if (table != null) return readSample(input, seekPosition)
        // One step a call, as Media3's own reader does, so a cancelled load stops between them.
        return when (state) {
            STATE_HEADER -> readHeader(input, seekPosition)
            STATE_KEEP -> readKeptLeaf(input)
            STATE_TABLE -> readTable(input, seekPosition)
            else -> skipTo(leafEnd, input, seekPosition)
        }
    }

    override fun seek(position: Long, timeUs: Long) {
        if (delegated) {
            fallback.seek(position, timeUs)
            return
        }
        sampleBytesWritten = 0
        val current = table
        if (current == null) {
            if (position == 0L) resetBoxes()
            pendingSeekUs = timeUs
            return
        }
        cursor?.moveTo(current.indexAtOrBefore(timeUs))
    }

    override fun release() = fallback.release()

    override fun getUnderlyingImplementation(): Extractor =
        if (delegated) fallback.underlyingImplementation else this

    // --- the moov box ---

    private fun readHeader(input: ExtractorInput, seekPosition: PositionHolder): Int {
        val position = input.position
        while (containerEnds.isNotEmpty() && containerEnds.last() <= position) {
            val type = containerTypes.removeAt(containerTypes.lastIndex)
            containerEnds.removeAt(containerEnds.lastIndex)
            when (type) {
                Mp4Box.TYPE_trak -> trak = null
                Mp4Box.TYPE_moov -> moovDone = true
            }
        }
        if (moovDone && containerEnds.isEmpty()) return startSamples(seekPosition)

        // Peeked first, so a failed read leaves the input where it was for the retry.
        if (!input.peekFully(header.data, 0, Mp4Box.HEADER_SIZE, true)) return delegate(seekPosition)
        header.position = 0
        var size = header.readUnsignedInt()
        val type = header.readInt()
        var headerSize = Mp4Box.HEADER_SIZE
        if (size == 1L) {
            input.peekFully(header.data, Mp4Box.HEADER_SIZE, Mp4Box.HEADER_SIZE)
            size = header.readUnsignedLongToLong()
            headerSize = Mp4Box.LONG_HEADER_SIZE
        } else if (size == 0L) {
            // To the end of its parent, or of the file.
            val end = containerEnds.lastOrNull() ?: input.length
            if (end == C.LENGTH_UNSET.toLong()) return delegate(seekPosition)
            size = end - position
        }
        input.resetPeekPosition()
        if (size < headerSize) return delegate(seekPosition)
        input.skipFully(headerSize)
        val end = position + size
        leafType = type
        leafEnd = end
        leafHeaderSize = headerSize

        when (containerTypes.lastOrNull()) {
            null -> when (type) {
                Mp4Box.TYPE_moov -> push(type, end)
                Mp4Box.TYPE_ftyp -> state = STATE_KEEP
                Mp4Box.TYPE_moof -> return delegate(seekPosition)
                else -> state = STATE_SKIP // mdat before moov, free, wide …
            }
            Mp4Box.TYPE_moov -> when (type) {
                Mp4Box.TYPE_mvhd -> state = STATE_KEEP
                Mp4Box.TYPE_trak -> {
                    push(type, end)
                    trak = TrakParts()
                }
                Mp4Box.TYPE_mvex -> return delegate(seekPosition) // fragmented
                else -> state = STATE_SKIP
            }
            Mp4Box.TYPE_trak -> when (type) {
                Mp4Box.TYPE_tkhd -> state = STATE_KEEP
                Mp4Box.TYPE_mdia -> push(type, end)
                else -> state = STATE_SKIP
            }
            Mp4Box.TYPE_mdia -> when (type) {
                Mp4Box.TYPE_mdhd, Mp4Box.TYPE_hdlr -> state = STATE_KEEP
                Mp4Box.TYPE_minf -> push(type, end)
                else -> state = STATE_SKIP
            }
            Mp4Box.TYPE_minf -> when (type) {
                Mp4Box.TYPE_stbl -> {
                    push(type, end)
                    val current = trak
                    if (audio == null && current != null && current.handler == HANDLER_SOUN) audio = current
                }
                else -> state = STATE_SKIP
            }
            Mp4Box.TYPE_stbl -> {
                val current = trak
                state = if (current == null || current !== audio) {
                    STATE_SKIP
                } else {
                    when (type) {
                        Mp4Box.TYPE_stsd -> STATE_KEEP
                        Mp4Box.TYPE_stts, Mp4Box.TYPE_stsc, Mp4Box.TYPE_stsz,
                        Mp4Box.TYPE_stco, Mp4Box.TYPE_co64,
                        -> {
                            entriesLeft = -1
                            STATE_TABLE
                        }
                        // Packed sizes, or times that differ from the decoding order: rare in an
                        // audiobook, so Media3's reader handles them.
                        Mp4Box.TYPE_stz2, Mp4Box.TYPE_ctts -> return delegate(seekPosition)
                        else -> STATE_SKIP
                    }
                }
            }
            else -> state = STATE_SKIP
        }
        return Extractor.RESULT_CONTINUE
    }

    private fun push(type: Int, end: Long) {
        containerTypes += type
        containerEnds += end
    }

    /** A small box kept whole, header and all, the way Media3's parsers expect it. */
    private fun readKeptLeaf(input: ExtractorInput): Int {
        val size = leafEnd - (input.position - leafHeaderSize)
        if (leafHeaderSize != Mp4Box.HEADER_SIZE || size > MAX_KEPT_BOX) {
            // Not one Media3's parsers would take: these are only needed for the audio track.
            state = STATE_SKIP
            return Extractor.RESULT_CONTINUE
        }
        val bytes = ByteArray(size.toInt())
        input.readFully(bytes, Mp4Box.HEADER_SIZE, bytes.size - Mp4Box.HEADER_SIZE)
        System.arraycopy(header.data, 0, bytes, 0, Mp4Box.HEADER_SIZE)
        when (leafType) {
            Mp4Box.TYPE_ftyp -> isQuickTime = bytes.size >= 12 && readInt(bytes, 8) == BRAND_QUICKTIME
            Mp4Box.TYPE_mvhd -> mvhd = bytes
            Mp4Box.TYPE_tkhd -> trak?.tkhd = bytes
            Mp4Box.TYPE_mdhd -> trak?.mdhd = bytes
            Mp4Box.TYPE_hdlr -> trak?.let {
                it.hdlr = bytes
                // version/flags, pre_defined, then handler_type.
                if (bytes.size >= 20) it.handler = readInt(bytes, 16)
            }
            Mp4Box.TYPE_stsd -> trak?.stsd = bytes
        }
        state = STATE_HEADER
        return Extractor.RESULT_CONTINUE
    }

    /** One of the audio track's tables, read a batch of entries at a time into compact form. */
    private fun readTable(input: ExtractorInput, seekPosition: PositionHolder): Int {
        val parts = audio ?: return delegate(seekPosition)
        val entrySize = when (leafType) {
            Mp4Box.TYPE_stsc -> 12
            Mp4Box.TYPE_stts, Mp4Box.TYPE_co64 -> 8
            else -> 4
        }
        if (entriesLeft < 0) {
            // version/flags, then the entry count; stsz has its fixed sample size between.
            val prefix = if (leafType == Mp4Box.TYPE_stsz) 12 else 8
            scratch.reset(prefix)
            input.readFully(scratch.data, 0, prefix)
            scratch.skipBytes(4)
            if (leafType == Mp4Box.TYPE_stsz) {
                // One size for every sample (raw PCM, mostly): Media3 regroups those into chunks.
                if (scratch.readInt() != 0) return delegate(seekPosition)
            }
            val declared = scratch.readUnsignedInt()
            val room = (leafEnd - input.position) / entrySize
            entriesLeft = minOf(declared, room)
            when (leafType) {
                Mp4Box.TYPE_stsz -> {
                    if (entriesLeft < minSamples || entriesLeft > Int.MAX_VALUE) return delegate(seekPosition)
                    parts.sizes = SampleSizes(entriesLeft.toInt())
                }
                Mp4Box.TYPE_stco, Mp4Box.TYPE_co64 ->
                    parts.chunks = ChunkOffsets(entriesLeft.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
            return Extractor.RESULT_CONTINUE
        }
        if (entriesLeft == 0L) {
            state = STATE_SKIP
            return Extractor.RESULT_CONTINUE
        }
        val batch = minOf(entriesLeft, BATCH_ENTRIES.toLong()).toInt()
        scratch.reset(batch * entrySize)
        input.readFully(scratch.data, 0, batch * entrySize)
        when (leafType) {
            Mp4Box.TYPE_stsz -> {
                val sizes = parts.sizes!!
                repeat(batch) { sizes.add(scratch.readInt()) }
            }
            Mp4Box.TYPE_stco -> {
                val chunks = parts.chunks!!
                repeat(batch) { chunks.add(scratch.readUnsignedInt()) }
            }
            Mp4Box.TYPE_co64 -> {
                val chunks = parts.chunks!!
                repeat(batch) { chunks.add(scratch.readLong()) }
            }
            Mp4Box.TYPE_stts -> repeat(batch) {
                parts.times.add(scratch.readUnsignedInt(), scratch.readUnsignedInt())
            }
            Mp4Box.TYPE_stsc -> repeat(batch) {
                val firstChunk = scratch.readUnsignedInt()
                parts.sampleToChunk.add(firstChunk, scratch.readUnsignedInt())
                scratch.skipBytes(4) // sample description index
            }
        }
        entriesLeft -= batch
        return Extractor.RESULT_CONTINUE
    }

    /** Past the rest of the current box: read through if it's near, else a fresh request there. */
    private fun skipTo(end: Long, input: ExtractorInput, seekPosition: PositionHolder): Int {
        val gap = end - input.position
        state = STATE_HEADER
        if (gap <= 0) return Extractor.RESULT_CONTINUE
        if (gap < RELOAD_MINIMUM_SEEK_DISTANCE) {
            input.skipFully(gap.toInt())
            return Extractor.RESULT_CONTINUE
        }
        seekPosition.position = end
        return Extractor.RESULT_SEEK
    }

    /** The moov box is read: the track and its seek map go out, or the file goes to [fallback]. */
    private fun startSamples(seekPosition: PositionHolder): Int {
        val parts = audio ?: return delegate(seekPosition)
        val sizes = parts.sizes ?: return delegate(seekPosition)
        val chunks = parts.chunks ?: return delegate(seekPosition)
        val stsd = parts.stsd ?: return delegate(seekPosition)
        val trakBox = parts.toBox(stsd) ?: return delegate(seekPosition)
        val moovHeader = mvhd ?: return delegate(seekPosition)
        // More than one kind of sample in the track.
        if (stsd.size < 16 || readInt(stsd, 12) != 1) return delegate(seekPosition)
        val track = try {
            BoxParser.parseTrak(
                trakBox,
                Mp4Box.LeafBox(Mp4Box.TYPE_mvhd, ParsableByteArray(moovHeader)),
                C.TIME_UNSET,
                null,
                /* ignoreEditLists= */ true,
                isQuickTime,
            )
        } catch (e: ParserException) {
            null
        } catch (e: RuntimeException) {
            null
        } ?: return delegate(seekPosition)
        val format = track.format
        if (track.type != C.TRACK_TYPE_AUDIO || format.sampleMimeType == null || format.drmInitData != null) {
            return delegate(seekPosition)
        }
        val built = CompactSampleTable.build(sizes, chunks, parts.times, parts.sampleToChunk, track.timescale)
            ?: return delegate(seekPosition)

        val out = output.track(0, C.TRACK_TYPE_AUDIO)
        out.durationUs(built.durationUs)
        out.format(
            format.buildUpon()
                .setMaxInputSize(built.maxSize + MAX_INPUT_PADDING)
                .setContainerMimeType(MimeTypes.AUDIO_MP4)
                .build(),
        )
        output.endTracks()
        output.seekMap(CompactSeekMap(built))
        trackOutput = out
        cursor = built.Cursor().also { it.moveTo(built.indexAtOrBefore(pendingSeekUs)) }
        table = built
        // Done with the boxes.
        audio = null
        trak = null
        return Extractor.RESULT_CONTINUE
    }

    // --- the samples ---

    private fun readSample(input: ExtractorInput, seekPosition: PositionHolder): Int {
        val built = table!!
        val at = cursor!!
        if (at.sample >= built.sampleCount) return Extractor.RESULT_END_OF_INPUT
        val size = built.size(at.sample)
        val target = at.offset + sampleBytesWritten
        val gap = target - input.position
        if (gap < 0 || gap >= RELOAD_MINIMUM_SEEK_DISTANCE) {
            seekPosition.position = target
            return Extractor.RESULT_SEEK
        }
        input.skipFully(gap.toInt())
        val out = trackOutput!!
        while (sampleBytesWritten < size) {
            sampleBytesWritten += out.sampleData(input, size - sampleBytesWritten, false)
        }
        out.sampleMetadata(built.timeUs(at.sample), C.BUFFER_FLAG_KEY_FRAME, size, 0, null)
        sampleBytesWritten = 0
        at.next()
        return Extractor.RESULT_CONTINUE
    }

    /** Hands the file to Media3's own reader, from the start. Nothing has gone to [output] yet. */
    private fun delegate(seekPosition: PositionHolder): Int {
        delegated = true
        resetBoxes()
        fallback.init(output)
        seekPosition.position = 0
        return Extractor.RESULT_SEEK
    }

    private fun resetBoxes() {
        containerTypes.clear()
        containerEnds.clear()
        state = STATE_HEADER
        entriesLeft = -1
        moovDone = false
        mvhd = null
        trak = null
        audio = null
    }

    /** What's kept of one `trak` box; the tables only for the audio track. */
    private class TrakParts {
        var tkhd: ByteArray? = null
        var mdhd: ByteArray? = null
        var hdlr: ByteArray? = null
        var stsd: ByteArray? = null
        var handler = 0
        var sizes: SampleSizes? = null
        var chunks: ChunkOffsets? = null
        val times = TimeToSample()
        val sampleToChunk = SampleToChunk()

        /** The boxes [BoxParser.parseTrak] reads, without the sample tables. */
        fun toBox(stsd: ByteArray): Mp4Box.ContainerBox? {
            val tkhd = tkhd ?: return null
            val mdhd = mdhd ?: return null
            val hdlr = hdlr ?: return null
            val stbl = Mp4Box.ContainerBox(Mp4Box.TYPE_stbl, Long.MAX_VALUE)
            stbl.add(Mp4Box.LeafBox(Mp4Box.TYPE_stsd, ParsableByteArray(stsd)))
            val minf = Mp4Box.ContainerBox(Mp4Box.TYPE_minf, Long.MAX_VALUE)
            minf.add(stbl)
            val mdia = Mp4Box.ContainerBox(Mp4Box.TYPE_mdia, Long.MAX_VALUE)
            mdia.add(Mp4Box.LeafBox(Mp4Box.TYPE_mdhd, ParsableByteArray(mdhd)))
            mdia.add(Mp4Box.LeafBox(Mp4Box.TYPE_hdlr, ParsableByteArray(hdlr)))
            mdia.add(minf)
            val trak = Mp4Box.ContainerBox(Mp4Box.TYPE_trak, Long.MAX_VALUE)
            trak.add(Mp4Box.LeafBox(Mp4Box.TYPE_tkhd, ParsableByteArray(tkhd)))
            trak.add(mdia)
            return trak
        }
    }

    /** Every audio sample can start playback, so a seek lands on the sample playing at that time. */
    private class CompactSeekMap(private val table: CompactSampleTable) : SeekMap {
        override fun isSeekable(): Boolean = true

        override fun getDurationUs(): Long = table.durationUs

        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val index = table.indexAtOrBefore(timeUs)
            val first = SeekPoint(table.timeUs(index), table.offset(index))
            if (first.timeUs >= timeUs || index + 1 >= table.sampleCount) return SeekMap.SeekPoints(first)
            return SeekMap.SeekPoints(first, SeekPoint(table.timeUs(index + 1), table.offset(index + 1)))
        }
    }

    companion object {
        /**
         * Files with fewer audio samples go to Media3's reader. Two million AAC frames is about 13
         * hours at 44.1 kHz, which Media3 holds in about 64 MB; past that the compact table is used.
         */
        const val DEFAULT_MIN_SAMPLES = 2_000_000

        private const val STATE_HEADER = 0
        private const val STATE_KEEP = 1
        private const val STATE_TABLE = 2
        private const val STATE_SKIP = 3

        private const val BATCH_ENTRIES = 4096
        private const val MAX_KEPT_BOX = 4L * 1024 * 1024

        /** As Media3's own MP4 reader: nearer than this, reading through beats a new request. */
        private const val RELOAD_MINIMUM_SEEK_DISTANCE = 256 * 1024L

        /** As Media3's own MP4 reader adds to the largest sample. */
        private const val MAX_INPUT_PADDING = 30

        private const val HANDLER_SOUN = 0x736F756E // "soun"
        private const val BRAND_QUICKTIME = 0x71742020 // "qt  "

        private fun readInt(bytes: ByteArray, at: Int): Int =
            (bytes[at].toInt() and 0xFF shl 24) or (bytes[at + 1].toInt() and 0xFF shl 16) or
                (bytes[at + 2].toInt() and 0xFF shl 8) or (bytes[at + 3].toInt() and 0xFF)
    }
}
