package net.dexxicon.reader.core.reader

import com.google.common.truth.Truth.assertThat
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** issue #923 — a CBR on a server is read while it's still downloading. */
class ArrivingFileTest {

    @get:Rule val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val client = OkHttpClient()
    private val content = ByteArray(600_000) { (it % 251 xor (it shr 8)).toByte() }
    private val arrived = CountDownLatch(1)

    @After
    fun stop() = server.shutdown()

    /** [slow]: the whole file crawls (64 KB, then a minute). [parts]: ranges are honoured. */
    private fun serve(slow: Boolean, parts: Boolean, cut: Boolean = false) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val range = request.getHeader("Range")?.removePrefix("bytes=")?.split("-")?.map(String::toInt)
                if (range != null && parts) {
                    val (from, to) = range
                    return MockResponse().setResponseCode(206).setBody(Buffer().write(content, from, to - from + 1))
                }
                return MockResponse().setBody(Buffer().write(content)).apply {
                    if (slow) throttleBody(64 * 1024L, 60, TimeUnit.SECONDS)
                    if (cut) setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                }
            }
        }
    }

    private fun open(part: File = tmp.newFile()) =
        ArrivingFile(client, server.url("/comic.cbr").toString(), part) { arrived.countDown() }

    private fun RarSource.bytes(position: Int, count: Int): ByteArray {
        val out = ByteArray(count)
        var done = 0
        while (done < count) {
            val read = read((position + done).toLong(), out, done, count - done)
            if (read <= 0) break
            done += read
        }
        return out.copyOf(done)
    }

    private fun part(position: Int, count: Int) = content.copyOfRange(position, position + count)

    @Test
    fun `the end is read long before it has downloaded`() {
        serve(slow = true, parts = true)
        open().use { file ->
            assertThat(file.length).isEqualTo(content.size.toLong())
            assertThat(file.bytes(550_000, 100)).isEqualTo(part(550_000, 100))
            assertThat(file.bytes(0, 100)).isEqualTo(part(0, 100))
            assertThat(arrived.count).isEqualTo(1)
        }
    }

    @Test
    fun `what will be read is fetched in one go`() {
        serve(slow = true, parts = true)
        open().use { file ->
            file.expect(100_000)
            assertThat(file.bytes(400_000, 100_000)).isEqualTo(part(400_000, 100_000))
        }
        // The file, and the one part of it.
        assertThat(server.requestCount).isEqualTo(2)
    }

    @Test
    fun `a server that only sends whole files is waited for`() {
        serve(slow = false, parts = false)
        val part = tmp.newFile()
        open(part).use { file ->
            assertThat(file.bytes(550_000, 50_000)).isEqualTo(part(550_000, 50_000))
            assertThat(file.bytes(599_990, 100)).isEqualTo(part(599_990, 10))
            assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue()
            assertThat(part.readBytes()).isEqualTo(content)
        }
    }

    @Test
    fun `after a download that breaks off, the rest is asked for`() {
        serve(slow = false, parts = true, cut = true)
        open().use { file ->
            assertThat(file.bytes(0, content.size)).isEqualTo(content)
            assertThat(arrived.count).isEqualTo(1)
        }
    }

    @Test
    fun `a download that breaks off with nothing to ask fails rather than waits`() {
        serve(slow = false, parts = false, cut = true)
        val part = tmp.newFile()
        val file = open(part)
        assertThrows(IOException::class.java) { file.bytes(599_000, 100) }
        file.close()
        assertThat(part.exists()).isFalse()
    }

    @Test
    fun `closing lets go of a read that is waiting`() {
        serve(slow = true, parts = false)
        val file = open()
        val failed = CountDownLatch(1)
        thread { runCatching { file.bytes(599_000, 100) }.onFailure { failed.countDown() } }
        Thread.sleep(200)
        file.close()
        assertThat(failed.await(10, TimeUnit.SECONDS)).isTrue()
    }

    @Test
    fun `a refused comic is an error at once`() {
        server.enqueue(MockResponse().setResponseCode(404))
        assertThrows(IOException::class.java) { open() }
    }
}
