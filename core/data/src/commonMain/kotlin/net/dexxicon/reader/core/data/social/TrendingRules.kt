package net.dexxicon.reader.core.data.social

import net.dexxicon.reader.core.data.hardcover.HardcoverRules
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverBook
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverOAuth
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverReview
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverTrendingPeriod

/** issue #576 — one book on Hardcover's trending list. */
data class TrendingBook(
    /** 1 for the top book. */
    val rank: Int,
    /** Hardcover's book id. */
    val id: Int,
    val slug: String?,
    val title: String,
    val author: String?,
    val coverUrl: String?,
    val year: Int?,
    val pages: Int?,
    /** Out of 5; null when no one has rated it. */
    val rating: Double?,
    val ratingsCount: Int?,
    /** People with it on a Hardcover shelf. */
    val readers: Int?,
    val description: String?,
    /** Where it is in your library; null when it isn't known to be. */
    val library: SocialLibraryLink? = null,
) {
    val webUrl: String get() = slug?.let { "${HardcoverOAuth.WEB_URL}/books/$it" } ?: HardcoverOAuth.WEB_URL
}

/** One page of the list. */
data class TrendingPage(val books: List<TrendingBook>, val hasMore: Boolean)

/** A trending book's own screen. */
data class TrendingDetails(
    val book: TrendingBook,
    /** "Want to read" when it's on your Hardcover shelves; null when it isn't. */
    val yourStatus: String?,
    /** People you follow on Hardcover with it, reviews first. */
    val friends: List<SocialEntry>,
    /** The most liked reviews by others, or empty when that switch is off. */
    val reviews: List<HardcoverReview>,
)

/** issue #576 — the parts of Trending that don't need Hardcover or a server. */
object TrendingRules {
    val DEFAULT_PERIOD = HardcoverTrendingPeriod.MONTH

    /** The saved period, or This month. */
    fun period(saved: String?): HardcoverTrendingPeriod =
        HardcoverTrendingPeriod.entries.firstOrNull { it.name == saved } ?: DEFAULT_PERIOD

    fun periodLabel(period: HardcoverTrendingPeriod): String = when (period) {
        HardcoverTrendingPeriod.WEEK -> "This week"
        HardcoverTrendingPeriod.MONTH -> "This month"
        HardcoverTrendingPeriod.THREE_MONTHS -> "Last 3 months"
        HardcoverTrendingPeriod.YEAR -> "This year"
        HardcoverTrendingPeriod.ALL_TIME -> "All time"
    }

    /** What the list under the dropdown is. */
    fun periodLine(period: HardcoverTrendingPeriod): String = when (period) {
        HardcoverTrendingPeriod.ALL_TIME -> "The books Hardcover readers have added most."
        else -> "The books Hardcover readers added most ${periodLabel(period).lowercase()}."
    }

