package net.dexxicon.reader.core.reader

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.concurrent.thread

/**
 * issue #923 — a CBR on a server that can be read while it downloads. The file comes down from
 * start to end into [part]; a read further on than that is asked for by itself, when the server
 * gives out parts of files, and otherwise waits. So a comic's list of pages (a few bytes at each
 * page) and the page being read come long before the whole file.
 *
 * [onArrived] gets [part] once it's all here. [close] stops the download and lets go of any reader
 * that is waiting; what had arrived of an unfinished file is deleted.
 */
internal class ArrivingFile(
    private val client: OkHttpClient,
    private val url: String,
    private val part: File,
    private val onArrived: (File) -> Unit,
) : RarSource {
    private class Stretch(val start: Long, val bytes: ByteArray) {
        operator fun contains(position: Long) = position >= start && position < start + bytes.size
    }

    private val lock = Object()
    private val download: Call = client.newCall(Request.Builder().url(url).build())
    private val body: Response = download.execute()
    override val length: Long
    private val reader: RandomAccessFile

    // Guarded by [lock].
    private var arrived = 0L
    private var stopped: IOException? = null
    private var closed = false
    private var asking: Call? = null

    // Only the reading thread's.
    private var givesParts = true
    private var expected = 0L
    private val stretches = ArrayDeque<Stretch>()

    init {
        try {
            if (!body.isSuccessful) throw IOException("HTTP ${body.code} fetching comic")
            length = body.body.contentLength()
            // Without its length the archive can't be read before it's all here.
            if (length <= 0L) throw IOException("The server didn't say how long the comic is")
            reader = RandomAccessFile(part, "r")
        } catch (t: Throwable) {
            body.close()
            throw t
        }
        thread(name = "comic-download", isDaemon = true) { receive() }
    }

    private fun receive() {
        try {
            part.outputStream().use { sink ->
                body.body.byteStream().use { source ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        sink.write(buffer, 0, read)
                        synchronized(lock) {
                            arrived += read
                            lock.notifyAll()
                        }
                    }
                }
            }
            val keep = synchronized(lock) {
                if (arrived < length) stopped = IOException("The comic's download was cut short")
                !closed && stopped == null
            }
            if (keep) runCatching { onArrived(part) } else part.delete()
        } catch (e: IOException) {
            synchronized(lock) {
                stopped = e
                if (closed) part.delete()
            }
        } finally {
            synchronized(lock) { lock.notifyAll() }
        }
    }

    override fun expect(count: Long) {
        expected = count
    }

    override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
        if (position >= length) return -1
        if (count == 0) return 0
        while (true) {
            synchronized(lock) {
                if (closed) throw IOException("The comic was closed")
                if (arrived > position) return readArrived(position, buffer, offset, minOf(count.toLong(), arrived - position).toInt())
            }
            stretches.firstOrNull { position in it }?.let { stretch ->
                val from = (position - stretch.start).toInt()
                val size = minOf(count, stretch.bytes.size - from)
                stretch.bytes.copyInto(buffer, offset, from, from + size)
                return size
            }
            val alone = synchronized(lock) { givesParts && (stopped != null || position - arrived > SOON) }
            if (alone) {
                askFor(position, maxOf(count.toLong(), expected + SMALL, SMALL))
                continue
            }
            synchronized(lock) {
                if (arrived <= position && !closed) {
                    stopped?.let { throw IOException("The comic's download stopped", it) }
                    lock.wait()
                }
            }
        }
    }

    private fun readArrived(position: Long, buffer: ByteArray, offset: Int, count: Int): Int {
        reader.seek(position)
        return reader.read(buffer, offset, count)
    }

    /** [count] bytes at [position], from the server by themselves; or finds that it doesn't do that. */
    private fun askFor(position: Long, count: Long) {
        expected = 0
        val last = minOf(position + count, length) - 1
        val call = client.newCall(Request.Builder().url(url).header("Range", "bytes=$position-$last").build())
        synchronized(lock) {
            if (closed) throw IOException("The comic was closed")
            asking = call
        }
        try {
            val bytes = call.execute().use { if (it.code == HTTP_PARTIAL) it.body.bytes() else null }
            if (bytes == null || bytes.isEmpty()) {
                givesParts = false
                return
            }
            while (stretches.size >= KEPT_STRETCHES) stretches.removeFirst()
            stretches.addLast(Stretch(position, bytes))
        } catch (e: IOException) {
            // The download may still bring it; if that has stopped too, there's nothing to wait for.
            if (synchronized(lock) { closed || stopped != null }) throw e
            givesParts = false
        } finally {
            synchronized(lock) { asking = null }
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            asking?.cancel()
            runCatching { reader.close() }
            // One still downloading is deleted as that stops.
            if (stopped != null) part.delete() else if (arrived < length) download.cancel()
            lock.notifyAll()
        }
    }

    private companion object {
        const val HTTP_PARTIAL = 206

        /** Enough for a page's header in the archive. */
        const val SMALL = 4L * 1024

        /** The download gets to anything this near by itself, sooner than it could be asked for. */
        const val SOON = 64L * 1024
        const val KEPT_STRETCHES = 4
    }
}
