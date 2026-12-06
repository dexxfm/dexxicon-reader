package net.dexxicon.reader.shared.share

import kotlin.math.roundToInt

/**
 * issue #567 — what can be shared, and the picture card and post text for each kind of share.
 * Pure, so the wording is tested without a device; [ShareSheet] draws it.
 *
 * Never a link and never the server's address: the card is drawn from the book's own details and
 * the post is plain text with the user's hashtags.
 */
sealed interface ShareSubject {
    val tabs: List<ShareTab>

    /** A book from its details screen. [percent] is 0–100; [review] the user's own. */
    data class Book(
        val title: String,
        val authors: List<String> = emptyList(),
        val coverUrl: String? = null,
        val audiobook: Boolean = false,
        val percent: Int? = null,
        val finished: Boolean = false,
        val rating: Int? = null,
        val review: String? = null,
        val year: String? = null,
        val genre: String? = null,
        val description: String? = null,
        /** Calendar days from the first sitting to the last, where the server keeps sessions. */
        val readingDays: Int? = null,
        val readingSeconds: Long? = null,
    ) : ShareSubject {
        val hasRating: Boolean get() = rating != null || !review.isNullOrBlank()
        override val tabs: List<ShareTab>
            get() = listOfNotNull(ShareTab.STATUS, ShareTab.RATING.takeIf { hasRating }, ShareTab.BOOK)
    }

    /** A series screen: its books in series order, [read] of them finished. */
    data class Series(
        val name: String,
        val author: String? = null,
        val covers: List<String?> = emptyList(),
        val total: Int,
        val read: Int,
        val next: String? = null,
    ) : ShareSubject {
        override val tabs: List<ShareTab> get() = listOf(ShareTab.SERIES_PROGRESS, ShareTab.SERIES_DETAILS)
    }

    /** A collection: covers only, the owner decided (2026-12-06), no titles. */
    data class Collection(val name: String, val count: Int, val covers: List<String?> = emptyList()) : ShareSubject {
        override val tabs: List<ShareTab> get() = listOf(ShareTab.COLLECTION)
    }

    /** Stats › Me: this month so far, and last month when there's anything in it. */
    data class Months(val thisMonth: MonthFigures, val lastMonth: MonthFigures? = null) : ShareSubject {
        override val tabs: List<ShareTab>
            get() = listOfNotNull(ShareTab.THIS_MONTH, ShareTab.LAST_MONTH.takeIf { lastMonth != null })
    }
}

/** The sheet's tabs, with the owner's wording (2026-12-06). */
enum class ShareTab(val label: String) {
    STATUS("Reading Status"),
    RATING("Rating"),
    BOOK("Book Details"),
    SERIES_PROGRESS("My Progress"),
    SERIES_DETAILS("Series Details"),
    COLLECTION("Covers"),
    THIS_MONTH("This month"),
    LAST_MONTH("Last month"),
}

/** One month's reading. [books] read in it (any sitting), [finished] finished in it. */
data class MonthFigures(
    val year: Int,
    val month: Int,
    val books: Int,
    val seconds: Long,
    val finished: Int = 0,
    /** The current streak in days; only said for this month, and only from two days up. */
    val streak: Int? = null,
    val covers: List<String?> = emptyList(),
    /** True for the month still going ("December so far"). */
    val soFar: Boolean = false,
)

/**
 * The picture card. [covers] holds one cover (a book) or up to four (a collage); empty draws none.
 * [progress] is 0–1 with [progressLabel] beside the bar.
 */
data class ShareCard(
    val eyebrow: String,
    val title: String,
    val sub: String? = null,
    val covers: List<String?> = emptyList(),
    val progress: Float? = null,
    val progressLabel: String? = null,
    val stars: Int? = null,
    val quote: String? = null,
    /** "1819 · Historical fiction". */
    val facts: String? = null,
    val about: String? = null,
    val note: String? = null,
    /** What a screen reader says for the picture. */
    val description: String,
) {
    val collage: Boolean get() = covers.size > 1
}

/** A tab's card and post text (without hashtags), and its switch's label when it has one. */
data class ShareDraft(val card: ShareCard, val text: String, val toggle: String? = null)

const val SHARE_CREDIT = "From Dexxicon Reader"

/** How long a review may run in a post before it's cut (X allows 280 in all). */
internal const val QUOTE_LIMIT = 180

private const val ABOUT_LIMIT = 150

