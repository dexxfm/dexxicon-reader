package net.dexxicon.reader.core.data.social

import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverFriendBook
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverOAuth
import net.dexxicon.reader.core.serverapi.review.KavitaReaderReview
import net.dexxicon.reader.core.serverapi.review.KavitaSeriesReview

/** issue #569 — how Social turns what Hardcover and Kavita send into the feed. No I/O here. */
object SocialRules {

    /** issue #596 — the Hardcover book id in an entry's [SocialEntry.bookKey] ("hc:123"); null for other sources. */
    fun hardcoverBookId(bookKey: String?): Int? =
        bookKey?.takeIf { it.startsWith("hc:") }?.removePrefix("hc:")?.toIntOrNull()

    private const val WANT_TO_READ = 1
    private const val READING = 2
    private const val READ = 3

    /**
     * A followed Hardcover reader's latest with a book: a review when they wrote one, else
     * finished / reading / wants to read. Paused, stopped and ignored books aren't shown.
     * [library] finds the book in your library by its Hardcover id.
     */
    fun fromHardcover(row: HardcoverFriendBook, library: (Int) -> SocialLibraryLink?): SocialEntry? {
        val userBook = row.userBook
        val text = userBook.reviewRaw?.trim()?.takeIf { userBook.hasReview != false && it.isNotEmpty() }
        val read = userBook.reads.firstOrNull()
        val verb = when {
            text != null -> SocialVerb.REVIEWED
            userBook.statusId == READ -> SocialVerb.FINISHED
            userBook.statusId == READING -> SocialVerb.READING
            userBook.statusId == WANT_TO_READ -> SocialVerb.WANTS
            else -> return null
        }
        val at = when (verb) {
            SocialVerb.REVIEWED -> userBook.reviewedAt
            SocialVerb.FINISHED -> read?.finishedAt
            SocialVerb.READING -> read?.startedAt
            else -> null
        } ?: userBook.updatedAt
        val user = row.user
        return SocialEntry(
            key = "hc:${userBook.id}",
            person = SocialPerson(
                kind = SocialKind.HARDCOVER,
                id = user.id.toString(),
                name = user.name?.takeIf { it.isNotBlank() } ?: user.username,
                handle = user.username,
                avatarUrl = user.image?.url,
            ),
            verb = verb,
            title = row.book.title?.takeIf { it.isNotBlank() } ?: "Untitled",
            // The first author, not a cover artist or translator listed ahead of them.
            author = (row.book.contributions.filter { it.isAuthor }.ifEmpty { row.book.contributions })
                .firstNotNullOfOrNull { it.author?.name?.takeIf { n -> n.isNotBlank() } },
            coverUrl = row.book.image?.url,
            rating = userBook.rating?.takeIf { it > 0 },
            text = text,
            spoilers = text != null && userBook.reviewHasSpoilers == true,
            at = at,
            progress = read?.progress?.takeIf { userBook.statusId == READING && read.finishedAt == null && it > 0 }?.toInt(),
            bookKey = "hc:${row.book.id}",
            webUrl = row.book.slug?.let { "${HardcoverOAuth.WEB_URL}/books/$it" },
            library = library(row.book.id),
            source = SocialSource.Hardcover,
            finishedYear = read?.finishedAt?.take(4)?.toIntOrNull(),
        )
    }

    /** One of a Kavita reader's shared series reviews (chapter reviews aren't shown). */
    fun fromKavita(
        source: SocialSource,
        readerId: Int,
        review: KavitaReaderReview,
        coverUrl: String,
    ): SocialEntry? {
        if (review.chapterId != null) return null
        val text = review.body?.let(::plainText)?.takeIf { it.isNotEmpty() } ?: return null
        val seriesId = review.series?.id?.takeIf { it > 0 } ?: review.seriesId
        val title = review.series?.name?.takeIf { it.isNotBlank() } ?: "Series $seriesId"
        return SocialEntry(
            key = "kv:${source.id}:$readerId:$seriesId",
            person = kavitaPerson(source, readerId, review.username),
            verb = SocialVerb.REVIEWED_SERIES,
            title = title,
            author = review.writers.firstNotNullOfOrNull { it.name?.takeIf { n -> n.isNotBlank() } },
            coverUrl = coverUrl,
            rating = kavitaStars(review.rating),
            text = text,
            spoilers = false,
            at = review.createdUtc,
            bookKey = "kv:${source.id}:$seriesId",
            library = SocialLibraryLink(source.id, source.serverName, seriesId = seriesId.toString(), seriesName = title),
            source = source,
        )
    }

