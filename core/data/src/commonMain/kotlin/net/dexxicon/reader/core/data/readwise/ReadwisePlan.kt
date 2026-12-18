package net.dexxicon.reader.core.data.readwise

import kotlin.time.Instant
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import net.dexxicon.reader.core.data.sites.SiteErrors
import net.dexxicon.reader.core.model.Highlight
import net.dexxicon.reader.core.model.HighlightColor
import net.dexxicon.reader.core.model.HighlightPages
import net.dexxicon.reader.core.serverapi.readwise.Readwise
import net.dexxicon.reader.core.serverapi.readwise.ReadwiseApiException
import net.dexxicon.reader.core.serverapi.readwise.ReadwiseAuthException
import net.dexxicon.reader.core.serverapi.readwise.RwHighlight
import net.dexxicon.reader.core.serverapi.readwise.RwHighlightPatch
import net.dexxicon.reader.core.serverapi.readwise.RwNewHighlight

/** What was last sent to Readwise for one highlight: its Readwise id and how it looked. */
@Serializable
data class ReadwiseSent(val id: Long? = null, val sig: String)

/**
 * issue #796 — one book as Readwise has it: the Readwise book, and each highlight sent to it by
 * the app's own highlight id. Kept per book in the Readwise store.
 */
@Serializable
data class ReadwiseBook(
    val readwiseId: Long? = null,
    val title: String,
    val author: String? = null,
    val coverSent: Boolean = false,
    val highlights: Map<String, ReadwiseSent> = emptyMap(),
    val sentAt: Long = 0L,
)

/** The book's details Readwise gets with its first highlights. */
data class ReadwiseBookInfo(val title: String, val author: String?, val coverUrl: String?)

/** How much of a book a send covers. */
enum class ReadwiseMode {
    /** New highlights go, and edits and deletions when that switch is on. */
    ALL,

    /** Only edits and deletions of highlights Readwise already has. */
    EDITS,
}

/** What a send has to do to make Readwise match the book. */
data class ReadwiseChanges(
    val create: List<Highlight> = emptyList(),
    val update: List<Pair<Highlight, Long>> = emptyList(),
    val delete: List<Pair<String, Long>> = emptyList(),
    /** Sent once, gone here, and edits aren't sent: Readwise keeps them, the app forgets them. */
    val forget: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = create.isEmpty() && update.isEmpty() && delete.isEmpty() && forget.isEmpty()
}

/** Where a highlight is in its book, as Readwise takes it. */
data class ReadwiseLocation(val location: Int, val type: String)

/**
 * issue #796 — the pure part of sending highlights to Readwise:
 *  - one Readwise book per book, filed under Books with Dexxicon Reader as the source;
 *  - each highlight carries its own `highlight_url` ([highlightUrl]), so sending it again
 *    updates it rather than copying it;
 *  - the page when every highlight in the book has one, otherwise its order in the book;
 *  - notes go as they are (Readwise turns ".word" into tags itself);
 *  - colour goes as Readwise's nearest of its six.
 */
object ReadwisePlan {
    const val CATEGORY = "books"

    fun highlightUrl(highlightId: String): String = "dexxicon://highlight/$highlightId"

    /** Each highlight's place: pages when all of them have one, else their order (1, 2, 3…). */
    fun locations(highlights: List<Highlight>): Map<String, ReadwiseLocation> {
        val pages = highlights.associate { it.id to HighlightPages.pageOf(it) }
        if (highlights.isNotEmpty() && pages.values.all { it != null }) {
            return pages.mapValues { ReadwiseLocation(it.value!!, "page") }
        }
        return highlights.sortedWith(compareBy<Highlight> { it.progression }.thenBy { it.createdAt })
            .mapIndexed { i, h -> h.id to ReadwiseLocation(i + 1, "order") }.toMap()
    }

    /** Readwise's colour for [color]: its six are yellow, blue, pink, orange, green and purple. */
    fun color(color: HighlightColor): String = when (color) {
        HighlightColor.YELLOW, HighlightColor.GRAY -> "yellow"
        HighlightColor.GREEN, HighlightColor.BOOKORBIT_GREEN, HighlightColor.OLIVE -> "green"
        HighlightColor.BLUE, HighlightColor.BOOKORBIT_BLUE, HighlightColor.CYAN -> "blue"
        HighlightColor.PINK, HighlightColor.RED -> "pink"
        HighlightColor.PURPLE, HighlightColor.BOOKORBIT_PURPLE -> "purple"
        HighlightColor.ORANGE -> "orange"
    }

    /** The colour Readwise gives a new highlight; any other is set straight after. */
    const val DEFAULT_COLOR = "yellow"

    fun text(h: Highlight): String = h.text.trim().take(Readwise.MAX_TEXT)

    fun note(h: Highlight): String? = h.note?.trim()?.takeIf { it.isNotEmpty() }?.take(Readwise.MAX_NOTE)

    /** How [h] looks to Readwise; a change in it means Readwise needs the edit. */
    fun signature(h: Highlight, location: ReadwiseLocation?): String =
        fnv1a(listOf(text(h), note(h).orEmpty(), color(h.color), location?.let { "${it.type}:${it.location}" }.orEmpty()).joinToString("\u0001"))

