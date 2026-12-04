package net.dexxicon.reader.core.data.font

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BookOrbitFontLibraryTest {
    @get:Rule val temp = TemporaryFolder()
    private val server = Server("one", "Library", "https://example.test", ServerType.BOOKORBIT)
    private val face = """{"id":1,"familyName":"Example","format":"ttf","weight":400,"style":"normal","fileSize":4}"""

    private fun client(failSecond: Boolean = false) = HttpClient(MockEngine { request ->
        val path = request.url.encodedPath
        when {
            failSecond && path.endsWith("/2/file") -> respond("error", HttpStatusCode.InternalServerError)
            path.endsWith("/file") -> respond("font")
            else -> respond("[$face]", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
    }) {
        expectSuccess = true
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }

    @Test
    fun `both scopes remain distinct and enablement survives restart`() = runBlocking {
        val dir = temp.newFolder()
        val client = client()
        val library = BookOrbitFontLibrary(client, dir.path, Dispatchers.IO)
        val available = library.discover(server).families
        assertThat(available.map { it.scope }).containsExactly(FontScope.SERVER, FontScope.USER)
        available.forEach { library.download(server, it) }
        val original = library.families.value
        assertThat(original).hasSize(2)
        assertThat(original.map { it.id }.distinct()).hasSize(2)
        assertThat(original.all { java.io.File(library.filePath(it, it.faces.single())).readText() == "font" }).isTrue()
        library.setEnabled(original.first().id, false)

        val reloaded = BookOrbitFontLibrary(client, dir.path, Dispatchers.IO)
        reloaded.load()
        assertThat(reloaded.families.value.first().enabled).isFalse()
        reloaded.remove(original.first().id)
        assertThat(reloaded.families.value).hasSize(1)
        assertThat(java.io.File(dir, original.first().id).exists()).isFalse()
        client.close()
    }

    @Test
    fun `failed face leaves no partially downloaded family`() = runBlocking {
        val dir = temp.newFolder()
        val client = client(failSecond = true)
        val library = BookOrbitFontLibrary(client, dir.path, Dispatchers.IO)
        val first = BookOrbitFont(1, "Example", "ttf", 400, "normal", fileSize = 4)
        val family = AvailableFontFamily(server.id, server.displayName, FontScope.SERVER, "Example", listOf(first, first.copy(id = 2)))
        val failure = runCatching { library.download(server, family) }.exceptionOrNull()
        assertThat(failure).isNotNull()
        assertThat(library.families.value).isEmpty()
        assertThat(dir.listFiles()?.toList()).isEmpty()
        client.close()
    }

    @Test
    fun `rejects truncated font files without publishing them`() = runBlocking {
        val dir = temp.newFolder()
        val client = client()
        val library = BookOrbitFontLibrary(client, dir.path, Dispatchers.IO)
        val face = BookOrbitFont(1, "Example", "ttf", 400, "normal", fileSize = 5)
        val family = AvailableFontFamily(server.id, server.displayName, FontScope.USER, "Example", listOf(face))
        val failure = runCatching { library.download(server, family) }.exceptionOrNull()
        assertThat(failure?.message).contains("size differs")
        assertThat(library.families.value).isEmpty()
        client.close()
    }

    @Test
    fun `missing font files can be removed and are not usable`() = runBlocking {
        val dir = temp.newFolder()
        val client = client()
        val library = BookOrbitFontLibrary(client, dir.path, Dispatchers.IO)
        library.download(server, library.discover(server).families.first())
        val family = library.families.value.single()
        java.io.File(library.filePath(family, family.faces.single())).delete()
        val reloaded = BookOrbitFontLibrary(client, dir.path, Dispatchers.IO)
        reloaded.load()
        assertThat(reloaded.missingFamilies.value).containsExactly(family.id)
        assertThat(runCatching { reloaded.setEnabled(family.id, true) }.isFailure).isTrue()
        reloaded.remove(family.id)
        assertThat(reloaded.families.value).isEmpty()
        client.close()
    }

    @Test
    fun `corrupt saved weight ranges mark the library damaged without throwing`() = runBlocking {
        val dir = temp.newFolder()
        val client = client()
        val library = BookOrbitFontLibrary(client, dir.path, Dispatchers.IO)
        library.download(server, library.discover(server).families.first())
        val index = java.io.File(dir, "families.json")
        index.writeText(index.readText().replace("\"weightMin\":null,\"weightMax\":null", "\"weightMin\":900,\"weightMax\":100"))
        val reloaded = BookOrbitFontLibrary(client, dir.path, Dispatchers.IO)
        reloaded.load()
        assertThat(reloaded.damaged.value).isTrue()
        assertThat(reloaded.families.value).isEmpty()
        client.close()
    }

    @Test
    fun `an unreadable index can be reset and the library used again`() = runBlocking {
        val dir = temp.newFolder()
        val client = client()
        val library = BookOrbitFontLibrary(client, dir.path, Dispatchers.IO)
        val family = library.discover(server).families.first()
        library.download(server, family)
        java.io.File(dir, "families.json").writeText("{not json")

        val reloaded = BookOrbitFontLibrary(client, dir.path, Dispatchers.IO)
        reloaded.load()
        assertThat(reloaded.damaged.value).isTrue()
        // Nothing is written over a list we couldn't read.
        assertThat(runCatching { reloaded.download(server, family) }.exceptionOrNull()?.message).contains("Reset")

        reloaded.reset()
        assertThat(reloaded.damaged.value).isFalse()
        assertThat(dir.listFiles()?.toList()).isEmpty()
        reloaded.download(server, family)
        assertThat(reloaded.families.value).hasSize(1)
        client.close()
    }

    private fun scopedClient(personalStatus: HttpStatusCode? = null, html: Boolean = false) =
        HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path.endsWith("/api/v1/fonts") && personalStatus != null -> respond("nope", personalStatus)
                path.endsWith("/api/v1/fonts") -> {
                    if (html) {
                        respond("<html>login</html>", headers = headersOf(HttpHeaders.ContentType, "text/html"))
                    } else {
                        respond("[$face]", headers = headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                }
                else -> respond("[$face]", headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }

    @Test
    fun `a refused personal collection still lists the server collection`() = runBlocking {
        val client = scopedClient(personalStatus = HttpStatusCode.Forbidden)
        val found = BookOrbitFontLibrary(client, temp.newFolder().path, Dispatchers.IO).discover(server)
        assertThat(found.families.map { it.scope }).containsExactly(FontScope.SERVER)
        assertThat(found.failures).containsExactly(FontScope.USER, FontFetchFailure.Refused(403))
        assertThat(found.problem).isEqualTo("Library didn't send your personal fonts (403 Forbidden). The server collection is listed above.")
        assertThat(found.problem).doesNotContain("example.test")
        client.close()
    }

    @Test
    fun `a personal collection that isn't JSON is unreadable, not unreachable`() = runBlocking {
        val client = scopedClient(html = true)
        val found = BookOrbitFontLibrary(client, temp.newFolder().path, Dispatchers.IO).discover(server)
        assertThat(found.families.map { it.scope }).containsExactly(FontScope.SERVER)
        assertThat(found.failures).containsExactly(FontScope.USER, FontFetchFailure.Unreadable)
        client.close()
    }

    @Test
    fun `an unreachable server gets one sentence`() = runBlocking {
        val client = HttpClient(MockEngine { throw java.net.UnknownHostException("example.test") }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val found = BookOrbitFontLibrary(client, temp.newFolder().path, Dispatchers.IO).discover(server)
        assertThat(found.families).isEmpty()
        assertThat(found.problem).isEqualTo("Couldn't reach Library for its fonts. Check the connection and try again.")
        client.close()
    }

    @Test
    fun `problems name each failed collection`() {
        assertThat(fontDiscoveryProblem("Home", emptyMap())).isNull()
        assertThat(fontDiscoveryProblem("Home", mapOf(FontScope.SERVER to FontFetchFailure.Unreachable)))
            .isEqualTo("Couldn't reach Home for its server fonts.")
        assertThat(fontDiscoveryProblem("Home", mapOf(FontScope.SERVER to FontFetchFailure.Unreachable), setOf(FontScope.USER)))
            .isEqualTo("Couldn't reach Home for its server fonts. Your personal collection is listed above.")
        assertThat(
            fontDiscoveryProblem(
                "Home",
                mapOf(FontScope.SERVER to FontFetchFailure.Refused(500), FontScope.USER to FontFetchFailure.Refused(401)),
            ),
        ).isEqualTo(
            "Home didn't send its server fonts (500 Internal Server Error). " +
                "Home didn't send your personal fonts (401 Unauthorized).",
        )
        assertThat(statusText(599)).isEqualTo("599")
    }

    @Test
    fun `download failures read without the request URL`() = runBlocking {
        val dir = temp.newFolder()
        val client = client(failSecond = true)
        val library = BookOrbitFontLibrary(client, dir.path, Dispatchers.IO)
        val first = BookOrbitFont(1, "Example", "ttf", 400, "normal", fileSize = 4)
        val family = AvailableFontFamily(server.id, server.displayName, FontScope.SERVER, "Example", listOf(first, first.copy(id = 2)))
        val failure = runCatching { library.download(server, family) }.exceptionOrNull()!!
        assertThat(fontFailureReason(failure)).isEqualTo("the server answered 500 Internal Server Error.")
        assertThat(fontFailureReason(IllegalArgumentException("Font file is too large."))).isEqualTo("Font file is too large.")
        client.close()
    }
}
