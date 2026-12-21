package net.dexxicon.reader.shared.reader.readalong.ai

import android.content.Context
import net.dexxicon.reader.core.llama.WhisperNative

/**
 * issue #870 — whisper.cpp on Android ([WhisperNative]) as Read Along (AI)'s listening model. One
 * session at a time: one book listens at a time.
 */
private class AndroidReadAlongSpeech : ReadAlongSpeech {
    @Volatile
    private var handle = 0L

    override fun load(path: String): Boolean {
        unload()
        handle = WhisperNative.load(path.encodeToByteArray())
        return handle != 0L
    }

    override fun transcribe(pcm: FloatArray, language: String?): String? {
        val h = handle
        if (h == 0L) return null
        return WhisperNative.transcribe(h, pcm, language?.encodeToByteArray(), threads)?.decodeToString()
    }

    override fun cancel() {
        handle.takeIf { it != 0L }?.let(WhisperNative::cancel)
    }

    override fun unload() {
        val h = handle
        handle = 0L
        if (h != 0L) WhisperNative.free(h)
    }

    /**
     * Four, the speed test's best on phones and the Mac alike (owner, 2026-12-20), leaving two
     * cores for the player and the page: with every core busy, whisper.cpp's threads wait on each
     * other and a piece takes many times longer (seen on a 4-core emulator: 30 s of audio in 131 s).
     */
    private val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(1, 4)
}

/** Sets up Read Along (AI)'s listening model on Android as the app starts, when this build has whisper.cpp for this phone. */
fun installReadAlongSpeech(context: Context) {
    val app = context.applicationContext
    ReadAlongAi.install { if (WhisperNative.start(app)) AndroidReadAlongSpeech() else null }
}
