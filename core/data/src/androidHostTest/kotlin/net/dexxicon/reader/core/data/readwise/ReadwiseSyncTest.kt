package net.dexxicon.reader.core.data.readwise

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headers
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.data.HighlightChange
import net.dexxicon.reader.core.data.sites.SiteCaller
import net.dexxicon.reader.core.model.Highlight
import net.dexxicon.reader.core.model.HighlightColor
import net.dexxicon.reader.core.serverapi.readwise.ReadwiseApi
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * issue #796 — sending books to a stand-in for Readwise: the first send, edits and deletions,
 * a turned-down token, offline, and the switches.
 */
@RunWith(RobolectricTestRunner::class)
class ReadwiseSyncTest {

    /** A small Readwise: one book per title, highlights kept by their highlight_url. */
    private class FakeReadwise {
        val requests: MutableList<Pair<HttpRequestData, String>> = Collections.synchronizedList(mutableListOf())
        var rejectToken = false
        var offline = false
        private var nextId = 1000L
        val highlights = mutableMapOf<Long, Triple<String, String?, String?>>() // id → text, url, note

        val engine = MockEngine { request ->
            val body = (request.body as? TextContent)?.text.orEmpty()
            requests += request to body
            if (offline) throw IOException("Unable to resolve host")
            if (rejectToken) return@MockEngine respond("""{"detail":"Invalid token."}""", HttpStatusCode.Unauthorized, json)
            val path = request.url.encodedPath
            when {
                path.endsWith("/auth/") -> respond("", HttpStatusCode.NoContent)
                request.method == HttpMethod.Post && path.endsWith("/highlights/") -> {
                    val made = Json.parseToJsonElement(body).jsonObject["highlights"]!!.jsonArray.map { row ->
                        val o = row.jsonObject
                        val url = o["highlight_url"]?.jsonPrimitive?.content
                        val id = highlights.entries.firstOrNull { it.value.second == url }?.key ?: nextId++
                        highlights[id] = Triple(o["text"]!!.jsonPrimitive.content, url, o["note"]?.jsonPrimitive?.content)
                        id
                    }
                    respond("""[{"id":111,"title":"The Salt Road","modified_highlights":${made.reversed()}}]""", HttpStatusCode.OK, json)
                }
                request.method == HttpMethod.Get && path.endsWith("/highlights/") -> {
                    val rows = highlights.entries.joinToString(",") { (id, v) ->
                        """{"id":$id,"text":${JsonPrimitive(v.first)},"url":${v.second?.let { "\"$it\"" } ?: "null"},"book_id":111}"""
                    }
                    respond("""{"count":${highlights.size},"next":null,"results":[$rows]}""", HttpStatusCode.OK, json)
                }
                request.method == HttpMethod.Delete -> {
                    highlights.remove(path.trimEnd('/').substringAfterLast('/').toLong())
                    respond("", HttpStatusCode.NoContent)
                }
                else -> respond("{}", HttpStatusCode.OK, json)
            }
        }

        fun calls(method: HttpMethod, pathPart: String) = requests.filter { it.first.method == method && pathPart in it.first.url.encodedPath }

        private companion object {
            val json = headers { append(HttpHeaders.ContentType, "application/json") }
        }
    }

    private class MemoryStore : ReadwiseStore {
        var savedToken: String? = "tok-3f9a"
        val switches = MutableStateFlow(mapOf<String, Boolean>())
        val recs = MutableStateFlow(mapOf<String, String>())
        override suspend fun token() = savedToken
        override suspend fun setToken(token: String?) { savedToken = token }
        override fun switch(key: String): Flow<Boolean> = switches.map { it[key] ?: true }
        override suspend fun setSwitch(key: String, on: Boolean) = switches.update { it + (key to on) }
        override fun records(kind: String): Flow<Map<String, String>> =
            recs.map { all -> all.filterKeys { it.startsWith("$kind:") }.mapKeys { it.key.removePrefix("$kind:") } }
        override suspend fun record(kind: String, key: String) = recs.value["$kind:$key"]
        override suspend fun setRecord(kind: String, key: String, value: String?) =
            recs.update { if (value == null) it - "$kind:$key" else it + ("$kind:$key" to value) }
        override suspend fun clear() { recs.value = emptyMap(); switches.value = emptyMap() }
    }

    private val book = mutableListOf<Highlight>()