    /** A review of the series you're looking at, from Kavita's series page. */
    fun fromKavitaSeries(
        source: SocialSource,
        seriesId: String,
        seriesName: String,
        coverUrl: String?,
        review: KavitaSeriesReview,
    ): SocialEntry? {
        if (review.isExternal || review.chapterId != null) return null
        val text = (review.bodyJustText ?: review.body)?.let(::plainText)?.takeIf { it.isNotEmpty() } ?: return null
        return SocialEntry(
            key = "kv:${source.id}:${review.userId}:$seriesId",
            person = kavitaPerson(source, review.userId, review.username),
            verb = SocialVerb.REVIEWED_SERIES,
            title = seriesName,
            author = null,
            coverUrl = coverUrl,
            rating = kavitaStars(review.rating),
            text = text,
            spoilers = false,
            at = null,
            bookKey = "kv:${source.id}:$seriesId",
            library = SocialLibraryLink(source.id, source.serverName, seriesId = seriesId, seriesName = seriesName),
            source = source,
        )
    }

    private fun kavitaPerson(source: SocialSource, id: Int, username: String?) = SocialPerson(
        kind = SocialKind.KAVITA,
        id = id.toString(),
        name = username?.takeIf { it.isNotBlank() } ?: "Reader $id",
        serverId = source.id,
    )

    /** Kavita rates 0–5 in halves; 0 is unrated. */
    fun kavitaStars(rating: Float): Double? = rating.takeIf { it > 0f }?.let { (it * 2).toInt() / 2.0 }?.coerceIn(0.5, 5.0)

    /** Kavita reviews are HTML from its editor: tags out, paragraphs kept. */
    fun plainText(html: String): String = html
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</p>\\s*<p[^>]*>"), "\n\n")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'")
        .lines().joinToString("\n") { it.trimEnd() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

    /** All sources' entries as one feed, newest first; entries without a date go last. */
    fun merge(lists: Collection<List<SocialEntry>>): List<SocialEntry> =
        lists.flatten().distinctBy { it.key }.sortedByDescending { it.sortKey }

    /** "2 reviews · 1 reading" over a book's friends. */
    fun summary(entries: List<SocialEntry>): String {
        val reviews = entries.count { it.hasReview }
        val reading = entries.count { it.verb == SocialVerb.READING }
        val finished = entries.count { !it.hasReview && it.verb == SocialVerb.FINISHED }
        return listOfNotNull(
            reviews.takeIf { it > 0 }?.let { "$it ${if (it == 1) "review" else "reviews"}" },
            reading.takeIf { it > 0 }?.let { "$it reading" },
            finished.takeIf { it > 0 }?.let { "$it finished" },
        ).joinToString(" · ")
    }

    /** What a friend did with this book, in a few words: "Read in 2025", "Reading, 41%". */
    fun shortLine(entry: SocialEntry): String = when (entry.verb) {
        SocialVerb.READING -> entry.progress?.let { "Reading, $it%" } ?: "Reading"
        SocialVerb.FINISHED -> entry.finishedYear?.let { "Read in $it" } ?: "Read"
        SocialVerb.WANTS -> "Wants to read"
        SocialVerb.ON_HOLD -> "On hold"
        SocialVerb.DROPPED -> "Dropped"
        SocialVerb.REVIEWED, SocialVerb.REVIEWED_SERIES -> "Reviewed"
    }

    /**
     * When it happened, short: "Just now", "40 min", "3 h", "Yesterday", "2 d", then "3 Dec"
     * this year or "3 Dec 2025" before.
     */
    fun whenLabel(at: String?, now: Instant, zone: TimeZone): String? {
        val instant = parseInstant(at) ?: return null
        val minutes = (now - instant).inWholeMinutes
        val today = now.toLocalDateTime(zone).date
        val day = instant.toLocalDateTime(zone).date
        val days = day.daysUntil(today)
        return when {
            minutes < 1 -> "Just now"
            minutes < 60 -> "$minutes min"
            days == 0 -> "${minutes / 60} h"
            days == 1 -> "Yesterday"
            days in 2..6 -> "$days d"
            else -> dayLabel(day, withYear = day.year != today.year)
        }
    }

    /** "3 Dec 2026" — the date a review screen shows. */
    fun dateLabel(at: String?, zone: TimeZone): String? =
        parseInstant(at)?.toLocalDateTime(zone)?.date?.let { dayLabel(it, withYear = true) }

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    private fun dayLabel(day: LocalDate, withYear: Boolean): String =
        "${day.day} ${MONTHS[day.month.ordinal]}" + if (withYear) " ${day.year}" else ""

    /** Hardcover writes "2026-12-03T10:00:00+00:00" or "2026-12-03"; Kavita's UTC times have no zone. */
    internal fun parseInstant(raw: String?): Instant? {
        if (raw.isNullOrBlank()) return null
        return runCatching { Instant.parse(raw) }.getOrNull()
            ?: runCatching { LocalDateTime.parse(raw.take(19)).toInstant(TimeZone.UTC) }.getOrNull()
            ?: runCatching { LocalDate.parse(raw.take(10)).let { LocalDateTime(it.year, it.month, it.day, 12, 0).toInstant(TimeZone.UTC) } }.getOrNull()
    }
}
