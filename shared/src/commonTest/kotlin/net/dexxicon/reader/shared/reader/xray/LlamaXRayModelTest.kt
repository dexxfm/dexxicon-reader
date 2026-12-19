package net.dexxicon.reader.shared.reader.xray

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import org.kotlincrypto.hash.sha2.SHA256

/** issue #811, part 3 — the downloaded model as X-Ray's model: prompts, grammar, errors, the speed test, closing. */
class LlamaXRayModelTest {
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "llama-test-${Random.nextLong().toULong()}"

    @AfterTest
    fun cleanUp() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    /** llama.cpp as a fake: answers from a list, keeps what it was asked and how it was loaded. */
    private class FakeLlama(
        override val gpu: XRayLlamaGpu = XRayLlamaGpu.NONE,
        private val loadsOnGpu: Boolean = true,
        /** Milliseconds a generate "takes" on the GPU and on the processor, for the speed test. */
        private val gpuMs: Long = 100,
        private val cpuMs: Long = 100,
        private val clock: FakeClock = FakeClock(),
    ) : XRayLlama {
        val answers = ArrayDeque<String?>()
        var error = XRayLlamaError.NONE
        val loads = mutableListOf<Boolean>()
        val calls = mutableListOf<Triple<String, String?, Int>>()
        var loadedGpu: Boolean? = null
        var unloads = 0
        var cancels = 0
        var block: CompletableDeferred<Unit>? = null

        override fun load(path: String, contextTokens: Int, gpu: Boolean): Boolean {
            loads += gpu
            if (gpu && !loadsOnGpu) return false
            loadedGpu = gpu
            return true
        }

        override fun generate(prompt: String, grammar: String?, maxTokens: Int, temperature: Float): String? {
            calls += Triple(prompt, grammar, maxTokens)
            clock.now += if (loadedGpu == true) gpuMs else cpuMs
            return if (answers.isEmpty()) "{\"names\":[]}" else answers.removeFirst()
        }

        override fun lastError() = error
        override fun cancel() {
            cancels++
        }

        override fun unload() {
            unloads++
            loadedGpu = null
        }
    }

    private class FakeClock(var now: Long = 0)

    private val bytes = ByteArray(1000) { it.toByte() }
    private val spec = XRayModelSpec(
        "m", "m.gguf", "https://models.example/m.gguf", bytes.size.toLong(),
        SHA256().let { it.update(bytes); it.digest() }.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') },
    )

    private suspend fun readyFiles(scope: CoroutineScope): XRayModelFiles {
        val client = HttpClient(MockEngine { respond(bytes, HttpStatusCode.OK) }) { expectSuccess = true }
        val files = XRayModelFiles(client, dir.toString(), Dispatchers.Unconfined, scope, spec = spec)
        files.start()
        files.state.first { it is XRayModelState.Ready }
        return files
    }

    @Test
    fun aReadingIsAskedInQwensFormWithTheJsonGrammar() = runTest {
        val llama = FakeLlama()
        llama.answers += "<think></think>{\"names\":[]}"
        val model = LlamaXRayModel(llama, readyFiles(backgroundScope), Dispatchers.Unconfined)
        assertEquals("{\"names\":[]}", model.generate(XRayTask.READ, "Instructions.", "Passage:\nMara."))
        val (prompt, grammar, max) = llama.calls.single()
        assertTrue(prompt.startsWith("<|im_start|>system\nInstructions.<|im_end|>"))
        assertTrue(prompt.endsWith("<|im_start|>assistant\n<think>\n\n</think>\n\n"))
        assertEquals(XRayQwenPrompt.READ_GRAMMAR, grammar)
        assertEquals(XRayQwen.MAX_OUTPUT_TOKENS, max)
        assertEquals(listOf(false), llama.loads)
    }

    @Test
    fun aSummaryIsPlainTextWithoutTheGrammar() = runTest {
        val llama = FakeLlama()
        llama.answers += "Mara guides the caravan."
        val model = LlamaXRayModel(llama, readyFiles(backgroundScope), Dispatchers.Unconfined)
        assertEquals("Mara guides the caravan.", model.generate(XRayTask.SUMMARY, "Summarise.", "Notes"))
        assertNull(llama.calls.single().second)
        assertEquals(XRayQwen.SUMMARY_TOKENS, llama.calls.single().third)
    }

    @Test
    fun theModelIsLoadedOnce() = runTest {
        val llama = FakeLlama()
        val model = LlamaXRayModel(llama, readyFiles(backgroundScope), Dispatchers.Unconfined)
        repeat(3) { model.generate(XRayTask.READ, "I", "P") }
        assertEquals(1, llama.loads.size)
    }

