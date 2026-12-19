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
     * before the reader's, see [XRaySpoilers.notesBefore]); null when this brain doesn't write one.
     */
    suspend fun summary(name: String, kind: XRayKind, notes: List<XRayNote>): String?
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
 * [times], [midSentence] and the hints are how often each was seen in this chunk.
 */
data class XRayFound(
    val name: String,
    val kind: XRayKind = XRayKind.NAME,
    val sure: Boolean = false,
    val times: Int = 1,
    val midSentence: Int = 0,
    val personHints: Int = 0,
    val placeHints: Int = 0,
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
