package net.dexxicon.reader.core.data.sync

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.datastore.PlatformStorageContext
import net.dexxicon.reader.core.datastore.SyncStateStore
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.progress.NativeProgressApi
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * issue #755 — a merged BookOrbit book's audiobook half keeps its place in the book's own
 * `playback-state`, and its status and rating are the book's: every call goes out under the
 * book's id, never the half's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookOrbitAudiobookHalfSyncTest {

    private val server = Server(id = "bo", displayName = "BookOrbit", baseUrl = "https://orbit.test", type = ServerType.BOOKORBIT)
    private val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val sync = run {
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            calls += "${request.method.value} $path"
            val body = when {
                path.endsWith("/manifest") ->
                    """{"revision":"r1","assets":[{"assetId":"aud_1","sequence":0,"durationMs":3600000}]}"""
                path.endsWith("/playback-state") && request.method == HttpMethod.Get ->
                    """{"assetId":"aud_1","positionMs":60000,"percentage":1.6,"revision":3}"""
                else -> "{}"
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        NativeProgressSync(
            NativeProgressApi(client),
            BookOrbitBrowseApi(client),
            SyncStateStore(PlatformStorageContext(RuntimeEnvironment.getApplication())),
            Dispatchers.Unconfined,
        )
    }

    private val half = AudiobookHalf.idOf("42")

    @Test
    fun `the half's place is the book's playback state`() = runBlocking<Unit> {
        val pulled = sync.pull(server, half, ContentFormat.AUDIOBOOK, null)
        assertThat(pulled?.positionMs).isEqualTo(60_000L)

        assertThat(sync.push(server, half, ContentFormat.AUDIOBOOK, null, 0.5, 1_800_000L, null)).isTrue()
        assertThat(calls).contains("PUT /api/v1/audiobooks/42/playback-state")
        assertThat(calls.filter { "~" in it || "%7E" in it }).isEmpty()
    }

    @Test
    fun `the half's status and rating are the book's`() = runBlocking<Unit> {
        sync.pushStatus(server, half, ReadingStatus.READ)
        sync.pushRating(server, half, 4)

        assertThat(calls).containsExactly("PATCH /api/v1/books/42/status", "PATCH /api/v1/books/42/metadata").inOrder()
    }
}
