package net.dexxicon.reader.core.network

import java.io.IOException
import java.net.ServerSocket
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * issue #659 — offline, Coil asks OkHttp for a cover only from the cache, and OkHttp answers a
 * miss with its own 504 without asking the server. That mustn't mark the server down, while a
 * server that really doesn't answer still is.
 */
class HostHealthInterceptorTest {

    private val health = HostHealth()
    private val client = OkHttpClient.Builder().addInterceptor(HostHealthInterceptor(health)).build()

    /** A local port nothing listens on: connecting to it is refused at once. */
    private val closedPort = ServerSocket(0).use { it.localPort }
    private val host = "http://127.0.0.1:$closedPort"

    @Test
    fun aCacheMissIsntTheServerFailing() {
        val request = Request.Builder().url("$host/cover/1").cacheControl(CacheControl.FORCE_CACHE).build()
        client.newCall(request).execute().use { assertEquals(504, it.code) }
        assertNull(health.refusal(host), "the server was never asked")
    }

    @Test
    fun aServerThatDoesntAnswerIsStillMarkedDown() {
        val request = Request.Builder().url("$host/api/books").build()
        assertFailsWith<IOException> { client.newCall(request).execute() }
        assertNotNull(health.refusal(host))
        // The cover cache is still read while the server is marked down.
        val cover = Request.Builder().url("$host/cover/1").cacheControl(CacheControl.FORCE_CACHE).build()
        client.newCall(cover).execute().use { assertEquals(504, it.code) }
    }
}
