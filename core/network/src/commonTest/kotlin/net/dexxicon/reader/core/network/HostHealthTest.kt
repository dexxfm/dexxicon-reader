package net.dexxicon.reader.core.network

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #507 — a server that isn't answering costs one timeout, not one per request. */
class HostHealthTest {

    private var clock = 1_000L
    private val health = HostHealth(cooldownMillis = 20_000, now = { clock })

    @Test
    fun aHostThatFailedIsRefusedUntilTheCooldownEnds() {
        assertNull(health.refusal("https://calibre.lan:443"))
        health.markDown("https://calibre.lan:443", "timed out")
        assertNotNull(health.refusal("https://Calibre.LAN:443"), "hosts match whatever their case")
        val refusal = assertNotNull(health.refusal("https://calibre.lan:443"))
        assertEquals("calibre.lan:443 isn't answering (timed out)", refusal.message)
        assertNull(health.refusal("https://komga.lan:443"), "other hosts are still asked")
        clock += 19_999
        assertNotNull(health.refusal("https://calibre.lan:443"))
        clock += 1
        assertNull(health.refusal("https://calibre.lan:443"))
    }

    @Test
    fun aHostThatKeepsFailingWaitsLongerEachTimeUpToTwoMinutes() {
        val waits = (1..5).map {
            health.markDown("https://calibre.lan:443", "timed out")
            val start = clock
            while (health.refusal("https://calibre.lan:443") != null) clock += 1_000
            clock - start
        }
        assertEquals(listOf(20_000L, 40_000L, 80_000L, 120_000L, 120_000L), waits)
        // Requests already under way when it went down don't make the wait longer.
        health.markDown("https://calibre.lan:443", "timed out")
        health.markDown("https://calibre.lan:443", "refused")
        clock += 119_999
        assertNotNull(health.refusal("https://calibre.lan:443"))
        // An answer starts it over.
        clock += 1
        health.markUp("https://calibre.lan:443")
        health.markDown("https://calibre.lan:443", "timed out")
        clock += 20_000
        assertNull(health.refusal("https://calibre.lan:443"))
    }

    @Test
    fun hostsAreReadFromServerAddresses() {
        assertEquals("https://books.lan:443", HostHealth.hostOf("https://books.lan/opds"))
        assertEquals("http://10.0.0.9:8080", HostHealth.hostOf("http://10.0.0.9:8080"))
        assertEquals("http://books.lan:80", HostHealth.hostOf("HTTP://books.lan"))
        assertNull(HostHealth.hostOf("books.lan:3001"), "an address without a scheme has no endpoint yet")
        assertNull(HostHealth.hostOf(""))
    }

    @Test
    fun anAnswerClearsIt() {
        health.markDown("https://calibre.lan:443", "timed out")
        health.markUp("https://calibre.lan:443")
        assertNull(health.refusal("https://calibre.lan:443"))
        health.markDown("https://calibre.lan:443", "timed out")
        health.clear()
        assertNull(health.refusal("https://calibre.lan:443"))
    }

    @Test
    fun onlyAProxysServerErrorsMeanTheServerBehindItIsDown() {
        assertTrue(HostHealth.isGatewayFailure(502))
        assertTrue(HostHealth.isGatewayFailure(503))
        assertTrue(HostHealth.isGatewayFailure(504))
        listOf(200, 401, 404, 500).forEach { assertEquals(false, HostHealth.isGatewayFailure(it)) }
    }

    @Test
    fun theReasonIsShort() {
        assertEquals("timed out", unreachableReason(FakeConnectTimeoutException()))
        assertEquals("Connection refused", unreachableReason(IOException("Connection refused\nat line 1")))
        assertEquals("no answer", unreachableReason(IOException()))
    }

    @Test
    fun theClientStopsAskingAHostThatDidntAnswer() = runTest {
        var asked = 0
        val engine = MockEngine { request ->
            asked++
            when (request.url.host) {
                "down.lan" -> throw IOException("Connection refused")
                "proxy.lan" -> respondError(HttpStatusCode.BadGateway)
                else -> respond("ok")
            }
        }
        val client = createHttpClient(engine, NoAuthHeaderProvider, health)

        assertFailsWith<IOException> { client.get("http://down.lan/api/books") }
        assertEquals(1, asked)
        val second = assertFailsWith<ServerUnreachableException> { client.get("http://down.lan/api/series") }
        assertEquals("down.lan:80", second.host)
        assertEquals(1, asked, "the second request never went out")

        // A 502 from a reverse proxy counts too (expectSuccess still throws it as an error).
        runCatching { client.get("http://proxy.lan/api/books") }
        assertFailsWith<ServerUnreachableException> { client.get("http://proxy.lan/api/books") }

        client.get("http://up.lan/api/books")
        assertEquals(3, asked)

        clock += 20_000
        assertFailsWith<IOException> { client.get("http://down.lan/api/books") }
        assertEquals(4, asked, "asked again once the cooldown is over")
        health.clear()
        assertFailsWith<IOException> { client.get("http://down.lan/api/books") }
        assertEquals(5, asked, "pull to refresh asks again at once")
    }

    @Test
    fun aFailedHttpsTryDoesntTurnAwayHttpOnTheSamePort() = runTest {
        // issue #563 — an address typed without a scheme: HTTPS first, then HTTP (issue #267).
        var asked = 0
        val engine = MockEngine { request ->
            asked++
            if (request.url.protocol.name == "https") throw IOException("TLS handshake failed") else respond("ok")
        }
        val client = createHttpClient(engine, NoAuthHeaderProvider, health)

        assertFailsWith<IOException> { client.get("https://nas.lan:3001/api/books") }
        client.get("http://nas.lan:3001/api/books")
        assertEquals(2, asked, "the HTTP try went out")
        val again = assertFailsWith<ServerUnreachableException> { client.get("https://nas.lan:3001/api/books") }
        assertEquals("nas.lan:3001", again.host)
    }

    private class FakeConnectTimeoutException : IOException("Connect timeout has expired [url=http://x, connect_timeout=10000 ms]")
}
