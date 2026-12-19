package net.dexxicon.reader.shared.reader.xray

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.FileSystem

/**
 * issue #844 — a phone whose built-in AI is still to be downloaded (Gemini Nano, DOWNLOADABLE or
 * DOWNLOADING) counts as having it: it's never offered X-Ray's own model, the phone's download
 * starts when X-Ray is turned on and shows on the download pill, and X-Ray reads once it's done.
 */
class XRayBuiltInDownloadTest {
    private val gib = 1024L * 1024 * 1024
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "xray-builtin-${Random.nextLong().toULong()}"

    @AfterTest
    fun cleanUp() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    private object Nano : XRayModel {
        override val id = "nano"
        override var contextTokens = 4_000
        override val maxOutputTokens = 256
        override suspend fun generate(task: XRayTask, instructions: String, prompt: String) = ""
    }

    /** The phone's download, moved on by the test. */
    private class FakeDownload : XRayBuiltInDownload {
        val now = MutableStateFlow<XRayModelState>(XRayModelState.Absent)
        override val state: StateFlow<XRayModelState> = now
        var starts = 0
        override fun start() {
            starts++
            if (now.value !is XRayModelState.Ready) now.value = XRayModelState.Downloading(0, 0)
        }

        override suspend fun awaitReady() {
            now.first { it is XRayModelState.Ready }
        }
    }

    // Which way a phone reads.

    @Test
    fun builtInAiStillToComeIsNeverOfferedTheModel() {
        val download = FakeDownload()
        listOf(12 * gib, 3 * gib).forEach { memory ->
            val choice = XRayAiChoice.pick(XRayBuiltIn.Coming(Nano, download), reportedMemory = memory, canRunModel = true)
            assertIs<XRayAiChoice.BuiltIn>(choice)
            assertSame(Nano, choice.model)
            assertSame(download, choice.download)
        }
    }

    @Test
    fun readyBuiltInAiHasNothingToDownload() {
        val choice = XRayAiChoice.pick(XRayBuiltIn.Ready(Nano), reportedMemory = 12 * gib, canRunModel = true)
        assertIs<XRayAiChoice.BuiltIn>(choice)
        assertNull(choice.download)
    }

    @Test
    fun noBuiltInAiStillGetsTheModelOrTheSimplerCard() {
        assertEquals(XRayAiChoice.Download, XRayAiChoice.pick(XRayBuiltIn.None, reportedMemory = 12 * gib, canRunModel = true))
        assertEquals(XRayAiChoice.TooLittleMemory, XRayAiChoice.pick(XRayBuiltIn.None, reportedMemory = 3 * gib, canRunModel = true))
        assertEquals(XRayAiChoice.NoAi, XRayAiChoice.pick(XRayBuiltIn.None, reportedMemory = 12 * gib, canRunModel = false))
    }

    @Test
    fun theBookReadsWithTheBuiltInAiAndTheModelIsntInvolved() {
        val download = FakeDownload()
        val setup = XRayLocalAi.setup(XRayBuiltIn.Coming(Nano, download))
        assertIs<XRayAiBrain>(setup.brain)
        assertTrue(setup.brain.id.startsWith("ai-nano-"))
        assertNull(setup.download)
        assertSame(download, setup.builtInDownload)
    }

    @Test
    fun aBuiltInAiReadsAgainWhatTheModelRead() {
        // A phone that downloaded the model while its built-in AI was still to come (the Fold 8 in
        // #844) reads with the built-in AI once it's there: another brain, so the book is read again.
        val saved = XRaySaved(brain = XRayAiBrain(LlamaLike).id, chunkChars = XRayAiBrain(LlamaLike).chunkChars, book = "sig", finished = true)
        assertFalse(XRayBrains.fits(saved, XRayAiBrain(Nano), "sig"))
    }

    private object LlamaLike : XRayModel {
        override val id = XRayQwen.ID
        override val contextTokens = XRayQwen.CONTEXT_TOKENS
        override val maxOutputTokens = XRayQwen.MAX_OUTPUT_TOKENS
        override suspend fun generate(task: XRayTask, instructions: String, prompt: String) = ""
    }

