package net.dexxicon.reader.core.media

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #872 — the compact sample table of a very long audiobook file. */
class CompactSampleTableTest {

    @Test
    fun sizesStayTwoBytesUntilOneIsLarger() {
        val sizes = SampleSizes(5)
        listOf(10, 65_535, 0, 70_000, 12).forEach(sizes::add)
        assertThat((0 until 5).map(sizes::get)).containsExactly(10, 65_535, 0, 70_000, 12).inOrder()
        assertThat(sizes.max).isEqualTo(70_000)
        assertThat(sizes.count).isEqualTo(5)
        // Past the count the file declared, more are ignored.
        sizes.add(4)
        assertThat(sizes.count).isEqualTo(5)
    }

    @Test
    fun chunkOffsetsComeBackAsWritten() {
        val written = ArrayList<Long>()
        var offset = 1_000L
        repeat(1_000) { i ->
            // Mostly small steps, some back, some huge (past 4 GB).
            offset += when {
                i % 97 == 0 -> -500L
                i % 301 == 0 -> 5_000_000_000L
                else -> (i % 400).toLong()
            }
            written += offset
        }
        val chunks = ChunkOffsets(10)
        written.forEach(chunks::add)
        assertThat(chunks.count).isEqualTo(written.size)
        written.forEachIndexed { i, expected -> assertThat(chunks[i]).isEqualTo(expected) }
    }

    @Test
    fun timesFromRunsMergeEqualNeighbours() {
        val times = TimeToSample()
        times.add(3, 1024)
        times.add(2, 1024)
        times.add(0, 99)
        times.add(1, 512)
        assertThat(times.sampleCount).isEqualTo(6)
        assertThat((0..6).map(times::timeOf)).containsExactly(0L, 1024L, 2048L, 3072L, 4096L, 5120L, 5632L).inOrder()
        assertThat(times.sampleAtOrBefore(0)).isEqualTo(0)
        assertThat(times.sampleAtOrBefore(1023)).isEqualTo(0)
        assertThat(times.sampleAtOrBefore(1024)).isEqualTo(1)
        assertThat(times.sampleAtOrBefore(5200)).isEqualTo(5)
        assertThat(times.sampleAtOrBefore(1_000_000)).isEqualTo(5)
    }

    @Test
    fun samplesFindTheirChunks() {
        // Chunks 0-1 hold 3 samples each, 2-3 none, 4 onwards 2 each.
        val stsc = SampleToChunk()
        stsc.add(1, 3)
        stsc.add(3, 0)
        stsc.add(5, 2)
        assertThat(stsc.finish(7)).isTrue()
        assertThat(stsc.sampleCount).isEqualTo(3 * 2 + 0 + 2 * 3)
        assertThat((0 until 12).map(stsc::chunkOf)).containsExactly(0, 0, 0, 1, 1, 1, 4, 4, 5, 5, 6, 6).inOrder()
        assertThat((0 until 7).map(stsc::firstSampleOf)).containsExactly(0, 3, 6, 6, 6, 8, 10).inOrder()
        assertThat(stsc.samplesIn(3)).isEqualTo(0)
        assertThat(stsc.samplesIn(6)).isEqualTo(2)
    }

    @Test
    fun runsOutOfOrderAreRefused() {
        val stsc = SampleToChunk()
        stsc.add(1, 3)
        stsc.add(1, 2)
        assertThat(stsc.finish(4)).isFalse()

        val notFromTheStart = SampleToChunk()
        notFromTheStart.add(2, 3)
        assertThat(notFromTheStart.finish(4)).isFalse()
    }

    @Test
    fun tableGivesOffsetsTimesAndAWalkInOrder() {
        // 10 samples of 10..19 bytes, 4 to a chunk, chunks at 100, 500 and 900.
        val sizes = SampleSizes(10).apply { (0 until 10).forEach { add(10 + it) } }
        val chunks = ChunkOffsets(3).apply { listOf(100L, 500L, 900L).forEach(::add) }
        val times = TimeToSample().apply { add(10, 1000) }
        val stsc = SampleToChunk().apply { add(1, 4) }
        val table = CompactSampleTable.build(sizes, chunks, times, stsc, timescale = 1000)!!

        assertThat(table.sampleCount).isEqualTo(10)
        assertThat(table.durationUs).isEqualTo(10_000_000)
        assertThat(table.maxSize).isEqualTo(19)
        val expected = listOf(100L, 110L, 121L, 133L, 500L, 514L, 529L, 545L, 900L, 918L)
        assertThat((0 until 10).map(table::offset)).isEqualTo(expected)
        assertThat(table.timeUs(3)).isEqualTo(3_000_000)
        assertThat(table.indexAtOrBefore(3_500_000)).isEqualTo(3)
        assertThat(table.indexAtOrBefore(3_000_000)).isEqualTo(3)
        assertThat(table.indexAtOrBefore(-5)).isEqualTo(0)
        assertThat(table.indexAtOrBefore(99_000_000)).isEqualTo(9)

        val walked = ArrayList<Long>()
        val cursor = table.Cursor()
        while (cursor.sample < table.sampleCount) {
            walked += cursor.offset
            cursor.next()
        }
        assertThat(walked).isEqualTo(expected)
        cursor.moveTo(6)
        assertThat(cursor.offset).isEqualTo(529L)
        cursor.next()
        cursor.next()
        assertThat(cursor.offset).isEqualTo(900L)
    }

    @Test
    fun tableKeepsToTheSamplesEveryBoxCovers() {
        // The sizes say 10 samples, but the chunks only hold 8.
        val sizes = SampleSizes(10).apply { repeat(10) { add(5) } }
        val chunks = ChunkOffsets(2).apply { add(0); add(40) }
        val times = TimeToSample().apply { add(10, 1) }
        val stsc = SampleToChunk().apply { add(1, 4) }
        val table = CompactSampleTable.build(sizes, chunks, times, stsc, timescale = 1)!!
        assertThat(table.sampleCount).isEqualTo(8)
    }

    @Test
    fun aWholeAudiobookFitsInAFewBytesASample() {
        // 60 hours of 44.1 kHz AAC: about 9.3 million samples, 20 to a chunk.
        val count = (60L * 3600 * 44_100 / 1024).toInt()
        val runtime = Runtime.getRuntime()
        System.gc()
        val before = runtime.totalMemory() - runtime.freeMemory()
        val sizes = SampleSizes(count)
        val chunks = ChunkOffsets(count / 20 + 1)
        var offset = 4_096L
        for (i in 0 until count) {
            val size = 150 + i % 60
            sizes.add(size)
            if (i % 20 == 0) chunks.add(offset)
            offset += size
        }
        val table = CompactSampleTable.build(
            sizes,
            chunks,
            TimeToSample().apply { add(count.toLong(), 1024) },
            SampleToChunk().apply { add(1, 20) },
            timescale = 44_100,
        )!!
        System.gc()
        val used = runtime.totalMemory() - runtime.freeMemory() - before
        assertThat(table.sampleCount).isEqualTo(count)
        // Media3's own reader would need well over 200 MB for this.
        assertThat(used).isLessThan(40L * 1024 * 1024)
        assertThat(table.durationUs / 3_600_000_000.0).isWithin(0.01).of(60.0)
        val last = count - 1
        assertThat(table.offset(last)).isEqualTo(offset - (150 + last % 60))
    }
}
