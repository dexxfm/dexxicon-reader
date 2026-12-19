package net.dexxicon.reader.shared.reader.xray

/**
 * issue #811, part 2 — the phone's own AI, as X-Ray uses it: one prompt in, its text out. Gemini
 * Nano (ML Kit, Android) and Apple's Foundation Models (iOS 26) sit behind this, so the prompts,
 * the parsing and the retries ([XRayAiBrain]) are the same on both, and tested with a fake.
 */
interface XRayModel {
    /** Which model this is ("nano", "apple"). Part of the brain's id: another model reads the book again. */
    val id: String

    /** How many tokens one call may hold, prompt and answer together. */
    val contextTokens: Int

    /** The most tokens an answer may have. */
    val maxOutputTokens: Int

    /**
     * Whether the model shapes a [XRayTask.READ] answer itself (Apple's guided generation), so the
     * prompt needn't describe the JSON. It answers the same JSON either way.
     */
    val structured: Boolean get() = false

    /**
     * The model's answer to [prompt], following [instructions]. Throws [XRayModelException] when
     * the model can't answer; cancelling the caller cancels the call.
     */
    suspend fun generate(task: XRayTask, instructions: String, prompt: String): String
}

/** What a call is for: reading a piece of the book (JSON back), or a name's summary (plain text). */
enum class XRayTask { READ, SUMMARY }

/** Why a model didn't answer. */
enum class XRayModelError {
    /** Busy with something else: try again shortly ([XRayModelException.retryAfterMs]). */
    BUSY,

    /** The phone's daily battery allowance for the app's AI is used up: try again tomorrow. */
    QUOTA,

    /** The app isn't on screen: the phone only runs its AI for the app in front. */
    BACKGROUND,

    /** The prompt is longer than the model takes. */
    TOO_LONG,

    /** The model went away (turned off, being updated, no space). */
    UNAVAILABLE,

    /** The model wouldn't answer this text (its safety rules). */
    REFUSED,
    OTHER,
}

class XRayModelException(
    val error: XRayModelError,
    message: String? = null,
    val retryAfterMs: Long? = null,
    cause: Throwable? = null,
) : Exception(message ?: error.name, cause)
