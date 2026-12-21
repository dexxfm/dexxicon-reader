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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.FileSystem

/**
 * issue #848 — an iPhone that has Apple Intelligence but not ready (its model still downloading,
 * or switched off) waits for it, and is never offered X-Ray's own model. Only a phone that can't
 * have it keeps the offer (6 GB and up) or the simpler card.
 */
class XRayAppleWaitTest {
    private val gib = 1024L * 1024 * 1024
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "xray-apple-${Random.nextLong().toULong()}"

    @AfterTest
    fun cleanUp() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    private object Apple : XRayModel {
        override val id = "apple"
        override val contextTokens = 4096
        override val maxOutputTokens = 1_000
        override val structured = true
        override suspend fun generate(task: XRayTask, instructions: String, prompt: String) = ""
    }

    // What Swift's codes mean.

    @Test
    fun eachAvailabilityReasonMapsToReadyWaitOrNone() {
        assertEquals(AppleAiStatus.READY, AppleAiStatus.of(AppleAiStatus.AVAILABLE))
        assertEquals(AppleAiStatus.GETTING_READY, AppleAiStatus.of(AppleAiStatus.NOT_READY))
        assertEquals(AppleAiStatus.TURNED_OFF, AppleAiStatus.of(AppleAiStatus.NOT_ENABLED))
        assertEquals(AppleAiStatus.NONE, AppleAiStatus.of(AppleAiStatus.NOT_ELIGIBLE))
        assertEquals(AppleAiStatus.NONE, AppleAiStatus.of(AppleAiStatus.NO_FRAMEWORK))
    }

    @Test
    fun aReasonNewerThanTheAppWaitsToo() {
        assertEquals(AppleAiStatus.GETTING_READY, AppleAiStatus.of(AppleAiStatus.OTHER))
        assertEquals(AppleAiStatus.GETTING_READY, AppleAiStatus.of(42))
    }

    @Test
    fun thePillSaysWhyItWaits() {
        assertEquals(XRayModelState.Waiting(XRayWaitReason.GETTING_READY), AppleAiStatus.state(AppleAiStatus.NOT_READY))
        assertEquals(XRayModelState.Waiting(XRayWaitReason.GETTING_READY), AppleAiStatus.state(AppleAiStatus.OTHER))
        assertEquals(XRayModelState.Waiting(XRayWaitReason.TURNED_OFF), AppleAiStatus.state(AppleAiStatus.NOT_ENABLED))
        assertIs<XRayModelState.Ready>(AppleAiStatus.state(AppleAiStatus.AVAILABLE))
        assertEquals("Waiting for Apple Intelligence", XRayText.WAITING)
        assertEquals("It's still getting ready. You can keep reading.", XRayText.waitingSub(XRayWaitReason.GETTING_READY))
        assertEquals("Turn it on in Settings › Apple Intelligence & Siri.", XRayText.waitingSub(XRayWaitReason.TURNED_OFF))
    }

    // Which way the iPhone reads.

    private fun builtIn(code: Int, wait: XRayBuiltInDownload): XRayBuiltIn =
        AppleAiStatus.of(code).builtIn(model = { Apple }, wait = { wait })

    @Test
    fun aWaitingIphoneIsNeverOfferedTheModel() {
        listOf(AppleAiStatus.NOT_READY, AppleAiStatus.NOT_ENABLED, AppleAiStatus.OTHER).forEach { code ->
            listOf(12 * gib, 3 * gib).forEach { memory ->
                val choice = XRayAiChoice.pick(builtIn(code, FakeWait()), reportedMemory = memory, canRunModel = true)
                assertIs<XRayAiChoice.BuiltIn>(choice, "code $code")
                assertSame(Apple, choice.model)
                assertTrue(choice.download != null)
            }
        }
    }

    @Test
    fun aReadyIphoneReadsWithAppleAtOnce() {
        val choice = XRayAiChoice.pick(builtIn(AppleAiStatus.AVAILABLE, FakeWait()), reportedMemory = 6 * gib, canRunModel = true)
        assertIs<XRayAiChoice.BuiltIn>(choice)
        assertNull(choice.download)
    }

    @Test
    fun anIphoneThatCantHaveAppleIntelligenceKeepsTodaysChoice() {
        listOf(AppleAiStatus.NOT_ELIGIBLE, AppleAiStatus.NO_FRAMEWORK).forEach { code ->
            assertEquals(XRayBuiltIn.None, builtIn(code, FakeWait()))
            assertEquals(XRayAiChoice.Download, XRayAiChoice.pick(builtIn(code, FakeWait()), reportedMemory = 8 * gib, canRunModel = true))
            assertEquals(XRayAiChoice.TooLittleMemory, XRayAiChoice.pick(builtIn(code, FakeWait()), reportedMemory = 4 * gib, canRunModel = true))
            assertEquals(XRayAiChoice.NoAi, XRayAiChoice.pick(builtIn(code, FakeWait()), reportedMemory = 8 * gib, canRunModel = false))
        }
    }

    @Test
    fun aWaitingIphoneReadsWithAppleSoTheBookIsntReadTwice() {
        val wait = FakeWait()
        val setup = XRayLocalAi.setup(builtIn(AppleAiStatus.NOT_READY, wait))
        assertIs<XRayAiBrain>(setup.brain)
        assertEquals(XRayAiBrain(Apple).id, setup.brain.id)
        assertNull(setup.download)
        assertSame(wait, setup.builtInDownload)
    }

