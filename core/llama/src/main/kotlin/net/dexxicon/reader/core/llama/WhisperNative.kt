package net.dexxicon.reader.core.llama

import android.content.Context

/**
 * issue #870 — whisper.cpp on Android (dexxicon_whisper.cpp), Read Along (AI)'s listening model. It
 * lives in the same library as llama.cpp and runs on the same ggml, so [start] is X-Ray's: false
 * when this build or phone has no library for it. Handles are a native session each.
 */
object WhisperNative {
    /** Loads the library and ggml's backends once; false when there's none for this phone. */
    fun start(context: Context): Boolean = LlamaNative.start(context)

    /** A session with the model at [path] loaded, or 0. */
    @JvmStatic external fun load(path: ByteArray): Long

    /**
     * The words in [pcm] (16 kHz mono), one per line as "start_ms\tend_ms\tword", as UTF-8; null when
     * it failed or was cancelled. [language] is whisper's code, or null to let it tell.
     */
    @JvmStatic external fun transcribe(handle: Long, pcm: FloatArray, language: ByteArray?, threads: Int): ByteArray?

    @JvmStatic external fun knowsLanguage(language: ByteArray): Boolean

    @JvmStatic external fun cancel(handle: Long)

    @JvmStatic external fun free(handle: Long)
}
