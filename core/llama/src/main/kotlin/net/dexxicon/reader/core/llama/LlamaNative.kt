package net.dexxicon.reader.core.llama

import android.content.Context
import android.os.Build
import android.util.Log
import java.util.zip.ZipFile

/**
 * issue #811, part 3 — llama.cpp on Android (dexxicon_llama.cpp). [available] is false when this
 * build or phone has no library for it (a build without the NDK, a 32-bit phone): X-Ray then reads
 * without AI. Handles are a native session each; text crosses as UTF-8 bytes.
 */
object LlamaNative {
    private const val TAG = "XRayLlama"

    @Volatile
    private var started: Boolean? = null

    /** Loads the library and llama.cpp's backends once; false when there's none for this phone. */
    @Synchronized
    fun start(context: Context): Boolean {
        started?.let { return it }
        val ok = try {
            System.loadLibrary("dexxicon_llama")
            init(context.applicationInfo.nativeLibraryDir, ggmlLibraries(context).toTypedArray())
            true
        } catch (e: UnsatisfiedLinkError) {
            Log.i(TAG, "No llama.cpp in this build: ${e.message}")
            false
        }
        started = ok
        return ok
    }

    /**
     * The names of llama.cpp's backend libraries ("libggml-cpu-….so", "libggml-opencl.so") inside the
     * app's APKs, for the ABI this app runs as. Android doesn't unpack them, so the native side
     * can't list a folder for them; it opens them by name instead. Empty when they can't be read.
     */
    private fun ggmlLibraries(context: Context): List<String> {
        val info = context.applicationInfo
        val apks = listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()
        val entries = apks.flatMap { apk ->
            runCatching { ZipFile(apk).use { zip -> zip.entries().toList().map { it.name } } }.getOrDefault(emptyList())
        }
        val abi = Build.SUPPORTED_ABIS.firstOrNull { "lib/$it/libdexxicon_llama.so" in entries } ?: return emptyList()
        return entries.filter { it.startsWith("lib/$abi/libggml-") && it.endsWith(".so") }.map { it.substringAfterLast('/') }
    }

    @JvmStatic private external fun init(libraryDir: String, libraryNames: Array<String>)

    /** Whether llama.cpp found a GPU it can use. */
    @JvmStatic external fun hasGpu(): Boolean

    /** A session with the model at [path] loaded, or 0. */
    @JvmStatic external fun load(path: ByteArray, contextTokens: Int, gpu: Boolean): Long

    /** The answer's bytes, or null ([lastError] says why). */
    @JvmStatic external fun generate(handle: Long, prompt: ByteArray, grammar: ByteArray?, maxTokens: Int, temperature: Float): ByteArray?

    @JvmStatic external fun lastError(handle: Long): Int

    @JvmStatic external fun cancel(handle: Long)

    @JvmStatic external fun free(handle: Long)
}
