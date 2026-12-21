package net.dexxicon.reader.core.media

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.Mp4Extractor
import com.google.common.truth.Truth.assertThat
import java.io.EOFException
import java.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** issue #872 — a very long MP4 audiobook read through the compact table, against Media3's reader. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LongAudioMp4ExtractorTest {

    @Test
    fun compactTablePlaysTheSameSamplesAsMedia3() {
        val file = TestMp4(sampleCount = 200, samplesPerChunk = 3, gapBetweenChunks = 5, chapterTrackFirst = true)
        val bytes = file.bytes()

        val ours = extract(LongAudioMp4Extractor(Mp4Extractor(), minSamples = 100), bytes)
        val media3 = extract(Mp4Extractor(), bytes)

        assertThat(ours.extractor.underlyingImplementation).isInstanceOf(LongAudioMp4Extractor::class.java)
        val audio = ours.audio()
        assertThat(ours.tracks).hasSize(1)
        assertThat(audio.samples).hasSize(200)
        assertThat(audio.samples).isEqualTo(media3.audio().samples)
        assertThat(audio.format!!.sampleMimeType).isEqualTo(MimeTypes.AUDIO_AAC)
        assertThat(audio.format!!.sampleRate).isEqualTo(44_100)
        assertThat(audio.format!!.channelCount).isEqualTo(2)
        assertThat(audio.format!!.initializationData.single()).isEqualTo(byteArrayOf(0x12, 0x10))
        assertThat(audio.format!!.maxInputSize).isAtLeast(49)
        audio.samples.forEachIndexed { i, sample -> sample.assertIs(file, i) }
    }

    @Test
    fun moovAfterTheAudioAndLongOffsets() {
        val file = TestMp4(sampleCount = 150, samplesPerChunk = 1, moovAtEnd = true, longOffsets = true)
        val ours = extract(LongAudioMp4Extractor(Mp4Extractor(), minSamples = 100), file.bytes())

        assertThat(ours.extractor.underlyingImplementation).isInstanceOf(LongAudioMp4Extractor::class.java)
        val samples = ours.audio().samples
        assertThat(samples).hasSize(150)
        samples.forEachIndexed { i, sample -> sample.assertIs(file, i) }
    }

    @Test
    fun seekMapCoversTheWholeBookAndLandsOnTheSamplePlaying() {
        val file = TestMp4(sampleCount = 300, samplesPerChunk = 4, gapBetweenChunks = 3)
        val bytes = file.bytes()
        val run = extract(LongAudioMp4Extractor(Mp4Extractor(), minSamples = 100), bytes)
        val seekMap = run.seekMap!!

        // 299 full samples and a half-length last one.
        val expectedDurationUs = (299L * 1024 + 512) * 1_000_000L / 44_100
        assertThat(seekMap.durationUs).isEqualTo(expectedDurationUs)
        assertThat(seekMap.isSeekable).isTrue()

        // Partway through sample 157.
        val timeUs = file.timeUsOf(157) + 5_000
        val points = seekMap.getSeekPoints(timeUs)
        assertThat(points.first.timeUs).isEqualTo(file.timeUsOf(157))
        assertThat(points.second.timeUs).isEqualTo(file.timeUsOf(158))

        // Seeking there, as the player does, starts output at sample 157.
        val after = run.continueFrom(points.first.position, timeUs)
        assertThat(after.first().timeUs).isEqualTo(file.timeUsOf(157))
        after.forEachIndexed { i, sample -> sample.assertIs(file, 157 + i) }
        assertThat(after).hasSize(300 - 157)

        // Exactly on a sample, and past the end.
        assertThat(seekMap.getSeekPoints(file.timeUsOf(42)).first.timeUs).isEqualTo(file.timeUsOf(42))
        assertThat(seekMap.getSeekPoints(expectedDurationUs * 2).first.timeUs).isEqualTo(file.timeUsOf(299))
    }

    @Test
    fun aShortFileGoesToMedia3() {
        val file = TestMp4(sampleCount = 50)
        val bytes = file.bytes()
        val ours = extract(LongAudioMp4Extractor(Mp4Extractor(), minSamples = 100), bytes)
        val media3 = extract(Mp4Extractor(), bytes)

        assertThat(ours.extractor.underlyingImplementation).isInstanceOf(Mp4Extractor::class.java)
        assertThat(ours.audio().samples).isEqualTo(media3.audio().samples)
        assertThat(ours.audio().format).isEqualTo(media3.audio().format)
    }

    @Test
    fun aShortFileWithItsMoovLastGoesToMedia3() {
        val file = TestMp4(sampleCount = 50, moovAtEnd = true)
        val bytes = file.bytes()
        val ours = extract(LongAudioMp4Extractor(Mp4Extractor(), minSamples = 100), bytes)

        assertThat(ours.extractor.underlyingImplementation).isInstanceOf(Mp4Extractor::class.java)
        assertThat(ours.audio().samples).isEqualTo(extract(Mp4Extractor(), bytes).audio().samples)
    }

    @Test
    fun aDroppedConnectionCarriesOnWhereItStopped() {
        val file = TestMp4(sampleCount = 220, samplesPerChunk = 2)
        val bytes = file.bytes()
        val clean = extract(LongAudioMp4Extractor(Mp4Extractor(), minSamples = 100), bytes).audio().samples

        // Inside the moov's tables, and inside a sample in mdat.
        for (failAt in listOf(700L, bytes.size - 1500L)) {
            val run = extract(LongAudioMp4Extractor(Mp4Extractor(), minSamples = 100), bytes, failAt = failAt)
            assertThat(run.failures).isEqualTo(1)
            assertThat(run.audio().samples).isEqualTo(clean)
        }
    }

    @Test
    fun factoryWrapsOnlyTheMp4Reader() {
        val extractors = AudiobookExtractorsFactory().createExtractors()
        val wrapped = extractors.filterIsInstance<LongAudioMp4Extractor>()
        assertThat(wrapped).hasSize(1)
        assertThat(extractors.none { it is Mp4Extractor }).isTrue()
        assertThat(extractors.size).isGreaterThan(5)
    }

    // --- running an extractor the way Media3's progressive loader does ---

    private inner class Run(val extractor: Extractor, val bytes: ByteArray, val output: Output, val failures: Int) {
        val tracks get() = output.tracks
        val seekMap get() = output.seekMap

        fun audio(): Track = output.tracks.values.single { it.type == C.TRACK_TYPE_AUDIO }

        /** A seek, then reading on to the end; returns what came out after it. */
        fun continueFrom(position: Long, timeUs: Long): List<Sample> {
            val track = audio()
            val before = track.samples.size
            extractor.seek(position, timeUs)
            readToEnd(extractor, bytes, position, PositionHolder(), Failure(null))
            return track.samples.drop(before)
        }
    }

    private fun extract(extractor: Extractor, bytes: ByteArray, failAt: Long? = null): Run {
        val sniffInput = input(bytes, 0, Failure(null))
        assertThat(extractor.sniff(sniffInput)).isTrue()
        val output = Output()
        extractor.init(output)
        val failure = Failure(failAt)
        readToEnd(extractor, bytes, 0, PositionHolder(), failure)
        return Run(extractor, bytes, output, failure.count)
    }

    private class Failure(val at: Long?) {
        var count = 0
    }

    private fun readToEnd(extractor: Extractor, bytes: ByteArray, from: Long, holder: PositionHolder, failure: Failure) {
        var input = input(bytes, from, failure)
        var steps = 0
        while (true) {
            check(steps++ < 1_000_000) { "no end" }
            val result = try {
                extractor.read(input, holder)
            } catch (e: IOException) {
                if (e is EOFException) throw e
                // As the loader retries: a fresh request from where the input had got to.
                input = input(bytes, input.position, failure)
                continue
            }
            when (result) {
                Extractor.RESULT_SEEK -> input = input(bytes, holder.position, failure)
                Extractor.RESULT_END_OF_INPUT -> return
            }
        }
    }

    private fun input(bytes: ByteArray, from: Long, failure: Failure): ExtractorInput {
        val reader = object : DataReader {
            var at = from.toInt()
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (at >= bytes.size) return C.RESULT_END_OF_INPUT
                var n = minOf(length, bytes.size - at)
                val failAt = failure.at
                if (failAt != null && failure.count == 0 && at + n > failAt) {
                    if (at >= failAt) {
                        failure.count++
                        throw IOException("connection dropped")
                    }
                    n = (failAt - at).toInt()
                }
                System.arraycopy(bytes, at, buffer, offset, n)
                at += n
                return n
            }
        }
        return DefaultExtractorInput(reader, from, bytes.size.toLong())
    }

    internal data class Sample(val timeUs: Long, val flags: Int, val data: List<Byte>) {
        fun assertIs(file: TestMp4, index: Int) {
            assertThat(timeUs).isEqualTo(file.timeUsOf(index))
            assertThat(flags and C.BUFFER_FLAG_KEY_FRAME).isNotEqualTo(0)
            assertThat(data).hasSize(file.sizeOf(index))
            data.forEachIndexed { at, b -> assertThat(b).isEqualTo(file.byteOf(index, at)) }
        }
    }

    private class Track(val type: Int) : TrackOutput {
        var format: Format? = null
        val samples = ArrayList<Sample>()
        private val pending = ArrayList<Byte>()

        override fun format(format: Format) {
            this.format = format
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val buffer = ByteArray(length)
            val read = input.read(buffer, 0, length)
            if (read == C.RESULT_END_OF_INPUT) {
                if (allowEndOfInput) return C.RESULT_END_OF_INPUT
                throw EOFException()
            }
            for (i in 0 until read) pending += buffer[i]
            return read
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            repeat(length) { pending += data.readUnsignedByte().toByte() }
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            val end = pending.size - offset
            // Media3 marks the last sample; only the key-frame flag matters here.
            samples += Sample(timeUs, flags and C.BUFFER_FLAG_KEY_FRAME, pending.subList(end - size, end).toList())
            repeat(end) { pending.removeAt(0) }
        }
    }

    private class Output : ExtractorOutput {
        val tracks = LinkedHashMap<Int, Track>()
        var seekMap: SeekMap? = null

        override fun track(id: Int, type: Int): TrackOutput = tracks.getOrPut(id) { Track(type) }

        override fun endTracks() = Unit

        override fun seekMap(seekMap: SeekMap) {
            this.seekMap = seekMap
        }
    }
}
