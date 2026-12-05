package net.dexxicon.reader.core.serverapi.opds

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ResponseException
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** Issue #548 — typing just a site finds the OPDS catalog on it. */
class OpdsClientDiscoverTest {

    private fun feed(title: String) =
        """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><title>$title</title></feed>"""

    private val atom = headersOf(HttpHeaders.ContentType, "application/atom+xml")
    private val html = headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8")

    private val requested = mutableListOf<String>()

    private fun client(routes: Map<String, Pair<HttpStatusCode, String>>) = OpdsClient(
        HttpClient(
            MockEngine { request ->
                val url = request.url.toString()
                requested += url
                val (status, body) = routes[url] ?: (HttpStatusCode.NotFound to "")
                respond(body, status, if (body.startsWith("<?xml")) atom else html)
            },
        ) { expectSuccess = true },
    )

    @Test
    fun aSiteWithNoLinkFindsTheCatalogAtApiOpds() = runTest {
        val opds = client(
            mapOf(
                "https://unglue.example" to (HttpStatusCode.OK to "<!DOCTYPE html><html><head></head></html>"),
                "https://unglue.example/api/opds/" to (HttpStatusCode.OK to feed("Unglue.it Catalog")),
            ),
        )
        val found = opds.discover("https://unglue.example")
        assertEquals("Unglue.it Catalog", found.title)
        assertEquals("https://unglue.example/api/opds/", found.url)
    }

    @Test
    fun aSitesAutoDiscoveryLinkIsFollowedFirst() = runTest {
        val page = """<!DOCTYPE html><html><head>
            <link rel="stylesheet" href="/style.css">
            <link rel="alternate" type="application/atom+xml;profile=opds-catalog;kind=navigation" href="/books/opds?a=1&amp;b=2" title="Catalog">
            </head></html>"""
        val opds = client(
            mapOf(
                "https://books.example/" to (HttpStatusCode.OK to page),
                "https://books.example/books/opds?a=1&b=2" to (HttpStatusCode.OK to feed("Linked")),
                "https://books.example/opds" to (HttpStatusCode.OK to feed("Guessed")),
            ),
        )
        assertEquals("Linked", opds.discover("https://books.example/").title)
        assertFalse("https://books.example/opds" in requested)
    }

    @Test
    fun aFeedAtTheSiteItselfIsUsedAsIs() = runTest {
        val opds = client(mapOf("https://feed.example" to (HttpStatusCode.OK to feed("Root"))))
        assertEquals("Root", opds.discover("https://feed.example").title)
        assertEquals(listOf("https://feed.example"), requested)
    }

    @Test
    fun aSignInRefusalIsReportedNotGuessedPast() = runTest {
        val opds = client(
            mapOf(
                "https://locked.example" to (HttpStatusCode.OK to "<html></html>"),
                "https://locked.example/opds" to (HttpStatusCode.Unauthorized to ""),
                "https://locked.example/api/opds/" to (HttpStatusCode.OK to feed("Should not get here")),
            ),
        )
        val e = assertFailsWith<ResponseException> { opds.discover("https://locked.example") }
        assertEquals(401, e.response.status.value)
    }

    @Test
    fun aTypedPathIsNeverSecondGuessed() = runTest {
        val opds = client(
            mapOf(
                "https://site.example/wrong" to (HttpStatusCode.OK to "<html></html>"),
                "https://site.example/opds" to (HttpStatusCode.OK to feed("Elsewhere")),
            ),
        )
        assertFailsWith<OpdsFormatException> { opds.discover("https://site.example/wrong") }
        assertEquals(listOf("https://site.example/wrong"), requested)
    }

    @Test
    fun aSiteWithNoCatalogSaysSo() = runTest {
        val opds = client(mapOf("https://plain.example" to (HttpStatusCode.OK to "<html></html>")))
        assertFailsWith<OpdsFormatException> { opds.discover("https://plain.example") }
    }
}