    @Test
    fun theReadingSizeFollowsTheLimitTheModelSaysOnceItsHere() {
        val model = object : XRayModel {
            override val id = "nano"
            override var contextTokens = 4_000
            override val maxOutputTokens = 256
            override suspend fun generate(task: XRayTask, instructions: String, prompt: String) = ""
        }
        val brain = XRayAiBrain(model)
        val before = brain.chunkChars
        model.contextTokens = 2_000
        assertTrue(brain.chunkChars < before)
    }

    // Turning X-Ray on.

    private val book = object : XRayBookText {
        override suspend fun files() = listOf(XRayFile("ch1.xhtml", "application/xhtml+xml", 1, 3))
        override suspend fun contents() = listOf(XRayContentsEntry("One", "ch1.xhtml"))
        override suspend fun html(href: String) = "<html><body><p>Mara walked with Tobin to Kesh. Mara rested.</p></body></html>"
    }

    private class WatchingBrain : XRayBrain {
        override val id = "ai-nano-watch"
        override val chunkChars = 7_000
        override val summaries = true
        val asked = CompletableDeferred<Unit>()
        override suspend fun read(chunk: XRayChunk, known: List<XRayKnown>): XRayRead {
            asked.complete(Unit)
            return XRayRead(emptyList())
        }

        override suspend fun summary(name: String, kind: XRayKind, notes: List<XRayNote>): XRaySummary? = null
    }

    private fun controller(scope: CoroutineScope, brain: XRayBrain, download: XRayBuiltInDownload): XRayController {
        val store = XRayStore((dir / "xray").toString(), Dispatchers.Unconfined)
        val engine = XRayEngine(brain, book, store, "s", "b", work = Dispatchers.Unconfined, now = { 0L }, wait = {})
        val xray = XRayController(scope, engine, store, brain, "The Salt Road", builtInDownload = download)
        xray.atPlace(XRayPlace("ch1.xhtml", 0.0, 1, null))
        return xray
    }

    @Test
    fun turningOnStartsThePhonesDownloadWithoutTheModelSheet() = runTest {
        val brain = WatchingBrain()
        val download = FakeDownload()
        val xray = controller(backgroundScope, brain, download)
        // Nothing is downloaded until X-Ray is turned on.
        assertEquals(0, download.starts)
        xray.turnOnAsked()
        xray.intro.first { it }
        xray.introAnswered(true)
        xray.on.first { it }
        assertFalse(xray.downloadAsk.value)
        assertEquals(1, download.starts)
        // The download pill follows the phone's download.
        assertSame(download.state, xray.model)
        assertIs<XRayModelState.Downloading>(xray.model?.value)
        assertFalse(brain.asked.isCompleted)
        download.now.value = XRayModelState.Ready(0)
        brain.asked.await()
    }

    @Test
    fun aStoppedDownloadsTryAgainStartsItAgain() = runTest {
        val download = FakeDownload()
        val xray = controller(backgroundScope, WatchingBrain(), download)
        xray.turnOnAsked()
        xray.intro.first { it }
        xray.introAnswered(true)
        xray.on.first { it }
        download.now.value = XRayModelState.Failed(XRayDownloadProblem.NETWORK, 0, 0)
        xray.retryDownload()
        assertEquals(2, download.starts)
        assertIs<XRayModelState.Downloading>(download.now.value)
    }

    // The pill's wording while the phone hasn't said the size.

    @Test
    fun theDownloadPillLeavesOutSizesItDoesntKnow() {
        assertEquals("You can keep reading.", XRayText.downloadingSub(0, 0))
        assertEquals("600 MB of 1.3 GB. You can keep reading.", XRayText.downloadingSub(600_000_000, 1_280_835_840))
        assertEquals("There isn't enough free space.", XRayText.downloadStopped(XRayDownloadProblem.SPACE, 0, 0))
    }
}
