package net.dexxicon.reader.shared.reader.xray

import android.content.Context
import android.content.pm.ApplicationInfo
import java.io.File
import net.dexxicon.reader.core.llama.LlamaNative

/**
 * issue #811, part 3 — llama.cpp on Android ([LlamaNative]) as X-Ray's [XRayLlama]. One session at
 * a time: X-Ray reads one book at a time.
 */
private class AndroidXRayLlama(override val gpu: XRayLlamaGpu) : XRayLlama {
    @Volatile
    private var handle = 0L

    override fun load(path: String, contextTokens: Int, gpu: Boolean): Boolean {
        unload()
        handle = LlamaNative.load(path.encodeToByteArray(), contextTokens, gpu)
        return handle != 0L
    }

    override fun generate(prompt: String, grammar: String?, maxTokens: Int, temperature: Float): String? {
        val h = handle
        if (h == 0L) return null
        return LlamaNative.generate(h, prompt.encodeToByteArray(), grammar?.encodeToByteArray(), maxTokens, temperature)?.decodeToString()
    }

    override fun lastError(): Int = handle.let { if (it == 0L) XRayLlamaError.NOT_LOADED else LlamaNative.lastError(it) }

    override fun cancel() {
        handle.takeIf { it != 0L }?.let(LlamaNative::cancel)
    }

    override fun unload() {
        val h = handle
        handle = 0L
        if (h != 0L) LlamaNative.free(h)
    }
}

/**
 * Sets up X-Ray's downloaded model on Android as the app starts: llama.cpp (loaded when a book
 * first asks) when this build has it for this phone. A debuggable build may try the model with too little memory (an emulator) when
 * the file `allow-low-memory` is in the model's folder (`adb shell run-as … touch`), and download a test model
 * named in `test-model.json` there.
 */
fun installXRayLlama(context: Context, modelDirectory: String) {
    val app = context.applicationContext
    XRayLocalAi.install {
        if (LlamaNative.start(app)) AndroidXRayLlama(if (LlamaNative.hasGpu()) XRayLlamaGpu.TEST else XRayLlamaGpu.NONE) else null
    }
    val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    XRayLocalAi.memoryOverride = debuggable && File(modelDirectory, XRayModelFiles.LOW_MEMORY_MARK).exists()
    if (debuggable) {
        XRayLocalAi.testSpec = XRayModelSpec.testFile(modelDirectory)
        XRayLocalAi.ignoreBuiltIn = File(modelDirectory, XRayModelFiles.NO_BUILT_IN_MARK).exists()
        XRayLocalAi.summaryErrorFile = File(modelDirectory, XRayModelFiles.SUMMARY_ERROR_MARK).path
    }
}
