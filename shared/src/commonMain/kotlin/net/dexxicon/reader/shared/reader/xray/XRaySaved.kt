package net.dexxicon.reader.shared.reader.xray

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * issue #811 — what X-Ray knows about one book, kept in a file with the app's own files (not a
 * database table): the names, where each comes up, the notes the brain kept, the book's own cast
 * list or glossary, the reader's own notes, and how far the reading got, so it carries on there.
 */
@Serializable
data class XRaySaved(
    @SerialName("v") val version: Int = VERSION,
    /** [XRayBrain.id] of what read the book. */
    @SerialName("brain") val brain: String = "",
    @SerialName("chunk") val chunkChars: Int = 0,
    /** The book's reading order, as [XRayBook.signature]: another edition starts again. */
    @SerialName("book") val book: String = "",
    /** How many chunks each file of the reading order has, once it has been read for the first time. */
    @SerialName("chunks") val chunkCounts: Map<Int, Int> = emptyMap(),
    /** Each file's text length, once read: where in the file a mention is, from its offset. */
    @SerialName("len") val lengths: Map<Int, Int> = emptyMap(),
    /** The chunks read ([chunkKey]). */
    @SerialName("done") val done: Set<String> = emptySet(),
    /** For each chunk read: how many of [names] its mentions were looked for. Fewer than there are now: looked for again. */
    @SerialName("searched") val searched: Map<String, Int> = emptyMap(),
    /** Words that may be names, until they've come up often enough. */
    @SerialName("maybe") val evidence: Map<String, XRayEvidence> = emptyMap(),
    @SerialName("names") val names: List<XRayName> = emptyList(),
    @SerialName("mentions") val mentions: List<XRayMention> = emptyList(),
    @SerialName("notes") val notes: List<XRayNote> = emptyList(),
    /** Entries of the book's own cast list or glossary. */
    @SerialName("fromBook") val fromBook: List<XRayBookEntry> = emptyList(),
    /** Files of the reading order holding a cast list or glossary: not read for names. */
    @SerialName("sections") val sections: Set<Int> = emptySet(),
    /** The cast list and glossary have been looked for. */
    @SerialName("scanned") val sectionsScanned: Boolean = false,
    /** Every chunk read, and every mention found. */
    @SerialName("finished") val finished: Boolean = false,
    /** issue #897 — the book's script has no capital letters; null until enough of it is read (or it was read before this was kept). */
    @SerialName("nocaps") val noCapitals: Boolean? = null,
    /** The reader's own note on a name, by the name. Kept when the book is read again. */
    @SerialName("yours") val yourNotes: Map<String, String> = emptyMap(),
) {
    companion object {
        const val VERSION = 1

        fun chunkKey(chapter: Int, chunk: Int): String = "$chapter.$chunk"
    }
}

@Serializable
data class XRayName(
    @SerialName("n") val name: String,
    @SerialName("k") val kind: XRayKind = XRayKind.NAME,
    /** Found in any case ("salt guild" from a glossary), not only as written. */
    @SerialName("i") val caseless: Boolean = false,
)

/** Where a name comes up: at [offset] in the text of file [chapter] (chunk [chunk]), on [page]. */
@Serializable
data class XRayMention(
    /** Index into [XRaySaved.names]. */
    @SerialName("n") val name: Int,
    @SerialName("c") val chapter: Int,
    @SerialName("k") val chunk: Int,
    @SerialName("o") val offset: Int,
    @SerialName("p") val page: Int,
    /** The text as it is in the book, when that isn't the name exactly ("Salt guild"). */
    @SerialName("t") val text: String? = null,
    /** The text just before and after, for finding it on the page. */
    @SerialName("b") val before: String = "",
    @SerialName("a") val after: String = "",
    /** Its sentence, for the card and the list of mentions. */
    @SerialName("s") val sentence: String = "",
)

/** A note the brain kept on a name ([XRaySaved.names] index), from [page]. */
@Serializable
data class XRayNote(
    @SerialName("n") val name: Int,
    @SerialName("p") val page: Int,
    @SerialName("t") val text: String,
)

/** How often a word that may be a name has come up. */
@Serializable
data class XRayEvidence(
    @SerialName("t") val times: Int = 0,
    @SerialName("m") val midSentence: Int = 0,
    @SerialName("p") val person: Int = 0,
    @SerialName("l") val place: Int = 0,
    /** issue #897 — after an article in German: an everyday noun. */
    @SerialName("u") val noun: Int = 0,
)

/**
 * An entry of the book's own cast list or glossary: [name], what the book says ([text]), the section's
 * title ("Cast of characters") and where the entry is, to open that page.
 */
@Serializable
data class XRayBookEntry(
    @SerialName("n") val name: String,
    @SerialName("t") val text: String,
    @SerialName("s") val section: String,
    @SerialName("c") val chapter: Int,
    @SerialName("o") val offset: Int,
    @SerialName("p") val page: Int,
    @SerialName("b") val before: String = "",
    @SerialName("a") val after: String = "",
    @SerialName("k") val kind: XRayKind = XRayKind.NAME,
)
