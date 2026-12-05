package net.dexxicon.reader.core.serverapi.opds

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Issue #541 — unglue.it's catalog lives at `/api/opds/`; `/api/opds` redirects there. */
class OpdsClientRedirectTest {

    private val root = """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><title>Unglue.it Catalog</title>
        <entry><title>Popular</title><id>urn:popular</id>
          <link rel="subsection" type="application/atom+xml;profile=opds-catalog;kind=acquisition" href="all/?order_by=popular"/></entry></feed>"""

    /** Authorization headers seen, by request URL. */
    private val seenAuth = mutableMapOf<String, String?>()

    private fun engine() = MockEngine { request ->
        val url = request.url.toString()
        seenAuth[url] = request.headers[HttpHeaders.Authorization]
        when (url) {
            "https://unglue.example/api/opds" ->
                respond("", HttpStatusCode.MovedPermanently, headersOf(HttpHeaders.Location, "/api/opds/"))
            "https://old.example/catalog" ->
                respond("", HttpStatusCode.MovedPermanently, headersOf(HttpHeaders.Location, "https://unglue.example/api/opds/"))
            "https://unglue.example/api/opds/" ->
                respond(root, headers = headersOf(HttpHeaders.ContentType, "application/atom+xml"))
            else -> respond("", HttpStatusCode.NotFound)
        }
    }

    /** As the app's client: redirects followed by the client, errors thrown for non-2xx. */
    private fun appClient() = OpdsClient(HttpClient(engine()) { expectSuccess = true })

    /** A client that hands redirects back unfollowed. */
    private fun noRedirectClient() = OpdsClient(HttpClient(engine()) { expectSuccess = true; followRedirects = false })

    @Test
    fun linksResolveAgainstTheAddressTheFeedCameFrom() = runTest {
        val feed = appClient().feed("https://unglue.example/api/opds")
        assertEquals("https://unglue.example/api/opds/", feed.url)
        // Against the typed address this was https://unglue.example/api/all/ — a 404.
        assertEquals("https://unglue.example/api/opds/all/?order_by=popular", feed.navigation.single().href)
    }

    @Test
    fun aRedirectHandedBackIsFollowedWithTheLogin() = runTest {
        val feed = noRedirectClient().feed("https://unglue.example/api/opds", authorization = "Basic dGVzdDp0ZXN0")
        assertEquals("https://unglue.example/api/opds/", feed.url)
        assertEquals("https://unglue.example/api/opds/all/?order_by=popular", feed.navigation.single().href)
        assertEquals("Basic dGVzdDp0ZXN0", seenAuth["https://unglue.example/api/opds/"])
    }

    @Test
    fun theLoginStaysBehindWhenTheRedirectLeavesTheHost() = runTest {
        val feed = noRedirectClient().feed("https://old.example/catalog", authorization = "Basic dGVzdDp0ZXN0")
        assertEquals("https://unglue.example/api/opds/", feed.url)
        assertNull(seenAuth["https://unglue.example/api/opds/"])
    }
}
