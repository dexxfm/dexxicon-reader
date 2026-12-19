package net.dexxicon.reader.shared.reader.xray

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** issue #811, part 3 — which phones get the downloaded model, the prompt Qwen3.5 sees, the speed test, and the wording. */
class XRayLocalModelTest {
    private val gib = 1024L * 1024 * 1024

    private object Nano : XRayModel {
        override val id = "nano"
        override val contextTokens = 4_000
        override val maxOutputTokens = 256
        override suspend fun generate(task: XRayTask, instructions: String, prompt: String) = ""
    }

    // Which way a phone reads.

    @Test
    fun builtInAiComesFirstWhateverTheMemory() {
        val choice = XRayAiChoice.pick(Nano, reportedMemory = 3 * gib, canRunModel = true)
        assertIs<XRayAiChoice.BuiltIn>(choice)
        assertEquals(Nano, choice.model)
    }

    @Test
    fun aSixGigabytePhoneWithoutBuiltInAiDownloadsTheModel() {
        // A "6 GB" phone reports about 5.5 GiB.
        assertEquals(XRayAiChoice.Download, XRayAiChoice.pick(null, reportedMemory = (5.5 * gib).toLong(), canRunModel = true))
        assertEquals(XRayAiChoice.Download, XRayAiChoice.pick(null, reportedMemory = 12 * gib, canRunModel = true))
    }

    @Test
    fun aFourGigabytePhoneGetsTheSimplerCard() {
        assertEquals(XRayAiChoice.TooLittleMemory, XRayAiChoice.pick(null, reportedMemory = (3.6 * gib).toLong(), canRunModel = true))
        assertEquals(XRayAiChoice.TooLittleMemory, XRayAiChoice.pick(null, reportedMemory = 0, canRunModel = true))
    }

    @Test
    fun aDebugOverrideTriesTheModelWithTooLittleMemory() {
        assertEquals(XRayAiChoice.Download, XRayAiChoice.pick(null, reportedMemory = 2 * gib, canRunModel = true, memoryOverride = true))
    }

    @Test
    fun aBuildWithoutLlamaCppReadsThePlainWay() {
        assertEquals(XRayAiChoice.NoAi, XRayAiChoice.pick(null, reportedMemory = 12 * gib, canRunModel = false))
    }

    @Test
    fun theMemoryLineIsFiveGibibytesReported() {
        assertTrue(XRayMemory.enough(5 * gib))
        assertFalse(XRayMemory.enough(5 * gib - 1))
    }

    @Test
    fun theTooLittleMemoryCardSaysWhy() {
        assertTrue("doesn't have enough memory" in XRayText.NO_MEMORY)
    }

    // The model's reading size.

    @Test
    fun qwenReadsSevenThousandCharactersAtATime() {
        assertEquals(7_000, XRayAiBrain.chunkCharsFor(XRayQwen.CONTEXT_TOKENS, XRayQwen.MAX_OUTPUT_TOKENS))
    }

    // The prompt.

    @Test
    fun thePromptIsQwensChatFormWithThinkingOff() {
        assertEquals(
            "<|im_start|>system\nDo this.<|im_end|>\n<|im_start|>user\nThe passage.<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n",
            XRayQwenPrompt.format(" Do this. ", "The passage.\n"),
        )
    }

    @Test
    fun anAnswerLosesAThinkBlockAndEndMarks() {
        assertEquals("{\"names\":[]}", XRayQwenPrompt.clean("<think>hmm</think>\n{\"names\":[]}<|im_end|>"))
        assertEquals("Mara is a guide.", XRayQwenPrompt.clean(" Mara is a guide.<|endoftext|>"))
    }

