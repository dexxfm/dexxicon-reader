package net.dexxicon.reader.shared.reader.xray

import android.content.Context
import com.google.mlkit.common.MlKit
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.dexxicon.reader.core.common.Logger

/**
 * issue #811, part 2 — Gemini Nano, the AI built into some Android phones (AICore), through ML Kit's
 * GenAI Prompt API. [model] is null on a phone without it, and while its model is still to be
 * downloaded: X-Ray reads the plain way then (part 3 brings a model of our own for those phones).
 * The model's download isn't started from here.
 */
object GeminiNano {
    private const val TAG = "XRay"

    /** The input limit when the phone doesn't say: what ML Kit documents for Gemini Nano. */
    private const val DEFAULT_TOKEN_LIMIT = 4_000

    /** The most an answer can be: Gemini Nano's limit through ML Kit. */
    const val MAX_OUTPUT_TOKENS = 256

    private val lock = Mutex()
    private var ready: XRayModel? = null

    /**
     * Gemini Nano, when this phone has it ready; null otherwise. Once ready it's kept for the run
     * of the app; until then each book asks again (a model that finished downloading counts).
     */
    suspend fun model(context: Context): XRayModel? = lock.withLock {
        ready?.let { return@withLock it }
        val found = try {
            // ML Kit doesn't start with the app (the manifest stops it, #619): it starts here.
            MlKit.initialize(context.applicationContext)
            val generation = Generation.getClient()
            when (val status = generation.checkStatus()) {
                FeatureStatus.AVAILABLE -> {
                    val limit = runCatching { generation.getTokenLimit() }.getOrNull()?.takeIf { it > 0 } ?: DEFAULT_TOKEN_LIMIT
                    GeminiNanoModel(generation, limit)
                }
                else -> {
                    Logger.i(TAG, "Gemini Nano isn't ready on this phone (status $status): X-Ray reads without AI")
                    generation.close()
                    null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // No AICore at all (most phones), or an AICore too old for this ML Kit.
            Logger.i(TAG, "No Gemini Nano on this phone: ${e.javaClass.simpleName} ${e.message}")
            null
        }
        ready = found
        found
    }
}

/** One Gemini Nano: a prompt in, its text out, its errors as [XRayModelError]. */
private class GeminiNanoModel(private val generation: GenerativeModel, tokenLimit: Int) : XRayModel {
    override val id: String = "nano"
    override val contextTokens: Int = tokenLimit
    override val maxOutputTokens: Int = GeminiNano.MAX_OUTPUT_TOKENS

    override suspend fun generate(task: XRayTask, instructions: String, prompt: String): String {
        // The instructions go first in the prompt: not every phone's Gemini Nano takes a system prompt.
        val request = generateContentRequest(TextPart("$instructions\n\n$prompt")) {
            temperature = if (task == XRayTask.READ) 0.1f else 0.3f
            topK = 16
            maxOutputTokens = this@GeminiNanoModel.maxOutputTokens
        }
        val response = try {
            generation.generateContent(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GenAiException) {
            throw XRayModelException(
                GeminiNanoErrors.error(e.errorCode),
                "Gemini Nano: ${e.errorCode} ${e.message}",
                retryAfterMs = runCatching { e.retryDelay?.toMillis() }.getOrNull(),
                cause = e,
            )
        }
        return response.candidates.firstOrNull()?.text
            ?: throw XRayModelException(XRayModelError.OTHER, "Gemini Nano gave no answer")
    }
}

/** ML Kit's error codes as X-Ray's: pure, so it's tested on its own. */
object GeminiNanoErrors {
    fun error(code: Int): XRayModelError = when (code) {
        GenAiException.ErrorCode.BUSY -> XRayModelError.BUSY
        GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> XRayModelError.QUOTA
        GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> XRayModelError.BACKGROUND
        GenAiException.ErrorCode.REQUEST_TOO_LARGE -> XRayModelError.TOO_LONG
        GenAiException.ErrorCode.NOT_AVAILABLE,
        GenAiException.ErrorCode.NOT_SUPPORTED,
        GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE,
        GenAiException.ErrorCode.AICORE_INCOMPATIBLE,
        GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE,
        -> XRayModelError.UNAVAILABLE
        else -> XRayModelError.OTHER
    }
}
