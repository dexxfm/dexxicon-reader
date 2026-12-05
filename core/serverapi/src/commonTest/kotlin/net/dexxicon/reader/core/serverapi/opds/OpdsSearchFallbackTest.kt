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
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Issue #558 — Gutenberg links an OpenSearch description that now 404s. */
class OpdsSearchFallbackTest {

    private val description = """<?xml version="1.0"?><OpenSearchDescription xmlns="http://a9.com/-/spec/opensearch/1.1/">
        <Url type="application/atom+xml;profile=opds-catalog" template="https://books.example/search?q={searchTerms}&amp;p={startPage?}"/>
        </OpenSearchDescription>"""

    private val client = OpdsClient(
        HttpClient(
            MockEngine { request ->
                when (request.url.toString()) {
                    "https://books.example/osd.xml" ->
                        respond(description, headers = headersOf(HttpHeaders.ContentType, "application/opensearchdescription+xml"))
                    "https://books.example/broken.xml" ->
                        respond("<html><body>Oops</body></html>", headers = headersOf(HttpHeaders.ContentType, "text/html"))
                    else -> respond("", HttpStatusCode.NotFound)
                }
            },
        ) { expectSuccess = true },
    )

    @Test
    fun aWorkingDescriptionIsStillUsed() = runTest {
        assertEquals(
            "https://books.example/search?q=jane%20austen&p=",
            client.searchUrl(OpdsSearch.Description("https://books.example/osd.xml"), "jane austen"),
        )
    }

    @Test
    fun gutenbergFallsBackToItsSearchFeedWhenTheDescriptionIsGone() = runTest {
        assertEquals(
            "https://www.gutenberg.org/ebooks/search.opds/?query=pride",
            client.searchUrl(OpdsSearch.Description("https://www.gutenberg.org/catalog/osd-books.xml"), "pride"),
        )
    }

    @Test
    fun anyOtherCatalogSaysSearchIsUnavailable() = runTest {
        assertFailsWith<OpdsSearchUnavailableException> {
            client.searchUrl(OpdsSearch.Description("https://books.example/missing.xml"), "pride")
        }
        assertFailsWith<OpdsSearchUnavailableException> {
            client.searchUrl(OpdsSearch.Description("https://books.example/broken.xml"), "pride")
        }
    }

    @Test
    fun knownTemplatesMatchByHost() {
        assertEquals(
            "https://www.gutenberg.org/ebooks/search.opds/?query={searchTerms}",
            OpdsClient.knownSearchTemplate("http://gutenberg.org/catalog/osd-books.xml"),
        )
        assertNull(OpdsClient.knownSearchTemplate("https://books.example/osd.xml"))
        assertNull(OpdsClient.knownSearchTemplate("not a url"))
    }
}