    fun toNew(h: Highlight, book: ReadwiseBookInfo, location: ReadwiseLocation?): RwNewHighlight = RwNewHighlight(
        text = text(h),
        title = book.title.trim().take(Readwise.MAX_TITLE).ifEmpty { "Untitled" },
        author = book.author?.trim()?.takeIf { it.isNotEmpty() }?.take(Readwise.MAX_AUTHOR),
        sourceType = Readwise.SOURCE_TYPE,
        category = CATEGORY,
        note = note(h),
        location = location?.location,
        locationType = location?.type,
        highlightedAt = h.createdAt.takeIf { it > 0 }?.let { Instant.fromEpochMilliseconds(it).toString() },
        highlightUrl = highlightUrl(h.id),
    )

    /** An edit: every field Readwise lets the app change, the note cleared with "". */
    fun toPatch(h: Highlight, location: ReadwiseLocation?): RwHighlightPatch =
        RwHighlightPatch(text = text(h), note = note(h).orEmpty(), location = location?.location, color = color(h.color))

    /**
     * What a send of this book has to do, from the book as it is here ([local]) and what Readwise
     * was last sent ([sent]). [mode] [ReadwiseMode.EDITS] makes nothing new; with [editsOn] off,
     * edits stay unsent and highlights deleted here are only forgotten.
     */
    fun changes(local: List<Highlight>, sent: ReadwiseBook?, mode: ReadwiseMode, editsOn: Boolean): ReadwiseChanges {
        val kept = local.filter { text(it).isNotEmpty() }
        val known = sent?.highlights.orEmpty()
        val places = locations(kept)
        val create = if (mode == ReadwiseMode.ALL) kept.filter { it.id !in known } else emptyList()
        val update = if (!editsOn) emptyList() else kept.mapNotNull { h ->
            val was = known[h.id] ?: return@mapNotNull null
            val id = was.id ?: return@mapNotNull null
            if (was.sig == signature(h, places[h.id])) null else h to id
        }
        val here = kept.map { it.id }.toSet()
        val gone = known.filterKeys { it !in here }
        val delete = if (editsOn) gone.mapNotNull { (k, v) -> v.id?.let { k to it } } else emptyList()
        val forget = gone.keys.filter { k -> delete.none { it.first == k } }
        return ReadwiseChanges(create, update, delete, forget)
    }

    /**
     * Readwise's id for each highlight just sent ([sent]): by the `highlight_url` it was made
     * with, then by its text (Readwise keeps one highlight per text in a book), then, when
     * nothing else tells them apart and the counts agree, in the order sent.
     */
    fun pairIds(sent: List<Highlight>, listed: List<RwHighlight>, modified: List<Long>): Map<String, Long> {
        val byUrl = listed.filter { it.url != null }.associateBy { it.url }
        val byText = listed.groupBy { squash(it.text) }
        val out = mutableMapOf<String, Long>()
        sent.forEach { h ->
            val hit = byUrl[highlightUrl(h.id)] ?: byText[squash(text(h))]?.singleOrNull()
            if (hit != null) out[h.id] = hit.id
        }
        if (out.size < sent.size && modified.size == sent.size && out.isEmpty()) {
            sent.forEachIndexed { i, h -> out[h.id] = modified[i] }
        }
        return out
    }

    private fun squash(text: String): String = text.trim().replace(Regex("\\s+"), " ")

    /** 64-bit FNV-1a of [s]'s UTF-8, as hex: the same on every platform. */
    internal fun fnv1a(s: String): String {
        var hash = -0x340d631b7bdddcdbL
        s.encodeToByteArray().forEach { b ->
            hash = hash xor (b.toLong() and 0xff)
            hash *= 0x100000001b3L
        }
        return hash.toULong().toString(16)
    }
}

/** When to try a failed send again. */
object ReadwiseRetry {
    /** Offline or Readwise down: 30 seconds, then 2, 10, 30 and 60 minutes. */
    val BACKOFF = listOf(30_000L, 120_000L, 600_000L, 1_800_000L, 3_600_000L)

    /**
     * How long to wait after [e] before trying again, on the [attempt]th failure in a row (from
     * 0); null when only a new token or a new try by the reader can help.
     */
    fun after(e: Throwable, attempt: Int, backoff: List<Long> = BACKOFF): Long? = when {
        e is ReadwiseAuthException -> null
        e is ReadwiseApiException && e.status == 429 -> (e.retryAfterSeconds ?: 60).coerceAtLeast(1) * 1000L
        e is ReadwiseBookUnknownException -> backoff[attempt.coerceIn(0, backoff.lastIndex)]
        e is IOException || SiteErrors.isUnreachable(e) -> backoff[attempt.coerceIn(0, backoff.lastIndex)]
        else -> null
    }

    /** Whether [e] means nothing more can go now, so the rest of the queue waits too. */
    fun stopsAll(e: Throwable): Boolean = e is ReadwiseAuthException || (e !is ReadwiseBookUnknownException && after(e, 0) != null)
}

/** The book's title couldn't be found (its server is offline): its highlights wait. */
class ReadwiseBookUnknownException : Exception("The book's details couldn't be loaded")
