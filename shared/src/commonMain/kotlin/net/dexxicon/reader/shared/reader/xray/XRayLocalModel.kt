package net.dexxicon.reader.shared.reader.xray

import kotlinx.coroutines.flow.StateFlow

/**
 * issue #811, part 3 — the AI model X-Ray downloads on phones without built-in AI: Qwen3.5 2B
 * (Alibaba's Qwen team, March 2026, Apache 2.0), as a GGUF file that llama.cpp runs on the phone.
 * The exact file is pinned — its address at a fixed commit, its size and its SHA-256 — so what
 * the phone runs can't change under the app. A new model or quantization is a new [id], and the
 * old file is removed when the new one is in.
 */
object XRayQwen {
    /** Part of the brain's id: another model reads the book again. */
    const val ID = "qwen35-2b-q4km"

    /** The name it's kept under on the phone. */
    const val FILE_NAME = "$ID.gguf"

    /**
     * Unsloth's GGUF conversion of Qwen/Qwen3.5-2B (Qwen publishes the weights, not a GGUF),
     * Q4_K_M, at repo commit f6d5376b.
     */
    const val URL = "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/f6d5376be1edb4d416d56da11e5397a961aca8ae/Qwen3.5-2B-Q4_K_M.gguf"
    const val BYTES = 1_280_835_840L
    const val SHA256 = "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223"

    /** The llama.cpp it runs on: v1.2.0 (build b13368, commit 7b923e60). Shown nowhere; kept for the record. */
    const val LLAMA_CPP = "v1.2.0 (b13368)"

    /**
     * The context X-Ray asks llama.cpp for. Qwen3.5 2B keeps a cache for only 6 of its 24 layers
     * (the rest are linear attention), so 4,096 tokens is about 50 MB.
     */
    const val CONTEXT_TOKENS = 4_096

    /** Room for one piece's names and notes: the grammar holds an answer to 16 names. */
    const val MAX_OUTPUT_TOKENS = 1_000

    /** A summary's answer. */
    const val SUMMARY_TOKENS = XRayAiBrain.SUMMARY_TOKENS
}

/**
 * issue #811 — whether a phone has the memory for the downloaded model. Phones report a little
 * less than they're sold with (a "6 GB" phone says about 5.5 GB), so the line is drawn at 5 GiB
 * reported: 6 GB phones and up run it, 4 GB phones get the simpler card.
 */
object XRayMemory {
    const val MIN_REPORTED_BYTES = 5L * 1024 * 1024 * 1024

    fun enough(reportedBytes: Long): Boolean = reportedBytes >= MIN_REPORTED_BYTES
}

/**
 * issue #844 — the phone's own AI as X-Ray finds it when a book opens: ready, built in but with its
 * model still to come (Android's AICore downloads Gemini Nano itself), or not there.
 */
sealed interface XRayBuiltIn {
    data class Ready(val model: XRayModel) : XRayBuiltIn

    /** Built in, but the phone hasn't got its model yet: [download] fetches it, then [model] answers. */
    data class Coming(val model: XRayModel, val download: XRayBuiltInDownload) : XRayBuiltIn

    data object None : XRayBuiltIn

    companion object {
        fun of(model: XRayModel?): XRayBuiltIn = if (model != null) Ready(model) else None
    }
}

/**
 * issue #844 — the phone's own download of its built-in AI (AICore's Gemini Nano). The phone keeps
 * the model, not the app; X-Ray starts it when it's turned on, follows it on the download pill,
 * and reads once it's done. [state] is never [XRayModelState.Checking].
 */
interface XRayBuiltInDownload {
    val state: StateFlow<XRayModelState>

    /** Starts the download, or follows the one under way; nothing when it's done or already followed. */
    fun start()

    /** Suspends until the model is on the phone. */
    suspend fun awaitReady()
}

/** issue #811 — which way X-Ray reads a book on this phone. */
sealed interface XRayAiChoice {
    /**
     * The phone's own AI (Gemini Nano, Apple's Foundation Models). [download]: issue #844, the
     * phone still has to download it, and X-Ray reads once it has.
     */
    data class BuiltIn(val model: XRayModel, val download: XRayBuiltInDownload? = null) : XRayAiChoice

    /** The downloaded model ([XRayQwen]), downloaded already or still to be. */
    data object Download : XRayAiChoice

    /** No AI: too little memory for the model ([XRayText.NO_MEMORY] on the card). */
    data object TooLittleMemory : XRayAiChoice

    /** No AI: this build can't run the model (no llama.cpp for this phone's processor). */
    data object NoAi : XRayAiChoice

