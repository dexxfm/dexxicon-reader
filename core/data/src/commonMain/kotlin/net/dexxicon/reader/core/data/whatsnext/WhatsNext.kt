package net.dexxicon.reader.core.data.whatsnext

import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.datastore.WhatsNextSetup
import net.dexxicon.reader.core.datastore.WhatsNextShelf
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverGenre
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverSeriesEntry
import kotlin.math.floor

/** issue #583 — one book on a What's next shelf. */
data class NextBook(
    /** Unique within its shelf. */
    val key: String,
    val title: String,
    val author: String?,
    val coverUrl: String?,
    /** Its number in the series, on the series shelf. */
    val position: Double? = null,
    val audiobook: Boolean = false,
    /** Where it is on your servers; null for a book you'd have to find elsewhere. */
    val library: SocialLibraryLink? = null,
    /** Hardcover's book, when known: for Want to read and Open on Hardcover. */
    val hardcoverId: Int? = null,
    /** Read on your servers or on Hardcover. */
    val read: Boolean = false,
    /** "Want to read" and the like, when it's on your Hardcover shelves. */
    val hardcoverShelf: String? = null,
)

/** issue #583 — one shelf of What's next. */
data class NextShelf(
    val kind: WhatsNextShelf,
    /** "Next in The Expanse", "Like Ivanhoe", "More Science Fiction", "More by Walter Scott". */
    val title: String,
    /** "Your servers", "Hardcover", or both. */
    val source: String,
    val books: List<NextBook>,
)

/** issue #583 — the What's next screen's contents. */
data class WhatsNextPage(
    val shelves: List<NextShelf>,
    /** Signed in to Hardcover: when not, the Hardcover shelves are left out and a card offers it. */
    val hardcoverConnected: Boolean,
    /** Hardcover was asked and failed (busy, timed out); the shelves from your servers still show. */
    val hardcoverError: String? = null,
)

/**
 * issue #583 — the pure parts of What's next: Hardcover offers no "similar books", so they're
 * worked out from its lists and genre tags (checked 7 Dec 2026), and its series list
 * translations and editions at the same numbers.
 */
object WhatsNextRules {

    /** Genres too broad to say anything about a book. */
    private val BROAD = setOf("fiction", "nonfiction", "non-fiction", "general", "books", "literature", "novels")

    /** The book's three most-tagged genres, leaving out the broad ones. */
    fun genres(tags: List<HardcoverGenre>): List<String> =
        tags.filter { it.name.trim().lowercase() !in BROAD }
            .sortedByDescending { it.count }
            .map { it.name }
            .distinct()
            .take(3)

    /**
     * The books that share the most lists with the book ([self]), most shared first. Only books
     * on two or more of its lists, unless that leaves fewer than [want]; then those on one too.
     */
    fun overlap(lists: List<List<Int>>, self: Int, want: Int): List<Int> {
        val counts = mutableMapOf<Int, Int>()
        lists.forEach { list -> list.distinct().filter { it != self }.forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        val ranked = counts.entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
        val strong = ranked.filter { it.value >= 2 }.map { it.key }
        return if (strong.size >= want) strong else ranked.map { it.key }
    }

    /**
     * The books of a Hardcover series after [after] (all of it when null): one per whole number
     * (novellas at 1.5 and the like are left out), the most-read where several share a number.
     */
    fun seriesPicks(entries: List<HardcoverSeriesEntry>, after: Double?): List<HardcoverSeriesEntry> =
        entries.filter { it.position == floor(it.position) && (after == null || it.position > after) }
            .groupBy { it.position }
            .map { (_, same) -> same.maxBy { it.usersCount } }
            .sortedBy { it.position }

    /**
     * The series shelf: the books on your servers first, then Hardcover's for the numbers your
     * servers don't have, in series order.
     */
    fun mergeSeries(mine: List<NextBook>, hardcover: List<NextBook>): List<NextBook> {
        val have = mine.mapNotNull { it.position?.let(::floor) }.toSet()
        val mineIds = mine.mapNotNull { it.hardcoverId }.toSet()
        val extra = hardcover.filter { (it.position?.let(::floor) ?: -1.0) !in have && it.hardcoverId !in mineIds }
        return (mine + extra).sortedWith(compareBy<NextBook> { it.position ?: Double.MAX_VALUE }.thenBy { it.library == null })
    }

    /**
     * A shelf as set up: read books left out ([WhatsNextSetup.hideRead]), only books on your
     * servers ([WhatsNextSetup.onlyMine]), audiobooks first after an audiobook, and at most
     * [WhatsNextSetup.perShelf] of them.
     */
    fun arrange(books: List<NextBook>, setup: WhatsNextSetup, afterAudiobook: Boolean): List<NextBook> {
        var kept = books.distinctBy { it.key }
        if (setup.hideRead) kept = kept.filterNot { it.read }
        if (setup.onlyMine) kept = kept.filter { it.library != null }
        if (afterAudiobook && setup.audiobooksFirst) kept = kept.sortedByDescending { it.audiobook }
        return kept.take(setup.perShelf)
    }

    fun title(kind: WhatsNextShelf, book: String, series: String?, genre: String?, author: String?): String = when (kind) {
        WhatsNextShelf.SERIES -> series?.let { "Next in $it" } ?: "Next in the series"
        WhatsNextShelf.SIMILAR -> "Like $book"
        WhatsNextShelf.GENRE -> genre?.let { "More $it" } ?: "More in the genre"
        WhatsNextShelf.AUTHOR -> author?.let { "More by $it" } ?: "More by the author"
    }

    /** Whether a server book counts as read from its progress (0–1). */
    fun readFromPercent(percent: Double?): Boolean = (percent ?: 0.0) >= READ_PERCENT

    /** Whether [authors] include [name], ignoring case and spacing. */
    fun byAuthor(authors: List<String>, name: String): Boolean {
        val key = name.trim().lowercase().replace(Regex("\\s+"), " ")
        return authors.any { it.trim().lowercase().replace(Regex("\\s+"), " ") == key }
    }

    private const val READ_PERCENT = 0.98
}
