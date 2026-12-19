package net.dexxicon.reader.shared.reader.xray

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.FileSystem

/**
 * issue #852 — when the card would show a summary but can't, it says why: each model error maps to
 * a reason with its own line, failures aren't kept (the next tap asks again), and a model that isn't
 * ready says so without being asked.
 */
class XRaySummaryTest {
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "xray-summary-${Random.nextLong().toULong()}"

    @AfterTest
    fun cleanUp() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    // The reasons.

    @Test
    fun eachModelErrorHasItsReason() {
        val expected = mapOf(
            XRayModelError.BUSY to XRaySummaryProblem.BUSY,
            XRayModelError.QUOTA to XRaySummaryProblem.DAILY_LIMIT,
            XRayModelError.BACKGROUND to XRaySummaryProblem.BACKGROUND,
            XRayModelError.TOO_LONG to XRaySummaryProblem.TOO_MUCH,
            XRayModelError.UNAVAILABLE to XRaySummaryProblem.UNAVAILABLE,
            XRayModelError.REFUSED to XRaySummaryProblem.REFUSED,
            XRayModelError.OTHER to XRaySummaryProblem.FAILED,
        )
        assertEquals(XRayModelError.entries.toSet(), expected.keys)
        expected.forEach { (error, problem) -> assertEquals(problem, XRaySummaryProblem.of(error), "$error") }
    }

    @Test
    fun aModelNotReadyIsAReasonAndAReadyOneIsNot() {
        assertNull(XRaySummaryProblem.ofModel(null))
        assertNull(XRaySummaryProblem.ofModel(XRayModelState.Ready(1)))
        assertEquals(XRaySummaryProblem.WAITING_FOR_AI, XRaySummaryProblem.ofModel(XRayModelState.Waiting(XRayWaitReason.TURNED_OFF)))
        listOf(
            XRayModelState.Absent,
            XRayModelState.Downloading(1, 2),
            XRayModelState.Checking(1, 2),
            XRayModelState.Failed(XRayDownloadProblem.NETWORK, 1, 2),
        ).forEach { assertEquals(XRaySummaryProblem.MODEL_NOT_READY, XRaySummaryProblem.ofModel(it), "$it") }
    }

    @Test
    fun onlyProblemsThatAskingAgainMayFixOfferTryAgain() {
        val tryAgain = XRaySummaryProblem.entries.filter { it.tryAgain }.toSet()
        assertEquals(
            setOf(XRaySummaryProblem.BUSY, XRaySummaryProblem.BACKGROUND, XRaySummaryProblem.UNAVAILABLE, XRaySummaryProblem.FAILED),
            tryAgain,
        )
    }

    @Test
    fun everyReasonHasOneShortPlainLine() {
        val banned = listOf("token", "quota", "inference", "model error", "exception", "null")
        for (problem in XRaySummaryProblem.entries) {
            val line = XRayText.summaryProblem(problem)
            assertTrue(line.length in 20..90, "$problem: $line")
            assertTrue(line.endsWith("."), "$problem: $line")
            assertTrue(line.first().isUpperCase(), "$problem: $line")
            banned.forEach { assertFalse(it in line.lowercase(), "$problem: $line") }
        }
        // Each one says something different.
        assertEquals(XRaySummaryProblem.entries.size, XRaySummaryProblem.entries.map(XRayText::summaryProblem).toSet().size)
    }

    @Test
    fun aCardTakesASummaryOrItsReason() {
        val card = XRayCard(0, "Mara", XRayKind.PERSON, null, null, 0, emptyList(), null, summary = null)
        val failed = card.with(XRaySummary.Failed(XRaySummaryProblem.BUSY))
        assertEquals(XRaySummaryProblem.BUSY, failed.summaryProblem)
        assertNull(failed.summary)
        val written = failed.with(XRaySummary.Text("A guide."))
        assertEquals("A guide.", written.summary)
        assertNull(written.summaryProblem)
    }

    // The engine and the controller.

    private val book = object : XRayBookText {
        override suspend fun files() = listOf(XRayFile("ch1.xhtml", "application/xhtml+xml", 1, 3))
        override suspend fun contents() = listOf(XRayContentsEntry("One", "ch1.xhtml"))
        override suspend fun html(href: String) = "<html><body><p>Mara walked with Tobin to Kesh. Mara rested. Tobin talked.</p></body></html>"
    }

    /** Finds Mara (with a note) and Tobin (without one); answers summaries from [answers], in turn. */
    private class NotingBrain(vararg answers: XRaySummary, override val summaries: Boolean = true) : XRayBrain {
        override val id = "ai-test"
        override val chunkChars = 7_000
        private val queue = ArrayDeque(answers.toList())
        var asked = 0

        override suspend fun read(chunk: XRayChunk, known: List<XRayKnown>) = XRayRead(
            listOf(
                XRayFound("Mara", XRayKind.PERSON, sure = true, times = 2, midSentence = 2),
                XRayFound("Tobin", XRayKind.PERSON, sure = true, times = 2, midSentence = 2),
            ),
            listOf(XRayChunkNote("Mara", "Walks with Tobin to Kesh.", chunk.firstPage)),
        )