private val MONTH_NAMES = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

fun monthFullName(month: Int): String = MONTH_NAMES.getOrElse(month - 1) { "" }

/** The draft for [tab]; [toggleOn] is its switch (on by default). */
fun ShareSubject.draft(tab: ShareTab, toggleOn: Boolean = true): ShareDraft = when (this) {
    is ShareSubject.Book -> when (tab) {
        ShareTab.RATING -> ratingDraft(toggleOn)
        ShareTab.BOOK -> bookDraft(toggleOn)
        else -> statusDraft(toggleOn)
    }
    is ShareSubject.Series -> if (tab == ShareTab.SERIES_DETAILS) seriesDetailsDraft() else seriesProgressDraft(toggleOn)
    is ShareSubject.Collection -> collectionDraft()
    is ShareSubject.Months -> monthDraft(if (tab == ShareTab.LAST_MONTH) lastMonth ?: thisMonth else thisMonth, toggleOn)
}

// ---- Books ------------------------------------------------------------------------------------

private fun ShareSubject.Book.byLine(): String =
    authors.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { " by " + joinNames(it) } ?: ""

private fun ShareSubject.Book.authorLine(): String? = authors.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let(::joinNames)

private fun ShareSubject.Book.single(): List<String?> = listOf(coverUrl)

private fun ShareSubject.Book.statusDraft(on: Boolean): ShareDraft {
    val book = "$title${byLine()}"
    val who = authorLine()
    val pct = percent?.coerceIn(0, 100)
    return when {
        finished -> {
            val time = readingSeconds?.takeIf { it > 0 }?.let(::spokenReadingTime)
            val days = readingDays?.takeIf { it > 0 }?.let { if (it == 1) "1 day" else "$it days" }
            val spent = listOfNotNull(days, time?.let { "$it of reading" }).joinToString(", ")
            val showTime = on && time != null
            ShareDraft(
                card = ShareCard(
                    eyebrow = "FINISHED",
                    title = title,
                    sub = who,
                    covers = single(),
                    stars = rating,
                    note = if (showTime) listOfNotNull(days, "$time of reading").joinToString(" · ") else null,
                    description = "Finished $book" + (if (showTime && days != null) " in $days" else ""),
                ),
                text = if (showTime) "Finished $book: $spent." else "Finished $book.",
                toggle = "Show my reading time".takeIf { time != null },
            )
        }
        pct != null && pct > 0 -> {
            val listening = audiobook
            ShareDraft(
                card = ShareCard(
                    eyebrow = if (listening) "LISTENING" else "READING",
                    title = title,
                    sub = who,
                    covers = single(),
                    progress = if (on) pct / 100f else null,
                    progressLabel = if (on) "$pct%" else null,
                    description = (if (listening) "Listening to " else "Reading ") + book + (if (on) ", $pct percent" else ""),
                ),
                text = when {
                    on && listening -> "I’m $pct% of the way through the audiobook of $book."
                    on -> "I’m $pct% of the way through $book."
                    listening -> "I’m listening to $book."
                    else -> "I’m reading $book."
                },
                toggle = "Show how far I am ($pct%)",
            )
        }
        // Sittings on the server but no position: reading, without a figure.
        (readingSeconds ?: 0) > 0 -> ShareDraft(
            card = ShareCard(
                eyebrow = if (audiobook) "LISTENING" else "READING",
                title = title,
                sub = who,
                covers = single(),
                description = (if (audiobook) "Listening to " else "Reading ") + book,
            ),
            text = if (audiobook) "I’m listening to $book." else "I’m reading $book.",
        )
        else -> ShareDraft(
            card = ShareCard(eyebrow = "UP NEXT", title = title, sub = who, covers = single(), description = "Up next: $book"),
            text = "Up next for me: $book.",
        )
    }
}

private fun ShareSubject.Book.ratingDraft(on: Boolean): ShareDraft {
    val book = "$title${byLine()}"
    val review = review?.trim()?.takeIf { it.isNotEmpty() }
    val stars = rating?.coerceIn(1, 5)
    // Without stars the review is the whole share, so there's nothing to switch off.
    val withReview = review != null && (on || stars == null)
    val quoted = review?.let { "“${clip(oneLine(it), QUOTE_LIMIT)}”" }
    val text = when {
        stars != null && withReview -> "I gave $book ${starWords(stars)}. $quoted"
        stars != null -> "I gave $book ${starWords(stars)}."
        else -> "My review of $book: $quoted"
    }
    return ShareDraft(
        card = ShareCard(
            eyebrow = if (stars != null) "MY RATING" else "MY REVIEW",
            title = title,
            sub = authorLine(),
            covers = single(),
            stars = stars,
            quote = if (withReview) oneLine(review) else null,
            description = "$book" + (stars?.let { ", rated $it of 5" } ?: ", my review"),
        ),
        text = text,
        toggle = "Add my review".takeIf { review != null && stars != null },
    )
}

