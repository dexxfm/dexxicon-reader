package net.dexxicon.reader.core.media.relay

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import org.junit.After
import org.junit.Test

/** Runs the real server on this machine's loopback address. */
class RelayServerTest {

    private val book = ByteArray(300_000) { (it % 251).toByte() }
    private val logged = mutableListOf<String>()
    private val opened = mutableListOf<Long>()
    private val server = RelayServer(InetAddress.getByName("127.0.0.1"), log = { synchronized(logged) { logged += it } })

    @After
    fun close() = server.close()

    private fun source(bytes: ByteArray = book, knowsLength: Boolean = true, type: String? = null) =
        RelaySource { position ->
            synchronized(opened) { opened += position }
            if (position > bytes.size) throw RelayOutOfRangeException()
            val left = bytes.copyOfRange(position.toInt(), bytes.size)
            RelayStream(left.size.toLong().takeIf { knowsLength }, type, left.inputStream())
        }

    private fun publish(source: RelaySource = source(), type: String? = "audio/mp4", key: String = "book") =
        server.publish(key, type, source)

    private class Reply(val status: Int, val headers: HttpURLConnection, val body: ByteArray)

    private fun fetch(url: String, range: String? = null, method: String = "GET"): Reply {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        range?.let { connection.setRequestProperty("Range", it) }
        val status = connection.responseCode
        val stream = if (status < 400) connection.inputStream else connection.errorStream
        return Reply(status, connection, stream?.use { it.readBytes() } ?: ByteArray(0))
    }

    private fun Reply.header(name: String): String? = headers.getHeaderField(name)

    @Test
    fun `the whole book, with its type and length`() {
        val reply = fetch(publish())

        assertThat(reply.status).isEqualTo(200)
        assertThat(reply.body).isEqualTo(book)
        assertThat(reply.header("Content-Type")).isEqualTo("audio/mp4")
        assertThat(reply.header("Content-Length")).isEqualTo("300000")
        assertThat(reply.header("Accept-Ranges")).isEqualTo("bytes")
        assertThat(reply.header("Access-Control-Allow-Origin")).isEqualTo("*")
    }

    @Test
    fun `a range from the middle, as a seek asks`() {
        val reply = fetch(publish(), range = "bytes=1000-1999")

        assertThat(reply.status).isEqualTo(206)
        assertThat(reply.body).isEqualTo(book.copyOfRange(1000, 2000))
        assertThat(reply.header("Content-Range")).isEqualTo("bytes 1000-1999/300000")
        assertThat(reply.header("Content-Length")).isEqualTo("1000")
        assertThat(opened).containsExactly(1000L)
    }

    @Test
    fun `an open range runs to the end`() {
        val reply = fetch(publish(), range = "bytes=299990-")

        assertThat(reply.status).isEqualTo(206)
        assertThat(reply.body).isEqualTo(book.copyOfRange(299_990, 300_000))
        assertThat(reply.header("Content-Range")).isEqualTo("bytes 299990-299999/300000")
    }

    @Test
    fun `the last bytes, where an m4b may keep its index`() {
        val reply = fetch(publish(), range = "bytes=-100")

        assertThat(reply.status).isEqualTo(206)
        assertThat(reply.body).isEqualTo(book.copyOfRange(299_900, 300_000))
        assertThat(reply.header("Content-Range")).isEqualTo("bytes 299900-299999/300000")
    }

    @Test
    fun `a range past the end can't be given`() {
        val reply = fetch(publish(), range = "bytes=400000-")

        assertThat(reply.status).isEqualTo(416)
    }

    @Test
    fun `once the length is known, past the end isn't even opened`() {
        val url = publish()
        fetch(url)
        opened.clear()

        val reply = fetch(url, range = "bytes=300000-")

        assertThat(reply.status).isEqualTo(416)
        assertThat(reply.header("Content-Range")).isEqualTo("bytes */300000")
        assertThat(opened).isEmpty()
    }

    @Test
    fun `HEAD gives the headers and no body`() {
        val reply = fetch(publish(), method = "HEAD")

        assertThat(reply.status).isEqualTo(200)
        assertThat(reply.header("Content-Length")).isEqualTo("300000")
        assertThat(reply.body).isEmpty()
    }

    @Test
    fun `a source without a length sends everything from the start`() {
        val reply = fetch(publish(source(knowsLength = false)), range = "bytes=0-")

        assertThat(reply.status).isEqualTo(200)
        assertThat(reply.header("Content-Length")).isNull()
        assertThat(reply.body).isEqualTo(book)
    }