        override suspend fun summary(name: String, kind: XRayKind, notes: List<XRayNote>): XRaySummary? {
            if (!summaries) return null
            asked++
            return queue.removeFirst()
        }
    }

    private suspend fun engine(brain: XRayBrain): XRayEngine {
        val store = XRayStore((dir / "xray").toString(), Dispatchers.Unconfined)
        return XRayEngine(brain, book, store, "s", "b", work = Dispatchers.Unconfined, now = { 0L }, wait = {}).also {
            it.run({ XRayPlace("ch1.xhtml", 0.0, 3, null) }, MutableStateFlow(true))
        }
    }

    private fun XRayEngine.index(name: String) = saved.value!!.names.indexOfFirst { it.name == name }

    @Test
    fun aFailedSummaryIsAskedForAgainAndAWrittenOneIsKept() = runTest {
        val brain = NotingBrain(
            XRaySummary.Failed(XRaySummaryProblem.DAILY_LIMIT),
            XRaySummary.Text("A guide."),
        )
        val engine = engine(brain)
        val mara = engine.index("Mara")
        assertNull(engine.summaryNow(mara, 3))
        assertEquals(XRaySummary.Failed(XRaySummaryProblem.DAILY_LIMIT), engine.summary(mara, 3))
        // Not kept: the next tap asks again.
        assertNull(engine.summaryNow(mara, 3))
        assertEquals(XRaySummary.Text("A guide."), engine.summary(mara, 3))
        assertEquals(2, brain.asked)
        // Kept: at once, without asking.
        assertEquals(XRaySummary.Text("A guide."), engine.summaryNow(mara, 3))
        assertEquals(XRaySummary.Text("A guide."), engine.summary(mara, 3))
        assertEquals(2, brain.asked)
    }

    @Test
    fun aNameWithoutNotesIsNotEnoughWithoutAsking() = runTest {
        val brain = NotingBrain()
        val engine = engine(brain)
        val tobin = engine.index("Tobin")
        val notEnough = XRaySummary.Failed(XRaySummaryProblem.NOT_ENOUGH)
        assertEquals(notEnough, engine.summaryNow(tobin, 3))
        assertEquals(notEnough, engine.summary(tobin, 3))
        // Mara's note is on page 1: on page 0 (nothing read yet) there's none before it.
        assertEquals(notEnough, engine.summary(engine.index("Mara"), 0))
        assertEquals(0, brain.asked)
    }

    @Test
    fun aBrainWithoutSummariesHasNoSummaryAndNoReason() = runTest {
        val engine = engine(NotingBrain(summaries = false))
        assertNull(engine.summaryNow(engine.index("Tobin"), 3))
        assertNull(engine.summary(engine.index("Mara"), 3))
    }

    private class FakeDownload(start: XRayModelState) : XRayBuiltInDownload {
        val now = MutableStateFlow(start)
        override val state: StateFlow<XRayModelState> = now
        override fun start() {}
        override suspend fun awaitReady() {}
    }

    private suspend fun controller(scope: CoroutineScope, brain: XRayBrain, download: XRayBuiltInDownload?): XRayController {
        val store = XRayStore((dir / "xray").toString(), Dispatchers.Unconfined)
        val engine = XRayEngine(brain, book, store, "s", "b", work = Dispatchers.Unconfined, now = { 0L }, wait = {})
        engine.run({ XRayPlace("ch1.xhtml", 0.0, 3, null) }, MutableStateFlow(true))
        return XRayController(scope, engine, store, brain, "The Salt Road", builtInDownload = download).also {
            it.atPlace(XRayPlace("ch1.xhtml", 0.0, 3, null))
            it.index.first { index -> index != null }
        }
    }

    @Test
    fun anAiNotReadySaysSoBeforeAnythingElse() = runTest {
        val brain = NotingBrain(XRaySummary.Text("A guide."))
        val download = FakeDownload(XRayModelState.Downloading(1, 2))
        val xray = controller(backgroundScope, brain, download)
        val mara = xray.index.value?.nameOf("Mara") ?: error("no Mara")
        assertEquals(XRaySummary.Failed(XRaySummaryProblem.MODEL_NOT_READY), xray.summary(mara))
        download.now.value = XRayModelState.Waiting(XRayWaitReason.GETTING_READY)
        assertEquals(XRaySummary.Failed(XRaySummaryProblem.WAITING_FOR_AI), xray.summaryNow(mara))
        assertEquals(0, brain.asked)
        // Once it's ready, the summary is written.
        download.now.value = XRayModelState.Ready(0)
        assertNull(xray.summaryNow(mara))
        assertEquals(XRaySummary.Text("A guide."), xray.summary(mara))
    }

    @Test
    fun aPhoneWithoutSummariesKeepsTheSimplerCard() = runTest {
        val xray = controller(backgroundScope, NotingBrain(summaries = false), FakeDownload(XRayModelState.Absent))
        val mara = xray.index.value?.nameOf("Mara") ?: error("no Mara")
        assertNull(xray.summaryNow(mara))
        assertNull(xray.summary(mara))
    }
}