private fun ShareSubject.Book.bookDraft(on: Boolean): ShareDraft {
    val book = "$title${byLine()}"
    val about = description?.let(::aboutLine)
    val showAbout = on && about != null
    val dated = year?.let { "$book ($it)" } ?: book
    return ShareDraft(
        card = ShareCard(
            eyebrow = "BOOK",
            title = title,
            sub = authorLine(),
            covers = single(),
            facts = listOfNotNull(year, genre).joinToString(" · ").ifEmpty { null },
            about = if (showAbout) about else null,
            description = dated,
        ),
        text = if (showAbout) "$dated: $about" else "$dated.",
        toggle = "Add what it’s about".takeIf { about != null },
    )
}

// ---- Series and collections ---------------------------------------------------------------------

private fun ShareSubject.Series.seriesProgressDraft(on: Boolean): ShareDraft {
    val total = total.coerceAtLeast(read)
    val all = total > 0 && read >= total
    val showNext = on && next != null && !all
    val counted = if (all) "all $total read" else "$read of $total read"
    return ShareDraft(
        card = ShareCard(
            eyebrow = "SERIES PROGRESS",
            title = name,
            sub = author,
            covers = covers.take(4),
            progress = if (total > 0) read.toFloat() / total else 0f,
            progressLabel = "$read of $total",
            note = if (showNext) "Next up: $next" else null,
            description = "$name, $read of $total read",
        ),
        text = "$name: $counted." + (if (showNext) " Next up: $next." else ""),
        toggle = next?.takeIf { !all }?.let { "Show the next book ($it)" },
    )
}

private fun ShareSubject.Series.seriesDetailsDraft(): ShareDraft {
    val count = books(total)
    return ShareDraft(
        card = ShareCard(
            eyebrow = "SERIES",
            title = name,
            sub = author,
            covers = covers.take(4),
            facts = count,
            description = "$name, $count",
        ),
        text = "$name${author?.let { " by $it" } ?: ""}: $count.",
    )
}

private fun ShareSubject.Collection.collectionDraft(): ShareDraft {
    val count = books(count)
    return ShareDraft(
        card = ShareCard(
            eyebrow = "MY COLLECTION",
            title = name,
            sub = count,
            covers = covers.take(4),
            description = "$name, $count",
        ),
        text = "My collection “$name”: $count.",
    )
}

// ---- Months -----------------------------------------------------------------------------------

private fun monthDraft(m: MonthFigures, covers: Boolean): ShareDraft {
    val name = monthFullName(m.month)
    val streak = m.streak?.takeIf { m.soFar && it >= 2 }
    val parts = listOfNotNull(
        m.books.takeIf { it > 0 }?.let(::books),
        m.seconds.takeIf { it >= 60 }?.let { spokenHours(it) + " of reading" },
    )
    val head = if (m.soFar) "$name so far" else name
    val text = when {
        // Finished on a server that keeps no sittings: the count is all there is.
        parts.isEmpty() && m.finished > 0 -> "$head: ${books(m.finished)} finished."
        parts.isEmpty() -> if (m.soFar) "Nothing read yet in $name." else "Nothing read in $name."
        streak != null -> "$head: ${parts.joinToString(" and ")}, on a $streak-day streak."
        else -> "$head: ${parts.joinToString(" and ")}."
    }
    val finishedOnly = m.books == 0 && m.finished > 0
    val note = listOfNotNull(
        streak?.let { "$it-day streak" },
        m.finished.takeIf { it > 0 && !finishedOnly }?.let { "$it finished" },
    ).joinToString(" · ").ifEmpty { null }
    return ShareDraft(
        card = ShareCard(
            eyebrow = "${name.uppercase()} ${m.year}",
            title = if (finishedOnly) books(m.finished) + " finished" else books(m.books),
            sub = m.seconds.takeIf { it >= 60 }?.let { shortHours(it) + " of reading" },
            covers = if (covers) m.covers.take(4) else emptyList(),
            note = note,
            description = "$name ${m.year}, " + (if (finishedOnly) books(m.finished) + " finished" else books(m.books)) + (m.seconds.takeIf { it >= 60 }?.let { ", " + spokenHours(it) + " of reading" } ?: ""),
        ),
        text = text,
        toggle = "Show the covers".takeIf { m.covers.isNotEmpty() },
    )
}

