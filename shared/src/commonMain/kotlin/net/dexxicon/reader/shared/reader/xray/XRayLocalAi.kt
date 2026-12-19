package net.dexxicon.reader.shared.reader.xray

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.Path.Companion.toPath

/** issue #811 — the phone's memory, as it reports it (a little under what it's sold with). */
internal expect fun xrayReportedMemory(): Long

/** issue #811 — free space where [path] is, in bytes; null when the phone doesn't say. */
internal expect fun xrayFreeBytes(path: String): Long?

/** issue #811 — how one book's X-Ray reads: the brain, and what the controller needs with it. */
class XRaySetup(
    val brain: XRayBrain,
    /** The downloaded model's files, when this book reads with it. */
    val download: XRayModelFiles? = null,
    /** The card's line when there's no summary. */
    val noSummary: String = XRayText.NO_SUMMARY,
    /** Called when the book closes. */
    val onClose: () -> Unit = {},
    /** issue #844 — the phone's own download of its built-in AI, when it doesn't have it yet. */
    val builtInDownload: XRayBuiltInDownload? = null,
)

/**
 * issue #811, part 3 — the downloaded model's pieces, set as the app starts: [files] by the app's
 * container, [llama] by the platform (Android's JNI library, the iPhone's framework through Swift),
 * when this build has a llama.cpp for this phone. [setup] picks how a book reads.
 */
object XRayLocalAi {
    var files: XRayModelFiles? = null

    private var source: (() -> XRayLlama?)? = null
    private var made = false
    private var madeLlama: XRayLlama? = null

    /** This phone's llama.cpp, made the first time a book asks (loading it costs a little). */
    val llama: XRayLlama?
        get() {
            if (!made) {
                made = true
                madeLlama = source?.invoke()
            }
            return madeLlama
        }

    /** Android: how to make llama.cpp, when a book first asks. */
    fun install(source: () -> XRayLlama?) {
        this.source = source
        made = false
    }

    /** iPhone: Swift hands over llama.cpp as the app starts. */
    fun setLlama(llama: XRayLlama) = install { llama }

    /**
     * Debug builds only: try the model where there's too little memory for it (an emulator). Set
     * by the platform from a mark file beside the model ([XRayModelFiles.LOW_MEMORY_MARK]).
     */
    var memoryOverride: Boolean = false

    /** Debug builds only: a test model to download instead of Qwen ([XRayModelSpec.testFile]); set before the app's container. */
    var testSpec: XRayModelSpec? = null

    /** Debug builds only: act as if the phone had no built-in AI ([XRayModelFiles.NO_BUILT_IN_MARK]), to try the download where it has. */
    var ignoreBuiltIn: Boolean = false

    /** Debug builds only (#852): the model folder's [XRayModelFiles.SUMMARY_ERROR_MARK], to make summaries fail. */
    var summaryErrorFile: String? = null

    /** llama.cpp's calls block for a long time: one thread of their own. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val thread = Dispatchers.IO.limitedParallelism(1)
    private val release = CoroutineScope(SupervisorJob() + thread)

    /** How X-Ray reads on this phone, now. */
    fun choice(builtIn: XRayBuiltIn): XRayAiChoice {
        val files = files
        val found = if (ignoreBuiltIn) XRayBuiltIn.None else builtIn
        return XRayAiChoice.pick(found, xrayReportedMemory(), llama != null && files != null, memoryOverride)
    }

    /** The brain for a book opening now, with [builtIn] the phone's own AI when it has one. */
    fun setup(builtIn: XRayModel?): XRaySetup = setup(XRayBuiltIn.of(builtIn))

    /**
     * issue #844 — the same, with the phone's own AI possibly still to be downloaded: then it reads
     * with that AI once the phone has it, and the model X-Ray downloads isn't offered.
     */
    fun setup(builtIn: XRayBuiltIn): XRaySetup = when (val choice = choice(builtIn)) {
        is XRayAiChoice.BuiltIn -> XRaySetup(XRayAiBrain(debug(choice.model)), builtInDownload = choice.download)
        XRayAiChoice.TooLittleMemory -> XRaySetup(XRayPlainBrain(), noSummary = XRayText.NO_MEMORY)
        XRayAiChoice.NoAi -> XRaySetup(XRayPlainBrain())
        XRayAiChoice.Download -> {
            val files = requireNotNull(files)
            val model = LlamaXRayModel(requireNotNull(llama), files, thread)
            XRaySetup(
                brain = XRayAiBrain(debug(model)),
                download = files,
                onClose = { release.launch { model.close() } },
            )
        }
    }

    private fun debug(model: XRayModel): XRayModel = summaryErrorFile?.let { XRayDebugSummaries(model, it) } ?: model
}

/**
 * Debug builds only (#852): [model], except that a summary fails with the error named in the file
 * at [path] while it's there (`EMPTY` answers with nothing), so the card's reasons can be seen.
 */
internal class XRayDebugSummaries(private val model: XRayModel, private val path: String) : XRayModel by model {
    override suspend fun generate(task: XRayTask, instructions: String, prompt: String): String {
        if (task == XRayTask.SUMMARY) {
            val name = runCatching { FileSystem.SYSTEM.read(path.toPath()) { readUtf8() }.trim() }.getOrNull()
            if (name == "EMPTY") return ""
            XRayModelError.entries.firstOrNull { it.name == name }?.let { throw XRayModelException(it, "Debug: $it") }
        }
        return model.generate(task, instructions, prompt)
    }
}
