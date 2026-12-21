package net.dexxicon.reader.core.media

/**
 * issue #872 — where each sample of a very long audiobook file is, and when it plays, at a few
 * bytes a sample.
 *
 * Media3's own MP4 reader keeps 24 bytes a sample (offset, size, time and flags) plus the raw size
 * table; a 60-hour AAC audiobook has about 9.7 million samples, which is more than a phone's
 * 256 MB heap. Here a sample costs its size (2 bytes, 4 once one is past 64 KB) and its chunk a
 * variable-length step from the chunk before; times are worked out from the file's runs of
 * equal-length samples. Once built, a table is never changed, so the player's thread can read it
 * while the loading thread does.
 */
internal class CompactSampleTable private constructor(
    private val sizes: SampleSizes,
    private val chunks: ChunkOffsets,
    private val times: TimeToSample,
    private val sampleToChunk: SampleToChunk,
    private val timescale: Long,
    /** How many samples can be played: the smallest count the tables agree on. */
    val sampleCount: Int,
) {
    /** The largest sample, for the decoder's input buffer. */
    val maxSize: Int = sizes.max

    /** The end of the last sample. */
    val durationUs: Long = toUs(times.timeOf(sampleCount))

    fun size(sample: Int): Int = sizes[sample]

    fun timeUs(sample: Int): Long = toUs(times.timeOf(sample))

    /** Where [sample] starts in the file. */
    fun offset(sample: Int): Long {
        val chunk = sampleToChunk.chunkOf(sample)
        var offset = chunks[chunk]
        for (i in sampleToChunk.firstSampleOf(chunk) until sample) offset += sizes[i]
        return offset
    }

    /** The last sample that starts at or before [timeUs] (the first one before the start). */
    fun indexAtOrBefore(timeUs: Long): Int {
        if (timeUs <= 0) return 0
        val mediaTime = scale(timeUs, timescale, MICROS_PER_SECOND)
        var index = times.sampleAtOrBefore(mediaTime).coerceIn(0, sampleCount - 1)
        // The division above rounds down, so a time that is exactly a sample's own lands one early.
        while (index + 1 < sampleCount && timeUs(index + 1) <= timeUs) index++
        return index
    }

    private fun toUs(time: Long): Long = scale(time, MICROS_PER_SECOND, timescale)

    /** [value] × [multiplier] / [divisor], through a double where the product would overflow. */
    private fun scale(value: Long, multiplier: Long, divisor: Long): Long =
        if (value != 0L && multiplier > Long.MAX_VALUE / kotlin.math.abs(value)) {
            (value.toDouble() * multiplier / divisor).toLong()
        } else {
            value * multiplier / divisor
        }

    /** Walks the samples in order, keeping where the current one starts. */
    inner class Cursor {
        var sample = 0
            private set
        var offset = 0L
            private set
        private var chunk = 0
        private var chunkEnd = 0

        init {
            moveTo(0)
        }

        fun moveTo(target: Int) {
            sample = target.coerceIn(0, sampleCount)
            if (sample == sampleCount) return
            chunk = sampleToChunk.chunkOf(sample)
            chunkEnd = sampleToChunk.firstSampleOf(chunk) + sampleToChunk.samplesIn(chunk)
            offset = this@CompactSampleTable.offset(sample)
        }

        fun next() {
            if (sample >= sampleCount) return
            val size = sizes[sample]
            sample++
            if (sample >= sampleCount) return
            if (sample < chunkEnd) {
                offset += size
            } else {
                moveTo(sample)
            }
        }
    }

    companion object {
        private const val MICROS_PER_SECOND = 1_000_000L

        /** A table from what the file's boxes held, or null where they don't fit together. */
        fun build(
            sizes: SampleSizes,
            chunks: ChunkOffsets,
            times: TimeToSample,
            sampleToChunk: SampleToChunk,
            timescale: Long,
        ): CompactSampleTable? {
            if (timescale <= 0 || chunks.count == 0) return null
            if (!sampleToChunk.finish(chunks.count)) return null
            val count = minOf(sizes.count.toLong(), times.sampleCount, sampleToChunk.sampleCount)
            if (count <= 0) return null
            return CompactSampleTable(sizes, chunks, times, sampleToChunk, timescale, count.toInt())
        }
    }
}