    companion object {
        /**
         * Built-in AI first; else the model, on a phone with the memory for it and a llama.cpp
         * that runs here; else the plain way. [memoryOverride] is a debug build's switch to try
         * the model on a phone (or emulator) with too little memory.
         */
        fun pick(builtIn: XRayModel?, reportedMemory: Long, canRunModel: Boolean, memoryOverride: Boolean = false): XRayAiChoice =
            pick(XRayBuiltIn.of(builtIn), reportedMemory, canRunModel, memoryOverride)

        /**
         * issue #844 — built-in AI that's still to be downloaded counts as built in: the phone
         * downloads it, and is never offered the model instead.
         */
        fun pick(builtIn: XRayBuiltIn, reportedMemory: Long, canRunModel: Boolean, memoryOverride: Boolean = false): XRayAiChoice = when {
            builtIn is XRayBuiltIn.Ready -> BuiltIn(builtIn.model)
            builtIn is XRayBuiltIn.Coming -> BuiltIn(builtIn.model, builtIn.download)
            !canRunModel -> NoAi
            !memoryOverride && !XRayMemory.enough(reportedMemory) -> TooLittleMemory
            else -> Download
        }
    }
}

/**
 * issue #811 — the prompt as Qwen3.5 was trained on it (ChatML, from the model's own chat
 * template), with its thinking turned off the way the template does it: an empty think block.
 */
object XRayQwenPrompt {
    fun format(instructions: String, prompt: String): String = buildString {
        append("<|im_start|>system\n").append(instructions.trim()).append("<|im_end|>\n")
        append("<|im_start|>user\n").append(prompt.trim()).append("<|im_end|>\n")
        append("<|im_start|>assistant\n<think>\n\n</think>\n\n")
    }

    /** The answer without anything the model shouldn't have added: a think block, its end mark. */
    fun clean(answer: String): String {
        var text = answer
        val think = text.indexOf("</think>")
        if (think >= 0) text = text.substring(think + "</think>".length)
        return text.replace("<|im_end|>", "").replace("<|endoftext|>", "").trim()
    }

    /**
     * llama.cpp's grammar for a reading's answer: the JSON [XRayAnswers.read] takes, at most 16
     * names, names and notes kept short. The model can't answer anything else, so every answer
     * parses (one cut off by the answer limit still keeps the names it finished). Whitespace has
     * room for the model's own pretty-printing (a new line and an indent of up to 8): with too
     * little, its indent before the first entry only fits by skipping the list, so every answer
     * came out as an empty list.
     */
    const val READ_GRAMMAR = """root ::= "{" ws "\"names\"" ws ":" ws "[" ws ( entry ( ws "," ws entry ){0,15} )? ws "]" ws "}"
entry ::= "{" ws "\"name\"" ws ":" ws name ws "," ws "\"kind\"" ws ":" ws kind ws "," ws "\"note\"" ws ":" ws note ws "}"
kind ::= "\"person\"" | "\"place\"" | "\"term\""
name ::= "\"" char{1,60} "\""
note ::= "\"" char{0,240} "\""
char ::= [^"\\\x00-\x1F] | "\\" ["\\/nt]
ws ::= [ \t\n]{0,10}
"""
}

/**
 * issue #811 — Android's one-time speed test: llama.cpp on the phone's GPU (Adreno, through
 * OpenCL) or on its processor, whichever reads a test passage faster. A GPU has to be clearly
 * faster to be picked: it can be slow to start, and the processor is the one that always works.
 */
object XRaySpeedTest {
    /** How much faster the GPU must be. */
    const val GPU_MARGIN = 1.15

    fun useGpu(cpuMs: Long?, gpuMs: Long?): Boolean = when {
        gpuMs == null || gpuMs <= 0 -> false
        cpuMs == null || cpuMs <= 0 -> true
        else -> gpuMs * GPU_MARGIN < cpuMs
    }

    /** The test passage's prompt: the same kind of work X-Ray does, a little over 400 tokens. */
    val PASSAGE: String = (
        "By the time the caravan reached the second well of the Saltway, the wind had turned and the smell of " +
            "the sea was gone. Mara walked beside the lead mule and counted the poles that marked the road. " +
            "\"They change them every spring,\" said Tobin, who had made the crossing to Kesh four times. " +
            "\"The salt guild pays a boy to walk the whole line with a basket of rags.\" Old Hessa, riding the " +
            "last mule, said the boy had gone missing twice already. "
        ).repeat(3)

    /** Answer tokens the test asks for. */
    const val ANSWER_TOKENS = 32
}
