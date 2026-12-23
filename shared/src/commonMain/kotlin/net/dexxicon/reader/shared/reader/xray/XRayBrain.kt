package net.dexxicon.reader.shared.reader.xray

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * issue #811 — what reads the book for X-Ray: it finds the names in one piece of the book at a
 * time, says what kind each is, and keeps short notes on them, each tied to its page. Then, for the
 * card, it writes a spoiler-free summary from the notes before the reader's page only.
 *
 * Part 1 ships [XRayPlainBrain] (no AI: names that repeat, no notes, no summary). Parts 2 and 3 put
 * the phone's own AI (Gemini Nano, Apple's Foundation Models) and a downloaded model behind this same
 * interface. The engine ([XRayEngine]) calls it one chunk at a time, on a background thread, and only
 * while the book is open and on screen (both phones stop on-device AI in the background). Every call
 * may be cancelled; nothing is kept between calls except what the engine saves, so reading carries on
 * where it left off next time the book opens.
 */
interface XRayBrain {
    /** Kept with what it found: a different brain, or a new version of one, reads the book again. */
    val id: String

    /** How much of the book one [read] takes, in characters (for a model, a few thousand tokens). */
    val chunkChars: Int

    /** Whether [summary] writes anything. Without, the card is the simpler one (board 8). */
    val summaries: Boolean

    /** The names in [chunk], and notes on them from it. [known] are the names found so far, so spellings and kinds stay the same. */
    suspend fun read(chunk: XRayChunk, known: List<XRayKnown>): XRayRead

    /**
     * A short summary of [name] for the card, written only from [notes] (all of them from pages
     * before the reader's, see [XRaySpoilers.notesBefore]), or why it couldn't be (#852); null when
     * this brain doesn't write summaries at all.
     */
    suspend fun summary(name: String, kind: XRayKind, notes: List<XRayNote>): XRaySummary?
}

/**
 * issue #852 — what the card's "Summary so far" shows: the summary, or why there isn't one, so the
 * section never just disappears. Only a [Text] is kept for the next tap; a [Failed] one is asked for
 * again the next time the card opens.
 */
sealed interface XRaySummary {
    data class Text(val text: String) : XRaySummary

    data class Failed(val problem: XRaySummaryProblem) : XRaySummary
}

/**
 * issue #852 — why there's no summary. [tryAgain]: the card offers Try again, since asking again
 * soon may work. The others clear up by themselves (or not at all), and the card asks again each
 * time it opens. The wording is [XRayText.summaryProblem].
 */
enum class XRaySummaryProblem(val tryAgain: Boolean) {
    /** No notes on the name before the reader's page yet (or only the book's own list has it). */
    NOT_ENOUGH(tryAgain = false),

    /** The downloaded model (or the phone's built-in AI, #844) is still downloading, or its download stopped. */
    MODEL_NOT_READY(tryAgain = false),

    /** #848: Apple Intelligence is still getting ready, or switched off. */
    WAITING_FOR_AI(tryAgain = false),

    /** The phone's AI stayed busy with something else. */
    BUSY(tryAgain = true),

    /** The phone's daily allowance for the app's AI is used up. */
    DAILY_LIMIT(tryAgain = false),

    /** The phone only lets its AI work for the app in front (a window over it, split screen). */
    BACKGROUND(tryAgain = true),

    /** The phone's AI went away for now: turned off, being updated, not enough room or memory to load. */
    UNAVAILABLE(tryAgain = true),

    /** Too many notes for the model, even after cutting them down. */
    TOO_MUCH(tryAgain = false),

    /** The model wouldn't write about it (its safety rules); the same notes would get the same answer. */
    REFUSED(tryAgain = false),

    /** The model failed, or answered with nothing usable. */
    FAILED(tryAgain = true),
    ;

    companion object {
        /** Why a summary failed, from why the model didn't answer. Pure, so it's tested on its own. */
        fun of(error: XRayModelError): XRaySummaryProblem = when (error) {
            XRayModelError.BUSY -> BUSY
            XRayModelError.QUOTA -> DAILY_LIMIT
            XRayModelError.BACKGROUND -> BACKGROUND
            XRayModelError.TOO_LONG -> TOO_MUCH
            XRayModelError.UNAVAILABLE -> UNAVAILABLE
            XRayModelError.REFUSED -> REFUSED
            XRayModelError.OTHER -> FAILED
        }

        /**
         * Why there can't be a summary yet because of the model itself, from the download pill's
         * [state]; null when it's ready (or there's nothing to wait for).
         */
        fun ofModel(state: XRayModelState?): XRaySummaryProblem? = when (state) {
            null, is XRayModelState.Ready -> null
            is XRayModelState.Waiting -> WAITING_FOR_AI
            XRayModelState.Absent, is XRayModelState.Downloading, is XRayModelState.Checking, is XRayModelState.Failed -> MODEL_NOT_READY
        }
    }
}

/** One piece of the book: part of file [chapter] of the reading order, on pages [firstPage] to [lastPage]. */
data class XRayChunk(
    val chapter: Int,
    val index: Int,
    val text: String,
    val firstPage: Int,
    val lastPage: Int,
)

data class XRayKnown(val name: String, val kind: XRayKind)

/** What a brain found in a chunk. */
data class XRayRead(val found: List<XRayFound>, val notes: List<XRayChunkNote> = emptyList())

/**
 * A name a brain found. [sure] names count at once (a model, or the book's own cast list); the rest
 * count once they've come up [XRayLearning.TIMES] times, at least once not at the start of a sentence.
 * [times], [midSentence] and the hints are how often each was seen in this chunk. [nounHints]: met
 * after an article in German, so an everyday noun (issue #897). [needs]: the times it must come up.
 */
data class XRayFound(
    val name: String,
    val kind: XRayKind = XRayKind.NAME,
    val sure: Boolean = false,
    val times: Int = 1,
    val midSentence: Int = 0,
    val personHints: Int = 0,
    val placeHints: Int = 0,
    val nounHints: Int = 0,
    val needs: Int = XRayLearning.TIMES,
)

/** A short note on [name] from a chunk, and the page it's from. */
data class XRayChunkNote(val name: String, val text: String, val page: Int)

/** What a name is. [label] is the card's line under the name, [group] the All names tab. */
@Serializable
enum class XRayKind(val label: String, val group: String) {
    @SerialName("person") PERSON("Person", "People"),
    @SerialName("place") PLACE("Place", "Places"),
    @SerialName("term") TERM("Term", "Terms"),
    /** Not known: the plain brain can't always tell. */
    @SerialName("name") NAME("Name in this book", "Other"),
}