    @Test
    fun `the source's type is used where none was given`() {
        val reply = fetch(publish(source(type = "image/png"), type = null))

        assertThat(reply.header("Content-Type")).isEqualTo("image/png")
    }

    @Test
    fun `a type can't add headers of its own`() {
        val reply = fetch(publish(source(type = "image/png\r\nSet-Cookie: x=1"), type = null))

        assertThat(reply.header("Set-Cookie")).isNull()
    }

    @Test
    fun `a book the server won't give is a bad gateway`() {
        val reply = fetch(publish(RelaySource { throw IOException("401") }))

        assertThat(reply.status).isEqualTo(502)
    }

    @Test
    fun `only the published address answers`() {
        val url = publish()

        assertThat(fetch(url.dropLast(1) + "x").status).isEqualTo(404)
        assertThat(fetch("http://127.0.0.1:${server.port}/").status).isEqualTo(404)
        assertThat(opened).isEmpty()
    }

    @Test
    fun `each book has its own long random address, kept while serving`() {
        val first = publish(key = "one")
        val second = publish(key = "two")

        assertThat(first).matches("http://127\\.0\\.0\\.1:${server.port}/[0-9a-f]{32}")
        assertThat(second).isNotEqualTo(first)
        assertThat(publish(key = "one")).isEqualTo(first)
    }

    @Test
    fun `the files of one book are each served at their own address, with ranges`() {
        // issue #614 — a book of several files is cast as a queue, one relay address per file.
        val files = (1..3).map { n -> ByteArray(10_000 * n) { (it % 7 + n).toByte() } }
        val urls = files.mapIndexed { i, bytes -> publish(source(bytes), type = "audio/mpeg", key = "file$i") }

        assertThat(urls.toSet()).hasSize(3)
        val second = fetch(urls[1], range = "bytes=5000-5999")
        assertThat(second.status).isEqualTo(206)
        assertThat(second.body).isEqualTo(files[1].copyOfRange(5000, 6000))
        assertThat(second.header("Content-Range")).isEqualTo("bytes 5000-5999/20000")
        val third = fetch(urls[2], range = "bytes=29000-")
        assertThat(third.body).isEqualTo(files[2].copyOfRange(29_000, 30_000))
        assertThat(fetch(urls[0]).body).isEqualTo(files[0])
    }

    @Test
    fun `nothing can be written`() {
        val reply = fetch(publish(), method = "DELETE")

        assertThat(reply.status).isEqualTo(405)
        assertThat(opened).isEmpty()
    }

    @Test
    fun `a receiver may ask first what is allowed`() {
        val reply = fetch(publish(), method = "OPTIONS")

        assertThat(reply.status).isEqualTo(204)
        assertThat(reply.header("Access-Control-Allow-Headers")).contains("Range")
    }

    @Test
    fun `the address is never logged`() {
        val url = publish()
        fetch(url, range = "bytes=5-9")

        val token = url.substringAfterLast('/')
        synchronized(logged) {
            assertThat(logged).isNotEmpty()
            logged.forEach { assertThat(it).doesNotContain(token) }
        }
    }

    @Test
    fun `dropping a connection leaves the server serving`() {
        val url = publish(source(ByteArray(8_000_000)))
        Socket("127.0.0.1", server.port).use { socket ->
            val path = URL(url).path
            socket.getOutputStream().write("GET $path HTTP/1.1\r\n\r\n".toByteArray())
            socket.getInputStream().read()
        }

        assertThat(fetch(url, range = "bytes=0-9").body).hasLength(10)
    }

    @Test
    fun `a stranger is turned away`() {
        RelayServer(InetAddress.getByName("127.0.0.1"), allowPeer = { false }).use { shut ->
            val url = shut.publish("book", "audio/mp4", source())

            val failure = runCatching { fetch(url) }.exceptionOrNull()

            assertThat(failure).isInstanceOf(IOException::class.java)
            assertThat(opened).isEmpty()
        }
    }

    @Test
    fun `after closing, nothing answers`() {
        val url = publish()
        server.close()

        assertThat(runCatching { fetch(url) }.exceptionOrNull()).isInstanceOf(IOException::class.java)
    }

    @Test
    fun `only the local network counts as local`() {
        listOf("192.168.1.20", "10.0.0.4", "172.16.9.9", "169.254.1.1", "127.0.0.1", "fd12::1").forEach {
            assertThat(isLocalPeer(InetAddress.getByName(it))).isTrue()
        }
        listOf("8.8.8.8", "172.32.0.1", "100.64.0.1", "2001:4860:4860::8888").forEach {
            assertThat(isLocalPeer(InetAddress.getByName(it))).isFalse()
        }
    }
}