    @Test
    fun aPromptTooLongForTheModelIsSaidSoTheBrainHalvesIt() = runTest {
        val llama = FakeLlama()
        llama.answers += null
        llama.error = XRayLlamaError.TOO_LONG
        val model = LlamaXRayModel(llama, readyFiles(backgroundScope), Dispatchers.Unconfined)
        val e = assertFailsWith<XRayModelException> { model.generate(XRayTask.READ, "I", "P") }
        assertEquals(XRayModelError.TOO_LONG, e.error)
    }

    @Test
    fun aModelThatWontLoadIsGone() = runTest {
        val llama = object : XRayLlama by FakeLlama() {
            override fun load(path: String, contextTokens: Int, gpu: Boolean) = false
        }
        val model = LlamaXRayModel(llama, readyFiles(backgroundScope), Dispatchers.Unconfined)
        assertEquals(XRayModelError.UNAVAILABLE, assertFailsWith<XRayModelException> { model.generate(XRayTask.READ, "I", "P") }.error)
    }

    @Test
    fun theIphoneAlwaysUsesItsGpuAndFallsBackToTheProcessor() = runTest {
        val llama = FakeLlama(gpu = XRayLlamaGpu.ALWAYS, loadsOnGpu = false)
        val model = LlamaXRayModel(llama, readyFiles(backgroundScope), Dispatchers.Unconfined)
        model.generate(XRayTask.READ, "I", "P")
        assertEquals(listOf(true, false), llama.loads)
    }

    @Test
    fun theSpeedTestPicksTheFasterGpuOnceAndKeepsItsAnswer() = runTest {
        val clock = FakeClock()
        val files = readyFiles(backgroundScope)
        val llama = FakeLlama(gpu = XRayLlamaGpu.TEST, gpuMs = 40, cpuMs = 100, clock = clock)
        val model = LlamaXRayModel(llama, files, Dispatchers.Unconfined, clock = { clock.now })
        model.generate(XRayTask.READ, "I", "P")
        // Loaded on the GPU and the processor for the test, then on the GPU to read.
        assertEquals(listOf(true, false, true), llama.loads)
        assertEquals(true, files.savedGpu())

        val again = FakeLlama(gpu = XRayLlamaGpu.TEST)
        LlamaXRayModel(again, files, Dispatchers.Unconfined).generate(XRayTask.READ, "I", "P")
        assertEquals(listOf(true), again.loads)
    }

    @Test
    fun theSpeedTestKeepsTheProcessorWhenTheGpuIsntClearlyFaster() = runTest {
        val clock = FakeClock()
        val files = readyFiles(backgroundScope)
        val llama = FakeLlama(gpu = XRayLlamaGpu.TEST, gpuMs = 95, cpuMs = 100, clock = clock)
        LlamaXRayModel(llama, files, Dispatchers.Unconfined, clock = { clock.now }).generate(XRayTask.READ, "I", "P")
        assertEquals(false, llama.loads.last())
        assertEquals(false, files.savedGpu())
    }

    @Test
    fun closingFreesTheModelAndLaterCallsFail() = runTest {
        val llama = FakeLlama()
        val model = LlamaXRayModel(llama, readyFiles(backgroundScope), Dispatchers.Unconfined)
        model.generate(XRayTask.READ, "I", "P")
        model.close()
        assertEquals(1, llama.unloads)
        assertEquals(XRayModelError.UNAVAILABLE, assertFailsWith<XRayModelException> { model.generate(XRayTask.READ, "I", "P") }.error)
    }

    @Test
    fun theModelWaitsForTheDownload() = runTest {
        val client = HttpClient(MockEngine { respond(bytes, HttpStatusCode.OK) }) { expectSuccess = true }
        val files = XRayModelFiles(client, dir.toString(), Dispatchers.Unconfined, backgroundScope, spec = spec)
        val llama = FakeLlama()
        val model = LlamaXRayModel(llama, files, Dispatchers.Unconfined)
        val answer = CompletableDeferred<String>()
        backgroundScope.launch { answer.complete(model.generate(XRayTask.READ, "I", "P")) }
        assertFalse(answer.isCompleted)
        assertTrue(llama.loads.isEmpty())
        files.start()
        assertEquals("{\"names\":[]}", answer.await())
    }

    @Test
    fun theWholeBrainReadsWithIt() = runTest {
        val llama = FakeLlama()
        llama.answers += """{"names":[{"name":"Mara","kind":"person","note":"Guides the caravan."}]}"""
        val brain = XRayAiBrain(LlamaXRayModel(llama, readyFiles(backgroundScope), Dispatchers.Unconfined))
        assertEquals("ai-${XRayQwen.ID}-${XRayAiBrain.PROMPT_VERSION}", brain.id)
        val read = brain.read(XRayChunk(1, 0, "Mara walked ahead of the caravan.", 4, 4), emptyList())
        assertEquals(listOf("Mara"), read.found.map { it.name })
        assertEquals("Guides the caravan.", read.notes.single().text)
    }
}
