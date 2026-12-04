package net.dexxicon.reader.feature.reader.epub

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.data.sync.NativeProgressSync
import net.dexxicon.reader.core.datastore.PlatformStorageContext
import net.dexxicon.reader.core.datastore.SyncStateStore
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.progress.NativeProgressApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BookOrbitPositionSyncTest {
    @Test
    fun roundTripsCfiAndClearsItForPercentageFallback() = runBlocking {
        var serverCfi: String? = "epubcfi(/6/4!/4/2/1:10)"
        var postPath: String? = null
        val engine = MockEngine { request ->
            if (request.method == HttpMethod.Post) {
                postPath = request.url.encodedPath
                val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                serverCfi = body["cfi"]?.jsonPrimitive?.contentOrNull
                respond("", HttpStatusCode.NoContent)
            } else {
                val cfi = serverCfi?.let { """"$it"""" } ?: "null"
                respond("""{"cfi":$cfi,"percentage":12.5}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        try {
            val context = PlatformStorageContext(InstrumentationRegistry.getInstrumentation().targetContext)
            val sync = NativeProgressSync(NativeProgressApi(client), BookOrbitBrowseApi(client), SyncStateStore(context), Dispatchers.IO)
            val server = Server("position-test", "Test", "https://orbit.test", type = ServerType.BOOKORBIT)
            val url = "https://orbit.test/api/v1/books/files/7/serve"
            assertEquals(serverCfi, sync.pull(server, "42", ContentFormat.EPUB, url)?.epubCfi)

            val local = "epubcfi(/6/6!/4/2/1:32)"
            assertTrue(sync.push(server, "42", ContentFormat.EPUB, url, 0.125, null, local))
            assertEquals("/api/v1/books/files/7/progress", postPath)
            assertEquals(local, sync.pull(server, "42", ContentFormat.EPUB, url)?.epubCfi)

            assertTrue(sync.push(server, "42", ContentFormat.EPUB, url, 0.125, null, null))
            assertNull(sync.pull(server, "42", ContentFormat.EPUB, url)?.epubCfi)
        } finally {
            client.close()
        }
    }
}