    @Test
    fun theGrammarHoldsTheAnswerToSixteenNamesInTheParsersShape() {
        val g = XRayQwenPrompt.READ_GRAMMAR
        assertTrue(g.startsWith("root ::="))
        assertTrue("{0,15}" in g)
        assertTrue("\"\\\"person\\\"\" | \"\\\"place\\\"\" | \"\\\"term\\\"\"" in g)
        // The note may be empty, as the instructions allow; a name may not.
        assertTrue("char{1,60}" in g && "char{0,240}" in g)
        // Room for a new line and an 8-space indent: Qwen pretty-prints, and with less room its
        // indent before the first entry only fit by skipping the list (every answer was empty).
        assertTrue("ws ::= [ \\t\\n]{0,10}" in g)
    }

    @Test
    fun anAnswerTheGrammarAllowsParses() {
        val chunk = XRayChunk(1, 0, "Mara walked to Kesh with the Salt Guild.", 3, 3)
        val answer = """{"names":[{"name":"Mara","kind":"person","note":"Walks to Kesh."},{"name":"Kesh","kind":"place","note":""}]}"""
        val read = XRayAnswers.read(answer, chunk, emptyList())!!
        assertEquals(listOf("Mara", "Kesh"), read.found.map { it.name })
        assertEquals(listOf("Walks to Kesh."), read.notes.map { it.text })
    }

    // The speed test.

    @Test
    fun theGpuIsUsedOnlyWhenClearlyFaster() {
        assertTrue(XRaySpeedTest.useGpu(cpuMs = 1_000, gpuMs = 500))
        assertFalse(XRaySpeedTest.useGpu(cpuMs = 1_000, gpuMs = 900))
        assertFalse(XRaySpeedTest.useGpu(cpuMs = 1_000, gpuMs = null))
        assertTrue(XRaySpeedTest.useGpu(cpuMs = null, gpuMs = 900))
        assertFalse(XRaySpeedTest.useGpu(cpuMs = null, gpuMs = null))
    }

    // Wording.

    @Test
    fun sizesReadAsTheMockupsWriteThem() {
        assertEquals("1.3 GB", XRayText.size(XRayQwen.BYTES))
        assertEquals("1.5 GB", XRayText.size(1_500_000_000))
        assertEquals("600 MB", XRayText.size(600_000_000))
        assertEquals("0 MB", XRayText.size(0))
        assertEquals("600 MB of 1.3 GB. You can keep reading.", XRayText.downloadingSub(600_000_000, XRayQwen.BYTES))
        assertEquals("Downloading X-Ray's AI model · 40%", XRayText.downloading(40))
    }

    @Test
    fun theDownloadSheetHasTheModelsSize() {
        val points = XRayText.downloadPoints(XRayQwen.BYTES)
        assertEquals("A 1.3 GB download.", points[0].first)
        assertEquals("Takes 1.3 GB of space.", points[1].first)
        assertEquals(4, points.size)
    }

    @Test
    fun theFirstSheetDoesntCallTheDownloadedModelBuiltIn() {
        val text = XRayText.introText("The Salt Road", ai = true, downloaded = true)
        assertFalse("built into" in text)
        assertTrue("The Salt Road" in text)
        assertTrue("will take longer" in XRayText.INTRO_POINTS_DOWNLOADED[1].second)
        assertFalse("minutes" in XRayText.INTRO_POINTS_DOWNLOADED[1].second)
        assertTrue("will take a while" in XRayText.INTRO_POINTS_AI[1].second)
        assertFalse("minutes" in XRayText.INTRO_POINTS_AI[1].second)
        assertEquals("Reading a whole book will take longer.", XRayText.downloadPoints(XRayQwen.BYTES)[3].second)
    }

    @Test
    fun aStoppedDownloadSaysWhy() {
        assertEquals("The connection dropped. Try again to carry on from 600 MB.", XRayText.downloadStopped(XRayDownloadProblem.NETWORK, 600_000_000, XRayQwen.BYTES))
        assertEquals("There isn't enough free space. It needs 1.3 GB.", XRayText.downloadStopped(XRayDownloadProblem.SPACE, 0, XRayQwen.BYTES))
    }
}
