package net.dexxicon.reader.shared.reader.xray

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.Logger

/**
 * issue #811, part 2 — Apple's Foundation Models (iOS 26 with Apple Intelligence), which only Swift
 * can reach. Swift hands these over when the app starts (`XRayAppleAI.swift`); nothing is handed
 * over before iOS 26, and X-Ray reads the plain way there (or with its own model).
 */
class XRayAppleCalls(
    /**
     * issue #848 — Apple Intelligence's availability now, as an [AppleAiStatus] code: available, or
     * why not (the phone can't have it, it's switched off, its model is still downloading).
     */
    val availability: () -> Int,
    /** The model's context, prompt and answer together, in tokens. */
    val contextTokens: Int,
    /**
     * Starts call [id]: [task] is [XRayTask.ordinal]. [done] answers once, with the text, or null
     * and an [XRayAppleError] code.
     */
    val generate: (id: Int, task: Int, instructions: String, prompt: String, maxTokens: Int, done: (text: String?, error: Int) -> Unit) -> Unit,
    /** Stops call [id] (the book closed); its [done] isn't needed after. */
    val cancel: (id: Int) -> Unit,
)

/** The codes Swift answers a failed call with. */
object XRayAppleError {
    const val NONE = 0
    const val BUSY = 1
    const val TOO_LONG = 2
    const val UNAVAILABLE = 3
    const val REFUSED = 4
    const val OTHER = 5

    fun error(code: Int): XRayModelError = when (code) {
        BUSY -> XRayModelError.BUSY
        TOO_LONG -> XRayModelError.TOO_LONG
        UNAVAILABLE -> XRayModelError.UNAVAILABLE
        REFUSED -> XRayModelError.REFUSED
        else -> XRayModelError.OTHER
    }
}

private var calls: XRayAppleCalls? = null

fun setXRayAppleModel(apple: XRayAppleCalls) {
    calls = apple
}

/**
 * Apple's model as this phone has it: ready, or (#848) built in but not ready, when X-Ray waits for
 * it on [scope] (the open book's) instead of offering its own model; or not on this phone.
 */
internal fun appleBuiltIn(scope: CoroutineScope): XRayBuiltIn {
    val code = appleAiCode()
    val status = AppleAiStatus.of(code)
    // issue #874 — every book's X-Ray logs what it saw, so Report a problem's zip carries it.
    val next = when (status) {
        AppleAiStatus.READY -> "X-Ray reads with it"
        AppleAiStatus.GETTING_READY, AppleAiStatus.TURNED_OFF -> "X-Ray waits for it"
        AppleAiStatus.NONE -> "X-Ray uses its own model or reads the plain way"
    }
    Logger.i("XRay", "Apple Intelligence: ${AppleAiStatus.describe(code)}: $next")
    val apple = calls ?: return XRayBuiltIn.None
    return status.builtIn(model = { AppleXRayModel(apple) }, wait = { XRayAppleWait({ appleAvailability(apple) }, scope) })
}

/** issue #874 — Apple Intelligence as X-Ray sees it now: an [AppleAiStatus] code. */
internal fun appleAiCode(): Int = calls?.let(::appleAvailability) ?: AppleAiStatus.NO_FRAMEWORK

/** The phone's answer; in a debug build, the code in [XRayModelFiles.APPLE_AI_MARK] instead while it's there. */
private fun appleAvailability(apple: XRayAppleCalls): Int = appleAiOverride() ?: apple.availability()

private class AppleXRayModel(private val apple: XRayAppleCalls) : XRayModel {
    override val id: String = "apple"
    override val contextTokens: Int = apple.contextTokens
    override val maxOutputTokens: Int = MAX_OUTPUT_TOKENS

    /** Swift shapes the reading's answer itself (guided generation), and gives it back as JSON. */
    override val structured: Boolean = true

    override suspend fun generate(task: XRayTask, instructions: String, prompt: String): String = withContext(Dispatchers.Main) {
        val id = nextId++
        suspendCancellableCoroutine { done ->
            done.invokeOnCancellation { apple.cancel(id) }
            apple.generate(id, task.ordinal, instructions, prompt, if (task == XRayTask.READ) maxOutputTokens else SUMMARY_TOKENS) { text, error ->
                if (!done.isActive) return@generate
                if (text != null) {
                    done.resume(text)
                } else {
                    done.resumeWithException(XRayModelException(XRayAppleError.error(error), "Apple's model: error $error"))
                }
            }
        }
    }

    private companion object {
        /** Room for one piece's names and notes; Apple's 4,096 tokens hold prompt and answer together. */
        const val MAX_OUTPUT_TOKENS = 1_000
        const val SUMMARY_TOKENS = XRayAiBrain.SUMMARY_TOKENS
        var nextId = 1
    }
}