/** Every sample's size: two bytes each until one needs more, then four. */
internal class SampleSizes(capacity: Int) {
    private var narrow: CharArray? = CharArray(capacity)
    private var wide: IntArray? = null

    var count = 0
        private set
    var max = 0
        private set

    fun add(size: Int) {
        val n = narrow
        if (n != null) {
            if (count >= n.size) return
            if (size in 0..Char.MAX_VALUE.code) {
                n[count++] = size.toChar()
                if (size > max) max = size
                return
            }
            wide = IntArray(n.size) { if (it < count) n[it].code else 0 }
            narrow = null
        }
        val w = wide!!
        if (count >= w.size) return
        w[count++] = size
        if (size > max) max = size
    }

    operator fun get(sample: Int): Int = narrow?.let { it[sample].code } ?: wide!![sample]
}

/**
 * Where each chunk starts. Every [STRIDE]th is kept whole; the rest as a zigzag variable-length
 * step from the one before, which for an audiobook is a chunk's size and so a byte or two.
 */
internal class ChunkOffsets(expected: Int) {
    // A step is mostly one or two bytes; room for one and a half each, grown by half when short.
    private var steps = ByteArray(expected.coerceAtLeast(16) / 2 * 3)
    private var length = 0
    private var marks = LongArray(expected.coerceAtLeast(16) / STRIDE + 1)
    private var markAt = IntArray(marks.size)
    private var last = 0L

    var count = 0
        private set

    fun add(offset: Long) {
        if (count % STRIDE == 0) {
            val mark = count / STRIDE
            if (mark >= marks.size) {
                marks = marks.copyOf(marks.size * 2)
                markAt = markAt.copyOf(marks.size)
            }
            marks[mark] = offset
            markAt[mark] = length
        } else {
            val step = offset - last
            var zigzag = (step shl 1) xor (step shr 63)
            while (true) {
                if (length + 1 > steps.size) steps = steps.copyOf(steps.size + steps.size / 2)
                if (zigzag and 0x7FL.inv() == 0L) {
                    steps[length++] = zigzag.toByte()
                    break
                }
                steps[length++] = ((zigzag and 0x7F) or 0x80).toByte()
                zigzag = zigzag ushr 7
            }
        }
        last = offset
        count++
    }

    operator fun get(chunk: Int): Long {
        val mark = chunk / STRIDE
        var offset = marks[mark]
        var at = markAt[mark]
        repeat(chunk % STRIDE) {
            var zigzag = 0L
            var shift = 0
            while (true) {
                val b = steps[at++].toInt()
                zigzag = zigzag or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) break
                shift += 7
            }
            offset += (zigzag ushr 1) xor -(zigzag and 1)
        }
        return offset
    }

    private companion object {
        const val STRIDE = 64
    }
}

/** The file's `stts` runs (so many samples of such a length), with neighbours of one length merged. */
internal class TimeToSample {
    private var counts = LongArray(8)
    private var deltas = LongArray(8)
    private var firstSample = LongArray(8)
    private var firstTime = LongArray(8)
    private var runs = 0

    /** Samples the runs cover. */
    var sampleCount = 0L
        private set
    private var totalTime = 0L

    fun add(count: Long, delta: Long) {
        if (count <= 0) return
        if (runs > 0 && deltas[runs - 1] == delta) {
            counts[runs - 1] += count
        } else {
            if (runs == counts.size) {
                counts = counts.copyOf(runs * 2)
                deltas = deltas.copyOf(runs * 2)
                firstSample = firstSample.copyOf(runs * 2)
                firstTime = firstTime.copyOf(runs * 2)
            }
            counts[runs] = count
            deltas[runs] = delta
            firstSample[runs] = sampleCount
            firstTime[runs] = totalTime
            runs++
        }
        sampleCount += count
        totalTime += count * delta
    }

