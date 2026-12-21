package net.dexxicon.reader.shared.reader.xray

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.shared.reader.readalong.ai.LocalModelTurns

/**
 * issue #811, part 3 — llama.cpp on this phone: Android's JNI library (`:core:llama`), or the
 * iPhone's llama.cpp framework through Swift (`XRayLlama.swift`). Every call blocks, and is made
 * from one background thread at a time; [cancel] may come from any thread and stops a [generate].
 */
interface XRayLlama {
    /** How llama.cpp can use this phone's GPU. */
    val gpu: XRayLlamaGpu

    /** Loads the model at [path] with room for [contextTokens], on the GPU or not; false when it can't. */
    fun load(path: String, contextTokens: Int, gpu: Boolean): Boolean

    /**
     * The model's answer to [prompt] (already in the model's chat form), up to [maxTokens], held to
     * [grammar] (llama.cpp's GBNF) when there is one. Null when it failed: [lastError] says why.
     */
    fun generate(prompt: String, grammar: String?, maxTokens: Int, temperature: Float): String?

    /** Why the last [generate] gave nothing: one of [XRayLlamaError]'s codes. */
    fun lastError(): Int

    /** Stops the [generate] under way (its answer so far is thrown away). */
    fun cancel()

    /** Frees the model (the book closed). */
    fun unload()
}

enum class XRayLlamaGpu {
    /** No GPU llama.cpp can use here: always the processor. */
    NONE,

    /** A GPU that may or may not be faster (Android's Adreno through OpenCL): the speed test picks. */
    TEST,

    /** Always the GPU (Metal on iPhone). */
    ALWAYS,
}

/** The codes [XRayLlama.lastError] answers with (plain numbers, so Swift can give them). */
object XRayLlamaError {
    const val NONE = 0
    const val TOO_LONG = 1
    const val CANCELLED = 2
    const val FAILED = 3
    const val NOT_LOADED = 4

    fun error(code: Int): XRayModelError = when (code) {
        TOO_LONG -> XRayModelError.TOO_LONG
        NOT_LOADED -> XRayModelError.UNAVAILABLE
        else -> XRayModelError.OTHER
    }
}

/**
 * issue #811, part 3 — the downloaded model ([XRayQwen]) as X-Ray's [XRayModel]. It's loaded on
 * its first call (a second or two, from the file), and freed by [close] when the book closes. On a
 * phone whose GPU may help, the first load runs the one-time speed test ([XRaySpeedTest]) and keeps
 * its answer ([XRayModelFiles.saveGpu]).
 */
