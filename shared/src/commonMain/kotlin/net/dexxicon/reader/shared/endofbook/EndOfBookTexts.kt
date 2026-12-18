package net.dexxicon.reader.shared.endofbook

import net.dexxicon.reader.core.data.EndReviewKind
import net.dexxicon.reader.core.data.sites.ReadingSite
import net.dexxicon.reader.core.data.whatsnext.NextBook
import kotlin.math.floor

// issue #583 — the words of the end-of-book screens, kept apart so they can be tested.

/** The small line above the cover: "YOU FINISHED", "YOU FINISHED LISTENING", "ISSUE 12". */
fun endKicker(audiobook: Boolean, kind: EndReviewKind, seriesIndex: Double?): String = when {
    audiobook -> "YOU FINISHED LISTENING"
    kind == EndReviewKind.SERIES && seriesIndex != null -> "YOU FINISHED ISSUE ${number(seriesIndex)}"
    else -> "YOU FINISHED"
}

/** "Marked as Finished on BookOrbit" or, after Undo, what it went back to. */
fun readLine(serverName: String, undone: Boolean): String =
    if (undone) "Put back as it was on $serverName" else "Marked as Finished on $serverName"

/**
 * issues #585, #587 — where the stars go: "on Kavita", "on Kavita and Metron",
 * "on Kavita · 8/10 on MyAnimeList".
 */
fun ratingWhere(serverName: String, malScore: Int?, toMetron: Boolean): String {
    val here = if (toMetron) "on $serverName and Metron" else "on $serverName"
    return if (malScore != null) "$here · $malScore/10 on MyAnimeList" else here
}

/** Under a site's Update card when you wrote a review: the site can't take it. */
fun siteReviewNote(site: ReadingSite, serverName: String): String = when (site) {
    ReadingSite.MYANIMELIST -> "Apps can't post MyAnimeList reviews. Your text stays on $serverName."
    ReadingSite.ANILIST -> "AniList reviews are written on anilist.co. Your text stays on $serverName."
    else -> "${site.label} has no reviews. Your text stays on $serverName."
}

/** The rating's heading and where it's kept. */
fun ratingLabel(kind: EndReviewKind): String = if (kind == EndReviewKind.SERIES) "RATE THE SERIES" else "YOUR RATING"

/** The review's heading, and who sees it. */
fun reviewLabel(kind: EndReviewKind): String = when (kind) {
    EndReviewKind.SERIES -> "YOUR SERIES REVIEW"
    EndReviewKind.STARS -> "REVIEW ON HARDCOVER"
    else -> "YOUR REVIEW"
}

fun reviewWhere(kind: EndReviewKind, serverName: String): String = when (kind) {
    EndReviewKind.SERIES -> "readers on this $serverName see it"
    EndReviewKind.STARS -> "public"
    else -> "on $serverName, only you see it"
}

/** The note under the review's heading, when there is one. */
fun reviewNote(kind: EndReviewKind, serverName: String, reviewedBefore: Boolean): String? = when {
    kind == EndReviewKind.SERIES && reviewedBefore -> "You've reviewed this series before. Change it if you've changed your mind."
    kind == EndReviewKind.STARS -> "$serverName keeps your stars but not reviews. This part shows because Hardcover is connected and found the book."
    else -> null
}

/** "Book 2", "Book 2.5". */
fun positionLabel(position: Double?): String? = position?.let { "Book ${number(it)}" }

/** A series row's second line: "Book 2 · on Stump", "Book 3 · on Hardcover". */
fun nextBookLine(book: NextBook): String {
    // issue #608 — a row past your servers says where it is: "Not on your servers · still coming out, says AniList".
    if (book.library == null && book.hardcoverId == null) book.note?.let { return it }
    val where = book.library?.let { "on ${it.serverName ?: "your server"}" } ?: "on Hardcover"
    return listOfNotNull(positionLabel(book.position), book.hardcoverShelf?.let { "$it on Hardcover" } ?: where).joinToString(" · ")
}

/** What's next's line at the top when the review page was skipped. */
fun finishedBanner(title: String, serverName: String, marked: Boolean, undone: Boolean): String? = when {
    undone -> "$title is put back as it was on $serverName."
    marked -> "$title is marked as Finished on $serverName."
    else -> null
}

private fun number(value: Double): String =
    if (value == floor(value)) value.toLong().toString() else value.toString()