    /** When [sample] starts, in the track's timescale; [sampleCount] gives the end of the last. */
    fun timeOf(sample: Int): Long {
        if (runs == 0) return 0
        val run = runContaining(sample.toLong())
        return firstTime[run] + (sample - firstSample[run]) * deltas[run]
    }

    /** The last sample starting at or before [time]. */
    fun sampleAtOrBefore(time: Long): Int {
        if (runs == 0) return 0
        var lo = 0
        var hi = runs - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (firstTime[mid] <= time) lo = mid else hi = mid - 1
        }
        val delta = deltas[lo]
        val within = if (delta == 0L) 0L else ((time - firstTime[lo]) / delta).coerceIn(0, counts[lo] - 1)
        return (firstSample[lo] + within).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun runContaining(sample: Long): Int {
        var lo = 0
        var hi = runs - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (firstSample[mid] <= sample) lo = mid else hi = mid - 1
        }
        return lo
    }
}

/** The file's `stsc` runs: from this chunk on, each chunk holds so many samples. */
internal class SampleToChunk {
    private var firstChunks = LongArray(8)
    private var perChunk = LongArray(8)
    private var runs = 0
    private var firstSample = LongArray(0)
    private var chunkCount = 0
    private var valid = true

    /** Samples the chunks hold, once [finish] has run. */
    var sampleCount = 0L
        private set

    /** One `stsc` entry; [firstChunk] counts from 1, as the file does. */
    fun add(firstChunk: Long, samplesPerChunk: Long) {
        // Runs start at ever later chunks; the first at chunk 1 (checked in [finish]).
        if (firstChunk < 1 || samplesPerChunk < 0 || (runs > 0 && firstChunk - 1 <= firstChunks[runs - 1])) {
            valid = false
            return
        }
        if (runs == firstChunks.size) {
            firstChunks = firstChunks.copyOf(runs * 2)
            perChunk = perChunk.copyOf(runs * 2)
        }
        firstChunks[runs] = firstChunk - 1
        perChunk[runs] = samplesPerChunk
        runs++
    }

    /** Ties the runs to the file's [chunks] chunks; false where they don't fit. */
    fun finish(chunks: Int): Boolean {
        if (!valid || runs == 0 || firstChunks[0] != 0L) return false
        // Runs that start past the last chunk hold nothing.
        while (runs > 0 && firstChunks[runs - 1] >= chunks) runs--
        if (runs == 0) return false
        chunkCount = chunks
        firstSample = LongArray(runs)
        var samples = 0L
        for (run in 0 until runs) {
            firstSample[run] = samples
            samples += chunksIn(run) * perChunk[run]
        }
        sampleCount = samples
        return true
    }

    /** The chunk [sample] is in. */
    fun chunkOf(sample: Int): Int {
        val run = runForSample(sample.toLong())
        val per = perChunk[run]
        val within = if (per == 0L) 0L else (sample - firstSample[run]) / per
        return (firstChunks[run] + within).toInt()
    }

    fun firstSampleOf(chunk: Int): Int {
        val run = runForChunk(chunk.toLong())
        return (firstSample[run] + (chunk - firstChunks[run]) * perChunk[run]).toInt()
    }

    fun samplesIn(chunk: Int): Int = perChunk[runForChunk(chunk.toLong())].toInt()

    private fun chunksIn(run: Int): Long =
        (if (run + 1 < runs) firstChunks[run + 1] else chunkCount.toLong()) - firstChunks[run]

    private fun runForChunk(chunk: Long): Int {
        var lo = 0
        var hi = runs - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (firstChunks[mid] <= chunk) lo = mid else hi = mid - 1
        }
        return lo
    }

    private fun runForSample(sample: Long): Int {
        var lo = 0
        var hi = runs - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            // A run of empty chunks starts at the same sample as the run after it, so the last run
            // starting at or before [sample] is never an empty one.
            if (firstSample[mid] <= sample) lo = mid else hi = mid - 1
        }
        return lo
    }
}