// ---- Wording helpers ----------------------------------------------------------------------------

internal fun books(n: Int): String = if (n == 1) "1 book" else "$n books"

private fun starWords(n: Int): String = "$n out of 5 stars"

/** "Walter Scott", "A and B", "A, B and C". */
internal fun joinNames(names: List<String>): String = when (names.size) {
    0 -> ""
    1 -> names[0]
    else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
}

/** "6 h 40 m", "45 min" — the card's and the post's reading time. */
internal fun spokenReadingTime(seconds: Long): String {
    val minutes = (seconds / 60).toInt()
    if (minutes < 60) return "$minutes min"
    val m = minutes % 60
    return if (m == 0) "${minutes / 60} h" else "${minutes / 60} h $m m"
}

/** "41 hours", "1 hour", "40 minutes" for a month's reading. */
internal fun spokenHours(seconds: Long): String {
    val minutes = (seconds / 60).toInt()
    if (minutes < 60) return if (minutes == 1) "1 minute" else "$minutes minutes"
    val hours = (minutes / 60.0).roundToInt()
    return if (hours == 1) "1 hour" else "$hours hours"
}

/** "41 h" on the card. */
private fun shortHours(seconds: Long): String {
    val minutes = (seconds / 60).toInt()
    return if (minutes < 60) "$minutes min" else "${(minutes / 60.0).roundToInt()} h"
}

private fun oneLine(text: String): String = text.replace(Regex("\\s+"), " ").trim()

/** [text] cut at a word to at most [limit] characters, with an ellipsis when cut. */
internal fun clip(text: String, limit: Int): String {
    if (text.length <= limit) return text
    val cut = text.substring(0, limit - 1)
    val space = cut.lastIndexOf(' ')
    return (if (space > limit / 2) cut.substring(0, space) else cut).trimEnd(',', ';', ':', ' ', '.') + "…"
}

/** The description's first sentence, without markup, short enough for a post. */
internal fun aboutLine(description: String): String? {
    val plain = oneLine(description.replace(Regex("<[^>]*>"), " ").replace("&nbsp;", " ").replace("&amp;", "&"))
    if (plain.isEmpty()) return null
    // The first sentence end that isn't too soon to be an abbreviation ("Dr. ", "St. ").
    val end = Regex("[.!?](\\s|$)").findAll(plain).map { it.range.first }.firstOrNull { it >= 20 }
    val sentence = if (end != null) plain.substring(0, end + 1) else plain
    return clip(sentence, ABOUT_LIMIT).let { if (it.last() in ".!?…") it else "$it." }
}

// ---- Hashtags ---------------------------------------------------------------------------------

/**
 * The hashtags as Settings keeps them: split on spaces and commas, a # added where it was left
 * off, repeats dropped (ignoring case). Empty input stays empty: no hashtags.
 */
fun normalizeHashtags(raw: String): String =
    raw.split(Regex("[\\s,]+"))
        .map { it.trim().trimStart('#') }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .joinToString(" ") { "#$it" }

/** The post as it goes: [text], then the hashtags. */
fun postText(text: String, hashtags: String): String {
    val tags = normalizeHashtags(hashtags)
    val body = text.trimEnd()
    return when {
        tags.isEmpty() -> body
        body.isEmpty() -> tags
        else -> "$body $tags"
    }
}

/** [text] for a web compose link's query (RFC 3986 unreserved characters kept as they are). */
fun encodeForUrl(text: String): String = buildString {
    text.encodeToByteArray().forEach { byte ->
        val c = byte.toInt() and 0xFF
        val ch = c.toChar()
        if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~') {
            append(ch)
        } else {
            append('%')
            append("0123456789ABCDEF"[c shr 4])
            append("0123456789ABCDEF"[c and 0x0F])
        }
    }
}

/** A file name for the picture: "ivanhoe-reading-status". */
fun pictureName(title: String, tab: ShareTab): String =
    (title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "share" }) +
        "-" + tab.name.lowercase().replace('_', '-')
