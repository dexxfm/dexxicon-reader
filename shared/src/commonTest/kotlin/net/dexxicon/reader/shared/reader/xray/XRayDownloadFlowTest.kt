package net.dexxicon.reader.shared.reader.xray

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import org.kotlincrypto.hash.sha2.SHA256

/**
 * issue #811, part 3 — turning X-Ray on with the downloaded model: the first sheet, then the
 * download sheet (board 1b); Not now leaves X-Ray off; Download turns it on and it reads once the
 * model is here (board 1c).
 */
class XRayDownloadFlowTest {
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "xray-flow-${Random.nextLong().toULong()}"

    @AfterTest
    fun cleanUp() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    private val bytes = ByteArray(2000) { (it % 7).toByte() }
    private val spec = XRayModelSpec(
        "m", "m.gguf", "https://models.example/m.gguf", bytes.size.toLong(),
        SHA256().let { it.update(bytes); it.digest() }.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') },
    )

    private val book = object : XRayBookText {
        override suspend fun files() = listOf(XRayFile("ch1.xhtml", "application/xhtml+xml", 1, 3))
        override suspend fun contents() = listOf(XRayContentsEntry("One", "ch1.xhtml"))
        override suspend fun html(href: String) = "<html><body><p>Mara walked with Tobin to Kesh. Mara rested.</p></body></html>"
    }

    /** A brain that says when it's first asked to read. */
    private class WatchingBrain : XRayBrain {
        override val id = "ai-watch"
        override val chunkChars = 7_000
        override val summaries = true
        val asked = CompletableDeferred<Unit>()
        override suspend fun read(chunk: XRayChunk, known: List<XRayKnown>): XRayRead {
            asked.complete(Unit)
            return XRayRead(emptyList())
        }

        override suspend fun summary(name: String, kind: XRayKind, notes: List<XRayNote>): XRaySummary? = null
    }

    /** The download waits for [release] before the site answers. */
    private val release = CompletableDeferred<Unit>()

    private fun controller(scope: CoroutineScope, brain: XRayBrain = WatchingBrain()): Pair<XRayController, XRayModelFiles> {
        val client = HttpClient(MockEngine { release.await(); respond(bytes, HttpStatusCode.OK) }) { expectSuccess = true }
        val files = XRayModelFiles(client, (dir / "model").toString(), Dispatchers.Unconfined, scope, spec = spec)
        val store = XRayStore((dir / "xray").toString(), Dispatchers.Unconfined)
        val engine = XRayEngine(brain, book, store, "s", "b", work = Dispatchers.Unconfined, now = { 0L }, wait = {})
        val xray = XRayController(scope, engine, store, brain, "The Salt Road", download = files)
        xray.atPlace(XRayPlace("ch1.xhtml", 0.0, 1, null))
        return xray to files
    }

    @Test
    fun theFirstTimeTheDownloadSheetFollowsTheFirstSheet() = runTest {
        val (xray, _) = controller(backgroundScope)
        xray.turnOnAsked()
        xray.intro.first { it }
        xray.introAnswered(true)
        xray.downloadAsk.first { it }
        assertFalse(xray.on.value)
    }

    @Test
    fun notNowLeavesXRayOffAndTheNextTapAsksAgain() = runTest {
        val (xray, files) = controller(backgroundScope)
        xray.turnOnAsked()
        xray.intro.first { it }
        xray.introAnswered(true)
        xray.downloadAsk.first { it }
        xray.downloadAnswered(false)
        assertFalse(xray.on.value)
        assertEquals(XRayModelState.Absent, files.state.value)
        // The first sheet was answered, so the next tap goes straight to the download sheet.
        xray.turnOnAsked()
        xray.downloadAsk.first { it }
    }

    @Test
    fun downloadTurnsXRayOnAndItReadsOnceTheModelIsHere() = runTest {
        val brain = WatchingBrain()
        val (xray, files) = controller(backgroundScope, brain)
        xray.turnOnAsked()
        xray.intro.first { it }
        xray.introAnswered(true)
        xray.downloadAsk.first { it }
        xray.downloadAnswered(true)
        assertTrue(xray.on.value)
        assertIs<XRayModelState.Downloading>(files.state.value)
        assertFalse(brain.asked.isCompleted)
        release.complete(Unit)
        files.state.first { it is XRayModelState.Ready }
        brain.asked.await()
    }

    @Test
    fun withTheModelHereXRayTurnsOnAtOnce() = runTest {
        release.complete(Unit)
        val (first, files) = controller(backgroundScope)
        files.start()
        files.state.first { it is XRayModelState.Ready }
        first.turnOnAsked()
        first.intro.first { it }
        first.introAnswered(true)
        first.on.first { it }
        assertFalse(first.downloadAsk.value)
    }

    @Test
    fun aDownloadUnderWayIsntAskedAboutAgain() = runTest {
        val (xray, files) = controller(backgroundScope)
        files.start()
        xray.turnOnAsked()
        xray.intro.first { it }
        xray.introAnswered(true)
        xray.on.first { it }
        assertFalse(xray.downloadAsk.value)
    }

    @Test
    fun closingTheBookCallsItsCloseOnce() = runTest {
        var closed = 0
        val brain = WatchingBrain()
        val store = XRayStore((dir / "xray").toString(), Dispatchers.Unconfined)
        val engine = XRayEngine(brain, book, store, "s", "b", work = Dispatchers.Unconfined)
        val xray = XRayController(backgroundScope, engine, store, brain, "T", onClose = { closed++ })
        xray.close()
        assertEquals(1, closed)
    }
}