    private val library = object : ReadwiseLibrary {
        override suspend fun highlights(serverId: String, bookId: String) = if (bookId == "b") book.toList() else emptyList()
        override suspend fun highlightedBooks() = listOf(HighlightedBook("s", "b", book.size, book.count { it.note != null }))
        override suspend fun book(serverId: String, bookId: String) = ReadwiseBookInfo("The Salt Road", "Elena Marsh", "https://server/cover.jpg")
        override suspend fun serverExists(serverId: String) = serverId == "s"
        override suspend fun cover(url: String) = ReadwiseCover(byteArrayOf(1, 2, 3), "image/jpeg")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val readwise = FakeReadwise()
    private val store = MemoryStore()
    private var clock = 1_772_532_000_000L

    private fun sync() = ReadwiseSync(
        api = ReadwiseApi(HttpClient(readwise.engine)),
        store = store,
        library = library,
        scope = scope,
        now = { clock },
        caller = SiteCaller("Readwise", { clock }, perMinute = 1000, downMillis = 0),
        listCaller = SiteCaller("Readwise", { clock }, perMinute = 1000, downMillis = 0),
        backoff = listOf(60_000_000L),
        editDelayMillis = 60_000_000L,
        startAtOnce = false,
        peeking = { it in peeking },
    )

    /** issue #822 — books on Peek. */
    private val peeking = mutableSetOf<String>()

    @After
    fun tearDown() = scope.cancel()

    private fun h(id: String, page: Int, color: HighlightColor = HighlightColor.YELLOW, note: String? = null) = Highlight(
        id = id, serverId = "s", bookId = "b",
        locatorJson = """{"locations":{"position":$page}}""", progression = page / 100.0,
        text = "Passage $id", note = note, color = color, createdAt = clock,
    )

    @Test
    fun theFirstSendMakesTheHighlightsThenSetsColoursAndTheCover() = runBlocking {
        book += listOf(h("a", 12), h("b", 88, HighlightColor.PINK, note = "The title, maybe?"))
        val sync = sync()
        val sent = sync.sendNow("s", "b").getOrThrow()
        assertEquals(ReadwiseBookSent("The Salt Road", 2, 2, 111), sent)
        assertEquals(1, readwise.calls(HttpMethod.Post, "/highlights/").size)
        assertEquals(1, readwise.calls(HttpMethod.Get, "/highlights/").size)
        // Only the pink one needs its colour set: Readwise makes them yellow.
        val colour = readwise.calls(HttpMethod.Patch, "/highlights/").single()
        val pinkId = readwise.highlights.entries.single { it.value.second == "dexxicon://highlight/b" }.key
        assertTrue(colour.first.url.encodedPath.endsWith("/highlights/$pinkId/"))
        assertTrue("\"pink\"" in colour.second)
        assertTrue("data:image/jpeg;base64,AQID" in readwise.calls(HttpMethod.Patch, "/books/111/").single().second)
        // The status follows the records one by one: the book is there before it stops waiting.
        val status = sync.status.first { it.books == 1 && it.waiting == 0 }
        assertEquals(2, status.highlights)
        assertEquals("The Salt Road: 2 highlights sent to Readwise.", ReadwiseSync.bookLine(sent, 0))

        // Sending again changes nothing in Readwise.
        readwise.requests.clear()
        assertEquals(0, sync.sendNow("s", "b").getOrThrow().sent)
        assertTrue(readwise.requests.isEmpty())
    }

    @Test
    fun editsAndDeletionsFollowWithTheSwitchOn() = runBlocking {
        book += listOf(h("a", 12), h("b", 88))
        val sync = sync()
        sync.sendNow("s", "b").getOrThrow()
        val idA = readwise.highlights.entries.single { it.value.second == "dexxicon://highlight/a" }.key
        val idB = readwise.highlights.entries.single { it.value.second == "dexxicon://highlight/b" }.key
        readwise.requests.clear()

        book[0] = book[0].copy(note = "Opening image. .themes")
        book.removeAt(1)
        sync.onChange(HighlightChange("s", "b", HighlightChange.Kind.EDITED))
        sync.onChange(HighlightChange("s", "b", HighlightChange.Kind.DELETED))
        sync.run(includeNew = false)

        val patch = readwise.calls(HttpMethod.Patch, "/highlights/$idA/").single()
        assertTrue("\"note\":\"Opening image. .themes\"" in patch.second)
        assertEquals(1, readwise.calls(HttpMethod.Delete, "/highlights/$idB/").size)
        assertEquals(1, sync.status.first { it.highlights == 1 && it.waiting == 0 }.books)
    }

    @Test
    fun withEditsOffNothingWaitsAfterAnEdit() = runBlocking {
        book += h("a", 12)
        val sync = sync()
        sync.sendNow("s", "b").getOrThrow()
        store.setSwitch(ReadwiseSwitch.EDITS, false)
        readwise.requests.clear()
        book[0] = book[0].copy(note = "changed")
        sync.onChange(HighlightChange("s", "b", HighlightChange.Kind.EDITED))
        sync.run(includeNew = true)
        assertTrue(readwise.requests.isEmpty())
        assertNull(store.record(ReadwiseSync.PENDING, "s::b"))
    }

    @Test
    fun newHighlightsWaitForTheReaderToCloseAndForTheSwitch() = runBlocking {
        book += h("a", 12)
        val sync = sync()
        sync.sendNow("s", "b").getOrThrow()
        readwise.requests.clear()
        book += h("c", 40)
        sync.onChange(HighlightChange("s", "b", HighlightChange.Kind.ADDED))
        // An edit-only run (a few seconds after an edit) leaves new highlights for the close.
        sync.run(includeNew = false)
        assertTrue(readwise.calls(HttpMethod.Post, "/highlights/").isEmpty())
        // Keep up to date off: closing the book sends nothing either.
        store.setSwitch(ReadwiseSwitch.KEEP_UP, false)
        sync.run(includeNew = true)
        assertTrue(readwise.calls(HttpMethod.Post, "/highlights/").isEmpty())
        assertEquals("all", store.record(ReadwiseSync.PENDING, "s::b"))
        // On: it goes.
        store.setSwitch(ReadwiseSwitch.KEEP_UP, true)
        sync.run(includeNew = true)
        assertEquals(1, readwise.calls(HttpMethod.Post, "/highlights/").size)
        assertNull(store.record(ReadwiseSync.PENDING, "s::b"))
    }

    @Test
    fun aBookOnPeekKeepsItsNewHighlightsUntilItsBackOnTrack() = runBlocking {
        book += h("a", 12)
        val sync = sync()
        sync.sendNow("s", "b").getOrThrow()
        readwise.requests.clear()
        peeking += "s::b"
        book += h("c", 40)
        sync.onChange(HighlightChange("s", "b", HighlightChange.Kind.ADDED))
        sync.run(includeNew = true)
        assertTrue(readwise.calls(HttpMethod.Post, "/highlights/").isEmpty())
        assertEquals("all", store.record(ReadwiseSync.PENDING, "s::b"))
        // Back on Track: the next run sends them.
        peeking.clear()
        sync.run(includeNew = true)
        assertEquals(1, readwise.calls(HttpMethod.Post, "/highlights/").size)
        assertNull(store.record(ReadwiseSync.PENDING, "s::b"))
    }

    @Test
    fun sendingABookOnPeekByHandStillSendsIt() = runBlocking {
        book += h("a", 12)
        peeking += "s::b"
        val sync = sync()
        assertEquals(1, sync.sendNow("s", "b").getOrThrow().sent)
    }

    @Test
    fun aTurnedDownTokenStopsSendingAndKeepsTheBooksWaiting() = runBlocking {
        book += h("a", 12)
        val sync = sync()
        readwise.rejectToken = true
        assertTrue(sync.sendNow("s", "b").isFailure)
        assertNotNull(store.record(ReadwiseSync.STATE, ReadwiseSync.REJECTED_AT))
        assertEquals("now", store.record(ReadwiseSync.PENDING, "s::b"))
        val status = sync.status.first { it.rejectedAt != null }
        assertEquals(1, status.waiting)

        // Nothing is tried while the token is turned down.
        readwise.requests.clear()
        sync.run(includeNew = true)
        assertTrue(readwise.requests.isEmpty())

        // A new token: the waiting book goes.
        readwise.rejectToken = false
        sync.saveToken("tok-new").getOrThrow()
        sync.status.first { it.books == 1 && it.waiting == 0 && it.rejectedAt == null }
        assertEquals("tok-new", store.savedToken)
    }

    @Test
    fun offlineTheBookWaitsAndGoesLater() = runBlocking {
        book += h("a", 12)
        val sync = sync()
        readwise.offline = true
        assertTrue(sync.sendNow("s", "b").isFailure)
        assertNotNull(store.record(ReadwiseSync.STATE, ReadwiseSync.FAILED_AT))
        assertNull(store.record(ReadwiseSync.STATE, ReadwiseSync.REJECTED_AT))
        assertEquals("now", store.record(ReadwiseSync.PENDING, "s::b"))

        readwise.offline = false
        sync.run(includeNew = true)
        assertNull(store.record(ReadwiseSync.PENDING, "s::b"))
        assertNull(store.record(ReadwiseSync.STATE, ReadwiseSync.FAILED_AT))
        assertEquals(1, readwise.highlights.size)
    }

    @Test
    fun removingTheTokenForgetsButLeavesReadwiseAlone() = runBlocking {
        book += h("a", 12)
        val sync = sync()
        sync.sendNow("s", "b").getOrThrow()
        readwise.requests.clear()
        sync.removeToken()
        assertNull(store.savedToken)
        assertTrue(store.recs.value.isEmpty())
        assertTrue(readwise.requests.isEmpty())
        assertEquals(1, readwise.highlights.size)
        // Changes made with no token wait for nothing.
        sync.onChange(HighlightChange("s", "b", HighlightChange.Kind.ADDED))
        assertTrue(store.recs.value.isEmpty())
    }

    @Test
    fun connectingWithOtherBooksQueuesThemAll() = runBlocking {
        book += h("a", 12)
        val sync = sync()
        assertEquals(1, sync.startSending(first = null, others = true))
        sync.status.first { it.books == 1 && it.waiting == 0 }
        assertEquals(1, readwise.highlights.size)
    }
}
