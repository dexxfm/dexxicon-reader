package net.dexxicon.reader.feature.reader.epub

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.IOException
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.dexxicon.reader.shared.reader.readalong.ai.AiTrack
import net.dexxicon.reader.shared.reader.readalong.ai.ReadAlongPcm
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * issue #870 — the audiobook's sound for the listening model, on Android: a stretch of one of its
 * files decoded by the phone (MediaExtractor and MediaCodec, so whatever the player plays: M4B,
 * MP3, …), made mono and 16 kHz. A downloaded file is read from the phone; a streamed one by HTTP
 * ranges through the app's signed-in client, only the part needed.
 */
internal class ReadAlongAiPcm(
    private val tracks: List<AiTrack>,
    private val httpClient: OkHttpClient,
) : ReadAlongPcm {

    override suspend fun read(track: Int, fromSeconds: Double, toSeconds: Double): FloatArray? = withContext(Dispatchers.IO) {
        val url = tracks.getOrNull(track)?.url ?: return@withContext null
        val extractor = MediaExtractor()
        var source: HttpRangeSource? = null
        try {
            when {
                url.startsWith("http://") || url.startsWith("https://") -> {
                    source = HttpRangeSource(httpClient, url)
                    extractor.setDataSource(source)
                }
                url.startsWith("file://") -> extractor.setDataSource(android.net.Uri.parse(url).path ?: return@withContext null)
                else -> extractor.setDataSource(url)
            }
            decode(extractor, fromSeconds, toSeconds)
        } finally {
            extractor.release()
            source?.close()
        }
    }

    private suspend fun decode(extractor: MediaExtractor, fromSeconds: Double, toSeconds: Double): FloatArray? {
        val index = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: return null
        val format = extractor.getTrackFormat(index)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
        extractor.selectTrack(index)
        val fromUs = (fromSeconds * 1_000_000).toLong()
        val toUs = (toSeconds * 1_000_000).toLong()
        extractor.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val codec = MediaCodec.createDecoderByType(mime)
        val out = Resampler(fromUs, toUs)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            while (!outputDone) {
                kotlin.coroutines.coroutineContext.ensureActive()
                // Every free input buffer is filled at once, and every ready output taken, so the
                // decoder never sits waiting on one frame at a time (that made 5 minutes take a minute).
                var fed = false
                while (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(0)
                    if (inIndex < 0) break
                    val buffer = codec.getInputBuffer(inIndex)!!
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0 || extractor.sampleTime > toUs + PAST_END_US) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                    fed = true
                }
                var outIndex = codec.dequeueOutputBuffer(info, if (fed) 0 else TIMEOUT_US)
                while (outIndex != MediaCodec.INFO_TRY_AGAIN_LATER && !outputDone) {
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val now = codec.outputFormat
                            rate = now.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = now.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            if (now.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = now.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                        outIndex >= 0 -> {
                            val buffer = codec.getOutputBuffer(outIndex)
                            if (buffer != null && info.size > 0) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                buffer.order(ByteOrder.nativeOrder())
                                if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                    val f = buffer.asFloatBuffer()
                                    val frames = FloatArray(f.remaining())
                                    f.get(frames)
                                    out.add(frames, channels, rate, info.presentationTimeUs)
                                } else {
                                    val s = buffer.asShortBuffer()
                                    val shorts = ShortArray(s.remaining())
                                    s.get(shorts)
                                    out.add(FloatArray(shorts.size) { shorts[it] / 32768f }, channels, rate, info.presentationTimeUs)
                                }
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || out.full) outputDone = true
                        }
                    }
                    if (!outputDone) outIndex = codec.dequeueOutputBuffer(info, 0)
                }
            }
        } catch (e: IllegalStateException) {
            throw IOException("The audio couldn't be decoded: ${e.message}", e)
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
        return out.samples()
    }

    /**
     * Mono 16 kHz from whatever the file is, from [fromUs] to [toUs]: each output sample is the
     * average of the input around it (enough of a filter for speech going down from 44.1 kHz).
     */
    private class Resampler(private val fromUs: Long, private val toUs: Long) {
        private val wanted = ((toUs - fromUs) * OUT_RATE / 1_000_000L).toInt().coerceAtLeast(0)
        private val out = FloatArray(wanted)
        private val counts = IntArray(wanted)
        val full: Boolean get() = lastWritten >= wanted - 1
        private var lastWritten = -1

        fun add(interleaved: FloatArray, channels: Int, rate: Int, startUs: Long) {
            if (channels <= 0 || rate <= 0) return
            val frames = interleaved.size / channels
            for (f in 0 until frames) {
                val us = startUs + f * 1_000_000L / rate
                if (us < fromUs) continue
                if (us >= toUs) {
                    lastWritten = wanted
                    return
                }
                var sum = 0f
                for (c in 0 until channels) sum += interleaved[f * channels + c]
                val at = ((us - fromUs) * OUT_RATE / 1_000_000L).toInt()
                if (at in 0 until wanted) {
                    out[at] += sum / channels
                    counts[at]++
                    lastWritten = max(lastWritten, at)
                }
            }
        }

        fun samples(): FloatArray? {
            if (lastWritten < 0) return null
            val n = min(wanted, lastWritten + 1)
            var last = 0f
            return FloatArray(n) { i ->
                if (counts[i] > 0) (out[i] / counts[i]).also { last = it } else last
            }
        }
    }

    /**
     * A file on a server, read in blocks by HTTP range as MediaExtractor asks for them (it reads
     * the index at the file's start or end, then the stretch wanted), a few kept for re-reads.
     */
    private class HttpRangeSource(private val client: OkHttpClient, private val url: String) : MediaDataSource() {
        private var length: Long = -1
        private val blocks = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean = size > MAX_BLOCKS
        }

        override fun getSize(): Long {
            if (length < 0) fetch(0)
            return length
        }

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            val total = getSize()
            if (total in 0..position) return -1
            var done = 0
            while (done < size) {
                val at = position + done
                if (total in 0..at) break
                val start = at - at % BLOCK
                val block = blocks[start] ?: fetch(start)
                val inBlock = (at - start).toInt()
                if (inBlock >= block.size) break
                val n = min(size - done, block.size - inBlock)
                System.arraycopy(block, inBlock, buffer, offset + done, n)
                done += n
            }
            return if (done == 0) -1 else done
        }

        private fun fetch(start: Long): ByteArray {
            val request = Request.Builder().url(url).header("Range", "bytes=$start-${start + BLOCK - 1}").build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("No body")
                if (response.code == 206) {
                    response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()?.let { length = it }
                    val bytes = body.bytes()
                    blocks[start] = bytes
                    return bytes
                }
                // A server that ignores ranges sends the whole file: kept in blocks (small files only).
                val all = body.bytes()
                length = all.size.toLong()
                var at = 0L
                while (at < all.size) {
                    blocks[at] = all.copyOfRange(at.toInt(), min(all.size, (at + BLOCK).toInt()))
                    at += BLOCK
                }
                return blocks[start] ?: ByteArray(0)
            }
        }

        override fun close() {
            blocks.clear()
        }

        private companion object {
            const val BLOCK = 512L * 1024
            const val MAX_BLOCKS = 48
        }
    }

    private companion object {
        const val OUT_RATE = 16_000L
        const val TIMEOUT_US = 10_000L

        /** Fed this far past the end, so the decoder's last frames reach it. */
        const val PAST_END_US = 500_000L
    }
}