    /** [book] at [rank]; null for a book without a title. */
    fun book(rank: Int, book: HardcoverBook): TrendingBook? {
        val title = book.title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return TrendingBook(
            rank = rank,
            id = book.id,
            slug = book.slug,
            title = title,
            author = book.author,
            coverUrl = book.image?.url,
            year = book.releaseYear,
            pages = book.pages?.takeIf { it > 0 },
            rating = book.rating?.takeIf { it > 0 },
            ratingsCount = book.ratingsCount,
            readers = book.usersCount,
            description = book.description?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /** The books for [ids] (the list's order), ranked from [offset] + 1. */
    fun page(ids: List<Int>, books: List<HardcoverBook>, offset: Int, limit: Int): TrendingPage {
        val byId = books.associateBy { it.id }
        val list = ids.mapIndexedNotNull { i, id -> byId[id]?.let { book(offset + i + 1, it) } }
        return TrendingPage(list, hasMore = ids.size >= limit)
    }

    /**
     * Whether [candidate], from a server's search, is the trending book [title] by [author]:
     * the same title (ignoring subtitles and articles) and, when both name authors, a shared
     * surname — the same test book details uses the other way round (#568). Series and
     * other groups aren't a book.
     */
    fun sameBook(title: String, author: String?, candidate: BookSummary): Boolean {
        if (candidate.opensGroup != null) return false
        val wanted = HardcoverRules.normalizeTitle(title)
        if (wanted.isBlank() || HardcoverRules.normalizeTitle(candidate.title) != wanted) return false
        val names = HardcoverRules.surnames(listOfNotNull(author))
        val theirs = HardcoverRules.surnames(candidate.authors)
        return names.isEmpty() || theirs.isEmpty() || names.any { it in theirs }
    }

    /** The search result that is the book: an ebook or comic before an audiobook. */
    fun pick(title: String, author: String?, results: List<BookSummary>): BookSummary? =
        results.filter { sameBook(title, author, it) }.minByOrNull { if (it.format == ContentFormat.AUDIOBOOK) 1 else 0 }

    /** "★ 4.3 · 14,193 readers" without the star. */
    fun rowLine(book: TrendingBook): String? = listOfNotNull(
        book.rating?.let(::stars),
        book.readers?.takeIf { it > 0 }?.let { "${grouped(it)} ${if (it == 1) "reader" else "readers"}" },
    ).joinToString(" · ").ifEmpty { null }

    /** "Andy Weir · 2021 · 496 pages". */
    fun byLine(book: TrendingBook): String? = listOfNotNull(
        book.author,
        book.year?.toString(),
        book.pages?.let { "$it pages" },
    ).joinToString(" · ").ifEmpty { null }

    /** "4.5 · 9,672 ratings · 20,523 readers" (the star is drawn). */
    fun ratingLine(book: TrendingBook): String? = listOfNotNull(
        book.rating?.let(::stars),
        book.ratingsCount?.takeIf { it > 0 }?.let { "${grouped(it)} ${if (it == 1) "rating" else "ratings"}" },
        book.readers?.takeIf { it > 0 }?.let { "${grouped(it)} ${if (it == 1) "reader" else "readers"}" },
    ).joinToString(" · ").ifEmpty { null }

    /** "In your library · BookOrbit". */
    fun libraryLine(link: SocialLibraryLink): String =
        link.serverName?.let { "In your library · $it" } ?: "In your library"

    /**
     * Who you follow has the book, from the feed already loaded: "Maya read it · Theo is
     * reading it", two people at most and "+N more" after that. Null when no one has.
     */
    fun friendsLine(entries: List<SocialEntry>): String? {
        val people = entries.distinctBy { it.person.kind to it.person.id }
        if (people.isEmpty()) return null
        val shown = people.take(2).joinToString(" · ") { "${it.person.name} ${didWithIt(it.verb)}" }
        return if (people.size > 2) "$shown · +${people.size - 2} more" else shown
    }

    private fun didWithIt(verb: SocialVerb): String = when (verb) {
        SocialVerb.REVIEWED -> "reviewed it"
        SocialVerb.REVIEWED_SERIES -> "reviewed the series"
        SocialVerb.FINISHED -> "read it"
        SocialVerb.READING -> "is reading it"
        SocialVerb.WANTS -> "wants to read it"
        SocialVerb.ON_HOLD -> "put it on hold"
        SocialVerb.DROPPED -> "dropped it"
    }

    /** 4.27 → "4.3". */
    fun stars(rating: Double): String {
        val tenths = kotlin.math.round(rating * 10).toInt()
        return "${tenths / 10}.${tenths % 10}"
    }

    /** 14193 → "14,193". */
    fun grouped(n: Int): String {
        val digits = kotlin.math.abs(n).toString()
        val out = StringBuilder()
        digits.forEachIndexed { i, c ->
            if (i > 0 && (digits.length - i) % 3 == 0) out.append(',')
            out.append(c)
        }
        return if (n < 0) "-$out" else out.toString()
    }
}