    private class FakeWait : XRayBuiltInDownload {
        override val state = kotlinx.coroutines.flow.MutableStateFlow<XRayModelState>(XRayModelState.Waiting(XRayWaitReason.GETTING_READY))
        override fun start() = Unit
        override suspend fun awaitReady() = Unit
    }

    // Looking again while it waits.

    @Test
    fun itLooksAgainOnlyOnceTurnedOnAndStopsWhenReady() = runTest {
        var code = AppleAiStatus.NOT_ENABLED
        var asked = 0
        val wait = XRayAppleWait({ asked++; code }, backgroundScope, pollMs = 5_000)
        assertEquals(XRayModelState.Waiting(XRayWaitReason.TURNED_OFF), wait.state.value)
        val before = asked
        advanceTimeBy(60_000)
        assertEquals(before, asked, "nothing is asked before X-Ray is turned on")

        wait.start()
        runCurrent()
        assertEquals(XRayModelState.Waiting(XRayWaitReason.TURNED_OFF), wait.state.value)
        // Turned on in Settings: Apple downloads its model next.
        code = AppleAiStatus.NOT_READY
        advanceTimeBy(5_001)
        assertEquals(XRayModelState.Waiting(XRayWaitReason.GETTING_READY), wait.state.value)
        code = AppleAiStatus.AVAILABLE
        advanceTimeBy(5_001)
        assertIs<XRayModelState.Ready>(wait.state.value)
        wait.awaitReady()
        val done = asked
        advanceTimeBy(60_000)
        assertEquals(done, asked, "it stops looking once it's ready")
    }

    @Test
    fun startingTwiceLooksOnce() = runTest {
        var asked = 0
        val wait = XRayAppleWait({ asked++; AppleAiStatus.NOT_READY }, backgroundScope, pollMs = 5_000)
        asked = 0
        wait.start()
        wait.start()
        runCurrent()
        assertEquals(1, asked)
        advanceTimeBy(5_001)
        assertEquals(2, asked)
    }

    // Turning X-Ray on.

    private val book = object : XRayBookText {
        override suspend fun files() = listOf(XRayFile("ch1.xhtml", "application/xhtml+xml", 1, 3))
        override suspend fun contents() = listOf(XRayContentsEntry("One", "ch1.xhtml"))
        override suspend fun html(href: String) = "<html><body><p>Mara walked with Tobin to Kesh. Mara rested.</p></body></html>"
    }

    private class WatchingBrain : XRayBrain {
        override val id = "ai-apple-watch"
        override val chunkChars = 7_000
        override val summaries = true
        val asked = CompletableDeferred<Unit>()
        override suspend fun read(chunk: XRayChunk, known: List<XRayKnown>): XRayRead {
            asked.complete(Unit)
            return XRayRead(emptyList())
        }

        override suspend fun summary(name: String, kind: XRayKind, notes: List<XRayNote>): XRaySummary? = null
    }

    @Test
    fun turningOnWaitsOnThePillThenReadsWithoutTheModelSheet() = runTest {
        var code = AppleAiStatus.NOT_READY
        val wait = XRayAppleWait({ code }, backgroundScope, pollMs = 5_000)
        val brain = WatchingBrain()
        val store = XRayStore((dir / "xray").toString(), Dispatchers.Unconfined)
        val engine = XRayEngine(brain, book, store, "s", "b", work = Dispatchers.Unconfined, now = { 0L }, wait = {})
        val xray = XRayController(backgroundScope, engine, store, brain, "The Salt Road", builtInDownload = wait)
        xray.atPlace(XRayPlace("ch1.xhtml", 0.0, 1, null))

        xray.turnOnAsked()
        xray.intro.first { it }
        xray.introAnswered(true)
        xray.on.first { it }
        assertFalse(xray.downloadAsk.value)
        assertEquals(XRayModelState.Waiting(XRayWaitReason.GETTING_READY), xray.model?.value)
        advanceTimeBy(20_000)
        assertFalse(brain.asked.isCompleted, "nothing is read while Apple Intelligence gets ready")

        code = AppleAiStatus.AVAILABLE
        advanceTimeBy(5_001)
        brain.asked.await()
        assertIs<XRayModelState.Ready>(xray.model?.value)
    }

    /** issue #874 — the log line and Report a problem's device block say what X-Ray saw. */
    @Test
    fun eachCodeIsDescribedInWords() {
        assertEquals("available (code 0)", AppleAiStatus.describe(AppleAiStatus.AVAILABLE))
        assertEquals("this device can't run it (code 1)", AppleAiStatus.describe(AppleAiStatus.NOT_ELIGIBLE))
        assertEquals("turned off in Settings (code 2)", AppleAiStatus.describe(AppleAiStatus.NOT_ENABLED))
        assertEquals("its model is still downloading (code 3)", AppleAiStatus.describe(AppleAiStatus.NOT_READY))
        assertEquals("unavailable for a reason this app doesn't know (code 4)", AppleAiStatus.describe(AppleAiStatus.OTHER))
        assertEquals("not on this iOS version (needs iOS 26) (code -1)", AppleAiStatus.describe(AppleAiStatus.NO_FRAMEWORK))
    }
}
