package net.dexxicon.reader.shared.reader.lookup

import android.content.Context
import com.google.mlkit.common.MlKit

/**
 * issue #871 — ML Kit is started once for the whole app. The manifest stops it starting with the
 * app (#619), so the first part that needs it starts it: translation (#619) or X-Ray's Gemini Nano
 * (#811). ML Kit throws when it's started a second time, and each of them used to start it on its
 * own, so whichever came second failed: after a translation, X-Ray took the error for "no
 * Gemini Nano on this phone" and offered its own download; after X-Ray, translation failed.
 */
object MlKitStart {
    private val once = StartOnce()

    fun ensure(context: Context) = once.ensure { MlKit.initialize(context.applicationContext) }
}

/**
 * Runs [ensure]'s start the first time only. A start that throws "already initialized" (another
 * part of the app, or a library, got there first) counts as started; any other failure doesn't,
 * so the next call tries again. Pure, so it's tested on its own.
 */
internal class StartOnce {
    @Volatile
    private var started = false

    fun ensure(start: () -> Unit) {
        if (started) return
        synchronized(this) {
            if (started) return
            try {
                start()
            } catch (e: IllegalStateException) {
                if (e.message?.contains("already initialized", ignoreCase = true) != true) throw e
            }
            started = true
        }
    }
}