class LlamaXRayModel(
    private val llama: XRayLlama,
    private val files: XRayModelFiles,
    /** One thread: llama.cpp's calls block. */
    private val thread: CoroutineDispatcher,
    private val clock: () -> Long = ::currentTimeMillis,
) : XRayModel {
    override val id: String = XRayQwen.ID
    override val contextTokens: Int = XRayQwen.CONTEXT_TOKENS
    override val maxOutputTokens: Int = XRayQwen.MAX_OUTPUT_TOKENS

    private val lock = Mutex()
    private var loaded = false
    private var closed = false

    /** How the last few answers went, for the PR's speed numbers and the log. */
    var lastCallMs: Long = 0
        private set

    /** issue #870 — Read Along (AI) is starting: the model is freed (loaded again on the next call, once it's done). */
    private val freeForReadAlong: suspend () -> Unit = {
        lock.withLock {
            if (loaded) withContext(thread) { llama.unload() }
            loaded = false
        }
    }

    init {
        LocalModelTurns.register(freeForReadAlong)
    }

    override suspend fun generate(task: XRayTask, instructions: String, prompt: String): String {
        // issue #870 — not while Read Along (AI)'s listening model is in memory.
        while (true) {
            LocalModelTurns.awaitXRayTurn()
            val answer = lock.withLock {
                if (LocalModelTurns.readAlong.value) null else generateLocked(task, instructions, prompt)
            }
            if (answer != null) return answer
        }
    }

    private suspend fun generateLocked(task: XRayTask, instructions: String, prompt: String): String {
        if (closed) throw XRayModelException(XRayModelError.UNAVAILABLE, "The book closed")
        ensureLoaded()
        val text = XRayQwenPrompt.format(instructions, prompt)
        val started = clock()
        val answer = call {
            if (task == XRayTask.READ) {
                llama.generate(text, XRayQwenPrompt.READ_GRAMMAR, maxOutputTokens, READ_TEMPERATURE)
            } else {
                llama.generate(text, null, XRayQwen.SUMMARY_TOKENS, SUMMARY_TEMPERATURE)
            }
        }
        lastCallMs = clock() - started
        Logger.i(TAG, "X-Ray model: ${task.name.lowercase()} in $lastCallMs ms (${prompt.length} characters in, ${answer?.length ?: 0} out)")
        if (answer == null) {
            val code = llama.lastError()
            throw XRayModelException(XRayLlamaError.error(code), "llama.cpp: error $code")
        }
        return XRayQwenPrompt.clean(answer)
    }

    /** Frees the model; a later call fails as [XRayModelError.UNAVAILABLE]. */
    suspend fun close() {
        closed = true
        LocalModelTurns.unregister(freeForReadAlong)
        llama.cancel()
        lock.withLock {
            if (loaded) withContext(thread) { llama.unload() }
            loaded = false
        }
    }

    private suspend fun ensureLoaded() {
        if (loaded) return
        files.awaitReady()
        val gpu = when (llama.gpu) {
            XRayLlamaGpu.NONE -> false
            XRayLlamaGpu.ALWAYS -> true
            XRayLlamaGpu.TEST -> files.savedGpu() ?: speedTest().also { files.saveGpu(it) }
        }
        val ok = withContext(thread) { llama.load(files.path, contextTokens, gpu) || (gpu && llama.load(files.path, contextTokens, false)) }
        if (!ok) throw XRayModelException(XRayModelError.UNAVAILABLE, "llama.cpp couldn't load the model")
        loaded = true
    }

    /** Reads the test passage on the GPU, then on the processor; true when the GPU is clearly faster. */
    private suspend fun speedTest(): Boolean {
        val prompt = XRayQwenPrompt.format(XRayPrompts.readInstructions(false), XRayPrompts.read(XRaySpeedTest.PASSAGE, emptyList()))
        suspend fun timed(gpu: Boolean): Long? = withContext(thread) {
            if (!llama.load(files.path, contextTokens, gpu)) return@withContext null
            try {
                // Once to warm up (a GPU builds its kernels on first use), then timed.
                llama.generate(prompt, null, 4, 0f) ?: return@withContext null
                val start = clock()
                llama.generate(prompt, null, XRaySpeedTest.ANSWER_TOKENS, 0f) ?: return@withContext null
                clock() - start
            } finally {
                llama.unload()
            }
        }
        val gpuMs = timed(true)
        val cpuMs = timed(false)
        val useGpu = XRaySpeedTest.useGpu(cpuMs, gpuMs)
        Logger.i(TAG, "X-Ray speed test: GPU ${gpuMs ?: "-"} ms, processor ${cpuMs ?: "-"} ms: using the ${if (useGpu) "GPU" else "processor"}")
        return useGpu
    }

    /** Runs [block] on the llama thread; cancelling the caller stops it. */
    private suspend fun call(block: () -> String?): String? = coroutineScope {
        done = false
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!done) llama.cancel()
            }
        }
        try {
            withContext(thread) { block() }
        } finally {
            done = true
            watcher.cancel()
        }
    }

    /** The call under way finished: a cancel after this mustn't stop the next one. */
    @kotlin.concurrent.Volatile
    private var done = false

    private companion object {
        const val TAG = "XRay"
        const val READ_TEMPERATURE = 0.1f
        const val SUMMARY_TEMPERATURE = 0.3f
    }
}
