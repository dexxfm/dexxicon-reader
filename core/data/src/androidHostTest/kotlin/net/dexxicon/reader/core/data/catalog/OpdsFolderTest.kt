package net.dexxicon.reader.core.data.catalog

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.util.Collections
import kotlinx.coroutines.runBlocking
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.CatalogFolderLink
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.opds.OpdsClient
import org.junit.Test

/** issue #543 — browsing an OPDS catalog by its own folders. */
class OpdsFolderTest {

    private val nav = "application/atom+xml;profile=opds-catalog;kind=navigation"

    private val root = """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><title>Calibre-Web</title>
        <entry><title>Authors</title><id>urn:authors</id><content type="text">214 authors</content>
          <link rel="subsection" type="$nav" href="/opds/author"/></entry>
        <entry><title>Series</title><id>urn:series</id>
          <link rel="subsection" type="$nav" href="/opds/series"/></entry></feed>"""

    private val authors = """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><title>Authors</title>
        <entry><title>Austen, Jane</title><id>urn:a:1</id>
          <link rel="subsection" type="$nav" href="/opds/author/1"/></entry></feed>"""

    private fun book(n: Int) = """<entry><title>Book $n</title><id>urn:b:$n</id>
        <link rel="http://opds-spec.org/acquisition" type="application/epub+zip" href="/files/$n.epub"/></entry>"""

    private val austen = """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><title>Austen, Jane</title>
        <link rel="next" href="/opds/author/1?page=2"/>${book(1)}${book(2)}</feed>"""

    private val austen2 = """<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><title>Austen, Jane</title>${book(3)}</feed>"""

    private val fetched: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private fun source() = OpdsCatalogSource(
        OpdsClient(
            HttpClient(
                MockEngine { request ->
                    fetched += request.url.encodedPathAndQuery
                    val body = when (request.url.encodedPathAndQuery) {
                        "/opds" -> root
                        "/opds/author" -> authors
                        "/opds/author/1" -> austen
                        "/opds/author/1?page=2" -> austen2
                        else -> return@MockEngine respond("", HttpStatusCode.NotFound)
                    }
                    respond(body, headers = headersOf(HttpHeaders.ContentType, "application/atom+xml"))
                },
            ),
        ),
    )

    private val server = Server(
        id = "s",
        displayName = "Calibre-Web",
        baseUrl = "https://books.example/opds",
        type = ServerType.GENERIC,
        authMode = AuthMode.BASIC,
    )

    @Test
    fun `the root is its folders, not a stand-in section`() = runBlocking<Unit> {
        val folder = (source().folder(server, null) as Outcome.Success).value
        assertThat(folder.url).isEqualTo("https://books.example/opds")
        assertThat(folder.folders).containsExactly(
            CatalogFolderLink("https://books.example/opds/author", "Authors", "214 authors"),
            CatalogFolderLink("https://books.example/opds/series", "Series", null),
        ).inOrder()
        // The flat list shows a navigation-only root's first section; a folder doesn't.
        assertThat(folder.books.books).isEmpty()
        assertThat(fetched).containsExactly("/opds")
    }

    @Test
    fun `a sub-folder lists its own folders`() = runBlocking<Unit> {
        val folder = (source().folder(server, "https://books.example/opds/author") as Outcome.Success).value
        assertThat(folder.folders.map { it.title }).containsExactly("Austen, Jane")
        assertThat(folder.books.books).isEmpty()
    }

    @Test
    fun `a leaf folder's books page further through its own feed`() = runBlocking<Unit> {
        val source = source()
        val leaf = "https://books.example/opds/author/1"
        val folder = (source.folder(server, leaf) as Outcome.Success).value
        assertThat(folder.folders).isEmpty()
        assertThat(folder.books.books.map { it.title }).containsExactly("Book 1", "Book 2").inOrder()
        assertThat(folder.books.hasMore).isTrue()

        val next = (source.books(server, folder.url, null, BookSort.RECENT, page = 1, pageSize = 40) as Outcome.Success).value
        assertThat(next.books.map { it.title }).containsExactly("Book 3")
        assertThat(next.hasMore).isFalse()
        assertThat(fetched).containsExactly("/opds/author/1", "/opds/author/1?page=2").inOrder()
    }

    @Test
    fun `a missing folder says so`() = runBlocking<Unit> {
        val result = source().folder(server, "https://books.example/opds/gone")
        assertThat(result).isInstanceOf(Outcome.Failure::class.java)
    }
}
