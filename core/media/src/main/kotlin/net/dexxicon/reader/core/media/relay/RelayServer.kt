package net.dexxicon.reader.core.media.relay

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Where a published item's bytes come from. Called on the server's own threads. */
internal fun interface RelaySource {
    /**
     * The bytes from [position] to the end. Throws [RelayOutOfRangeException] if there are
     * none there, and any other [IOException] if they can't be had.
     */
    fun open(position: Long): RelayStream
}

internal class RelayStream(
    /** Bytes from the opened position to the end, or null where that isn't known. */
    val length: Long?,
    /** The type the source reports, used where the item was published without one. */
    val contentType: String?,
    val input: InputStream,
) : Closeable {
    override fun close() = input.close()
}

internal class RelayOutOfRangeException : IOException("nothing at that position")

/**
 * issue #434 — a small HTTP server on the phone, so a Cast device can fetch a book it couldn't
 * fetch from the user's server: it takes no sign-in from a device, or the book is a downloaded
 * copy. It answers `GET` and `HEAD`, with byte ranges for seeking.
 *
 * Only what was [publish]ed can be asked for, each under a random address, and only by a
 * machine on the local network. Nothing is kept after [close].
 */
internal class RelayServer(
    val address: InetAddress,
    private val log: (String) -> Unit = {},
    private val allowPeer: (InetAddress) -> Boolean = ::isLocalPeer,
) : Closeable {

    private class Item(val contentType: String?, val source: RelaySource) {
        /** Learnt from the first time it's opened. */
        @Volatile
        var total: Long? = null
    }

    private val socket = ServerSocket(0, BACKLOG, address)
    private val items = ConcurrentHashMap<String, Item>()
    private val paths = HashMap<String, String>()
    private val clients: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private val random = SecureRandom()
    private val workers = ThreadPoolExecutor(
        0, MAX_CONNECTIONS, 30L, TimeUnit.SECONDS, SynchronousQueue(),
    ) { Thread(it, "cast-relay").apply { isDaemon = true } }

    val port: Int get() = socket.localPort

    init {
        Thread(::accept, "cast-relay-accept").apply { isDaemon = true }.start()
    }

    /**
     * The address a receiver can fetch [source] from. The same [key] gives the same address, so
     * a book loaded again isn't published twice.
     */
    @Synchronized
    fun publish(key: String, contentType: String?, source: RelaySource): String {
        val path = paths.getOrPut(key) {
            val token = ByteArray(TOKEN_BYTES).also(random::nextBytes)
            "/" + token.joinToString("") { "%02x".format(it) }
        }
        items[path] = Item(contentType, source)
        val host = address.hostAddress.orEmpty().substringBefore('%')
        return "http://${if (':' in host) "[$host]" else host}:$port$path"
    }

    override fun close() {
        items.clear()
        runCatching { socket.close() }
        clients.forEach { runCatching { it.close() } }
        clients.clear()
        workers.shutdown()
    }

    private fun accept() {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                if (!socket.isClosed) log("stopped accepting: ${e.javaClass.simpleName}")
                return
            }
            if (!allowPeer(client.inetAddress)) {
                runCatching { client.close() }
                continue
            }
            clients += client
            try {
                workers.execute { serve(client) }
            } catch (_: RejectedExecutionException) {
                drop(client)
            }
        }
    }

    private fun drop(client: Socket) {
        runCatching { client.close() }
        clients -= client
    }

    private fun serve(client: Socket) {
        try {
            client.soTimeout = REQUEST_TIMEOUT_MS
            val request = readRequest(client.getInputStream()) ?: return
            val out = client.getOutputStream()
            respond(request, out)
            out.flush()
        } catch (e: IOException) {
            // A receiver drops a connection whenever it seeks.
            log("connection ended: ${e.javaClass.simpleName}")
        } catch (e: RuntimeException) {
            log("request failed: ${e.javaClass.simpleName}")
        } finally {
            drop(client)
        }
    }

    private class Request(val method: String, val path: String, val range: String?)

    private fun readRequest(input: InputStream): Request? {
        var budget = MAX_HEADER_BYTES
        fun line(): String? {
            val text = StringBuilder()
            while (budget-- > 0) {
                val byte = input.read()
                if (byte < 0) return null
                if (byte == '\n'.code) return text.toString().trimEnd('\r')
                text.append(byte.toChar())
            }
            return null
        }
        val first = line()?.split(' ')?.takeIf { it.size == 3 } ?: return null
        var range: String? = null
        while (true) {
            val header = line() ?: return null
            if (header.isEmpty()) break
            if (header.substringBefore(':').equals("Range", ignoreCase = true)) {
                range = header.substringAfter(':').trim()
            }
        }
        return Request(first[0], first[1].substringBefore('?'), range)
    }

    private fun respond(request: Request, out: OutputStream) {
        if (request.method == "OPTIONS") {
            out.head(
                "204 No Content",
                "Access-Control-Allow-Methods" to "GET, HEAD, OPTIONS",
                "Access-Control-Allow-Headers" to "Range, Content-Type, Accept-Encoding",
                "Access-Control-Allow-Private-Network" to "true",
            )
            return
        }
        if (request.method != "GET" && request.method != "HEAD") {
            out.head("405 Method Not Allowed", "Allow" to "GET, HEAD, OPTIONS", "Content-Length" to "0")
            return
        }
        // The address is the secret, so it is never logged.
        val item = items[request.path] ?: return out.head("404 Not Found", "Content-Length" to "0")
        val range = parseRange(request.range)

        // The last bytes can only be placed once the length is known.
        if (range?.suffix != null && item.total == null) {
            runCatching { item.source.open(0L).use { opened -> item.total = opened.length } }
        }
        val known = item.total
        val expected = answerRange(range, known)
        if (expected == RangeAnswer.Unsatisfiable) return out.unsatisfiable(known)

        val from = (expected as? RangeAnswer.Part)?.start ?: range?.start ?: 0L
        var stream = try {
            item.source.open(from)
        } catch (_: RelayOutOfRangeException) {
            return out.unsatisfiable(item.total)
        } catch (e: IOException) {
            log("source failed: ${e.javaClass.simpleName}")
            return out.head("502 Bad Gateway", "Content-Length" to "0")
        }
        try {
            val total = stream.length?.let { from + it } ?: item.total
            item.total = total
            val answer = answerRange(range, total)
            if (answer == RangeAnswer.Unsatisfiable) return out.unsatisfiable(total)
            // Without a length no range can be described, so everything is sent from the start.
            if (answer == RangeAnswer.Whole && from != 0L) {
                stream.close()
                stream = item.source.open(0L)
            }
            val length = when (answer) {
                is RangeAnswer.Part -> answer.length
                else -> total
            }
            val status = if (answer is RangeAnswer.Part) "206 Partial Content" else "200 OK"
            log("${request.method} ${status.substringBefore(' ')} from=${(answer as? RangeAnswer.Part)?.start ?: 0}")
            out.head(
                status,
                "Content-Type" to (item.contentType ?: stream.contentType ?: "application/octet-stream"),
                "Content-Length" to length?.toString(),
                "Content-Range" to (answer as? RangeAnswer.Part)?.let { "bytes ${it.start}-${it.end}/$total" },
                "Accept-Ranges" to "bytes",
            )
            if (request.method == "GET") copy(stream.input, out, length)
        } finally {
            runCatching { stream.close() }
        }
    }

    private fun OutputStream.unsatisfiable(total: Long?) = head(
        "416 Range Not Satisfiable",
        "Content-Range" to total?.let { "bytes */$it" },
        "Content-Length" to "0",
    )

    private fun OutputStream.head(status: String, vararg headers: Pair<String, String?>) {
        val text = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            val all = headers.toList() + listOf(
                "Access-Control-Allow-Origin" to "*",
                "Access-Control-Expose-Headers" to "Content-Length, Content-Range, Accept-Ranges",
                "Cache-Control" to "no-store",
                "Connection" to "close",
            )
            all.forEach { (name, value) ->
                // A value with a line break would let a server's header forge more of them.
                if (value != null) append(name).append(": ").append(value.replace(BREAKS, " ")).append("\r\n")
            }
            append("\r\n")
        }
        write(text.toByteArray(Charsets.ISO_8859_1))
    }

    private fun copy(from: InputStream, to: OutputStream, length: Long?) {
        val buffer = ByteArray(BUFFER_BYTES)
        var left = length ?: Long.MAX_VALUE
        while (left > 0L) {
            val read = from.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (read < 0) break
            to.write(buffer, 0, read)
            left -= read
        }
    }

    private companion object {
        const val BACKLOG = 16
        const val MAX_CONNECTIONS = 16
        const val TOKEN_BYTES = 16
        const val MAX_HEADER_BYTES = 16 * 1024
        const val REQUEST_TIMEOUT_MS = 15_000
        const val BUFFER_BYTES = 64 * 1024
        val BREAKS = Regex("[\r\n]+")
    }
}

/** A machine on the local network, or this one. */
internal fun isLocalPeer(peer: InetAddress): Boolean =
    peer.isSiteLocalAddress || peer.isLinkLocalAddress || peer.isLoopbackAddress ||
        // IPv6 unique local, fc00::/7, which Java doesn't count as site local.
        (peer.address.size == 16 && (peer.address[0].toInt() and 0xfe) == 0xfc)
