package net.dexxicon.reader.core.data.pairing

import net.dexxicon.reader.core.model.audiobookStartMs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.data.catalog.normalizeKeyPart
import net.dexxicon.reader.core.datastore.PairMatchBy
import net.dexxicon.reader.core.datastore.PairSwitch
import net.dexxicon.reader.core.datastore.PairingSettings
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.ContentFormat

/*
 * issue #617 — a book and its audiobook: how one is recognised as the other's, and how a place
 * in one becomes a place in the other. Pure, so it can be tested without a server.
 *
 * Places move by chapter (owner, 2026-12-08): the audiobook's chapter marks against the book's
 * chapter titles. A chapter is found by its title, else by its number ("Chapter 7", "VII",
 * "Seven"); when neither side names it, the share of the whole book read is used, and the
 * audiobook starts at the beginning of the chapter that falls in. Finer than a chapter would
 * need the text and the audio aligned, which is what a read-along is.
 */

/** Why a book and an audiobook were taken to be the same book. Never the title alone. */
/**
 * Why two titles were paired, best first. [SAME_BOOK]: one server book's text and its audiobook
 * ([AudiobookHalf]), paired whether or not automatic pairing is on.
 */
enum class PairMatch { SAME_BOOK, ISBN, TITLE_AND_AUTHOR }

/** The parts of a book that pairing compares. */
data class PairIdentity(val title: String, val author: String?, val isbn: String? = null)

/**
 * Whether [audio] is [book]'s audiobook, and why; null when it isn't. Same ISBN first; then,
 * unless [matchBy] is ISBN only, the same title and the same author. A book or an audiobook
 * without an author is never matched by title.
 */
fun pairMatch(book: PairIdentity, audio: PairIdentity, matchBy: PairMatchBy): PairMatch? {
    val isbns = isbnsOf(book.isbn)
    if (isbns.isNotEmpty() && isbns.any { it in isbnsOf(audio.isbn) }) return PairMatch.ISBN
    if (matchBy == PairMatchBy.ISBN_ONLY) return null
    val bookAuthor = authorKey(book.author) ?: return null
    val audioAuthor = authorKey(audio.author) ?: return null
    if (bookAuthor != audioAuthor) return null
    val bookTitle = titleKey(book.title, book.author)
    val audioTitle = titleKey(audio.title, audio.author)
    if (bookTitle.isEmpty() || audioTitle.isEmpty()) return null
    // "Frankenstein" is "Frankenstein; or, The Modern Prometheus", but two different subtitles
    // under one main title ("Star Wars: …") are two books.
    val same = bookTitle == audioTitle ||
        mainTitleKey(book.title, book.author) == audioTitle ||
        mainTitleKey(audio.title, audio.author) == bookTitle
    return if (same) PairMatch.TITLE_AND_AUTHOR else null
}

/** The title before its subtitle (":", ";", "(", "["), as [titleKey] compares it. */
internal fun mainTitleKey(title: String, author: String?): String {
    val cut = title.indexOfFirst { it in ":;([" }
    return titleKey(if (cut > 0) title.substring(0, cut) else title, author)
}

/** What to search the servers for to find a book's other half: its title without the subtitle. */
fun searchTitleOf(title: String): String {
    val cut = title.indexOfFirst { it in ":;([" }
    return (if (cut > 0) title.substring(0, cut) else title).substringBefore(" - ").trim()
}

/** A title as pairing compares it: no case or punctuation, no " - Author" tail, no "(Unabridged)". */
internal fun titleKey(title: String, author: String?): String {
    var key = normalizeKeyPart(title)
    val authorPart = normalizeKeyPart(author)
    if (authorPart.isNotEmpty() && key.endsWith(" $authorPart")) key = key.removeSuffix(" $authorPart").trim()
    for (tail in TITLE_TAILS) {
        if (key.endsWith(" $tail")) key = key.removeSuffix(" $tail").trim()
    }
    return key
}

private val TITLE_TAILS = listOf("unabridged", "abridged", "a novel", "audiobook")

/** The first author's names in any order ("Shelley, Mary" is "Mary Shelley"); null with none. */
internal fun authorKey(author: String?): String? {
    val first = author?.split(';', '&')?.firstOrNull()?.trim().orEmpty()
    // "Last, First" has one comma; "A, B, C" is a list, whose first name is the first author.
    val name = first.split(',').let { parts -> if (parts.size == 2) parts.joinToString(" ") else parts.first() }
    val words = normalizeKeyPart(name).split(' ').filter { it.isNotEmpty() }
    return words.sorted().joinToString(" ").takeIf { it.isNotEmpty() }
}

/** Every ISBN in [raw] (a field can hold an ISBN-13 and an ISBN-10), each as its ISBN-13. */
fun isbnsOf(raw: String?): Set<String> =
    raw.orEmpty().uppercase().split(',', ';', '/', ' ', '|')
        .mapNotNull { normalizeIsbn(it) }
        .toSet()

internal fun normalizeIsbn(raw: String): String? {
    val s = raw.filter { it.isDigit() || it == 'X' }
    return when {
        s.length == 13 && s.all(Char::isDigit) -> s
        s.length == 10 && s.take(9).all(Char::isDigit) -> isbn10To13(s)
        else -> null
    }
}

private fun isbn10To13(isbn10: String): String {
    val body = "978" + isbn10.take(9)
    val sum = body.mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) 1 else 3 }.sum()
    return body + ((10 - sum % 10) % 10)
}

/**
 * The index in [titles] of the chapter called [wanted]: the same title, else the same number
 * under the same kind of heading ("Chapter 7" and "CHAPTER VII. The storm"). Null when nothing,
 * or more than one, fits.
 */
fun chapterIndexMatching(titles: List<String>, wanted: String): Int? {
    val key = normalizeKeyPart(wanted)
    if (key.isEmpty()) return null
    titles.indexOfFirst { normalizeKeyPart(it) == key }.takeIf { it >= 0 }?.let { return it }
    val heading = chapterHeadingOf(wanted) ?: return null
    val hits = titles.indices.filter { chapterHeadingOf(titles[it]) == heading }
    return hits.singleOrNull()
}

/** A chapter's heading as (kind, number): "Chapter Seven" is ("chapter", 7), "12" is ("chapter", 12). */
internal fun chapterHeadingOf(title: String): Pair<String, Int>? {
    val words = normalizeKeyPart(title).split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return null
    var found: Pair<String, Int>? = null
    for (i in 0 until words.size - 1) {
        val kind = HEADINGS[words[i]] ?: continue
        numberOf(words[i + 1])?.let { found = kind to it }
    }
    if (found != null) return found
    // A bare number heads the title: "7", "07 The storm".
    return words.first().toIntOrNull()?.let { "chapter" to it }
}

private val HEADINGS = mapOf(
    "chapter" to "chapter", "ch" to "chapter", "chap" to "chapter",
    "letter" to "letter", "part" to "part", "book" to "book", "section" to "section",
)

private val NUMBER_WORDS = listOf(
    "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
    "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen",
    "nineteen", "twenty",
)

private fun numberOf(word: String): Int? =
    word.toIntOrNull()
        ?: NUMBER_WORDS.indexOf(word).takeIf { it > 0 }
        ?: romanOf(word)

private fun romanOf(word: String): Int? {
    if (word.isEmpty() || word.any { it !in "ivxlc" }) return null
    val values = word.map { mapOf('i' to 1, 'v' to 5, 'x' to 10, 'l' to 50, 'c' to 100).getValue(it) }
    var total = 0
    for (i in values.indices) {
        total += if (i + 1 < values.size && values[i] < values[i + 1]) -values[i] else values[i]
    }
    return total.takeIf { it > 0 }
}

/** Where a reader is in a book, as far as its audiobook needs to know. */
data class BookPlace(val chapterTitle: String?, val fraction: Double?) {
    val isStart: Boolean get() = chapterTitle == null && (fraction ?: 0.0) <= 0.0
}

/** A book's place from its saved position: the Readium locator's chapter title and whole-book share. */
fun bookPlaceOf(locatorJson: String?, percent: Double?): BookPlace {
    val parsed = locatorJson?.let { json -> runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() }
    val title = parsed?.get("title")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    val total = parsed?.get("locations")?.let { runCatching { it.jsonObject["totalProgression"]?.jsonPrimitive?.doubleOrNull }.getOrNull() }
    return BookPlace(title, (total ?: percent)?.coerceIn(0.0, 1.0))
}

/** A place in an audiobook: [positionMs], at the start of chapter [chapterIndex] when it has chapters. */
data class AudioPlace(val positionMs: Long, val chapterIndex: Int?)

/**
 * Where an audiobook with [chapters] (and [durationMs] in all) picks up a book read to [place]:
 * the start of the chapter with the same title or number, else of the chapter the same share of
 * the whole falls in. Null when nothing is known about where the book is.
 */
fun audioPlaceFor(place: BookPlace, chapters: List<Chapter>, durationMs: Long): AudioPlace? {
    if (place.isStart) return AudioPlace(0L, chapters.indices.firstOrNull())
    place.chapterTitle?.let { title ->
        chapterIndexMatching(chapters.map { it.title }, title)?.let { return AudioPlace(chapters[it].startMs, it) }
    }
    val fraction = place.fraction ?: return null
    if (durationMs <= 0L) return null
    val at = (fraction * durationMs).toLong()
    val index = chapterAt(chapters, at) ?: return AudioPlace(at, null)
    return AudioPlace(chapters[index].startMs, index)
}

/** The chapter [positionMs] is in; null for a book with no chapters. */
fun chapterAt(chapters: List<Chapter>, positionMs: Long): Int? =
    chapters.indices.lastOrNull { chapters[it].startMs <= positionMs } ?: chapters.indices.firstOrNull()

/**
 * Where a book picks up an audiobook listened to [positionMs]: the chapter of the same title
 * (the reader finds it in its contents), else the same share of the whole, from the start of
 * that chapter.
 */
fun bookPlaceFor(positionMs: Long, chapters: List<Chapter>, durationMs: Long): BookPlace {
    val index = chapterAt(chapters, positionMs)
    val startMs = index?.let { chapters[it].startMs } ?: positionMs
    val fraction = if (durationMs > 0L) (startMs.toDouble() / durationMs).coerceIn(0.0, 1.0) else null
    return BookPlace(index?.let { chapters[it].title }, fraction)
}

/** What moving to the other one of a pair does with its place. */
enum class SwitchOutcome {
    /** Take the place carried over from the one you were in. */
    CARRY,

    /** Keep the other one's own place. */
    OWN,

    /** Ask first: the other one is further on, and [PairSwitch.ASK] is set. */
    ASK,
}

/**
 * Where an audiobook was left, as switching weighs it: null when it wasn't started, or was played
 * to its end — it starts over then, so the place carried from the book is the one to use.
 */
fun listenedPlaceMs(positionMs: Long?, durationMs: Long): Long? =
    positionMs?.let { audiobookStartMs(it, durationMs) }?.takeIf { it > 0L }

/**
 * [carriedMs] is the chapter you're on in the one you're leaving, [ownMs] where the other one
 * stopped (null when it was never started), both on the audiobook's timeline; [ownChapterStartMs]
 * is the start of the chapter [ownMs] is in. Within one chapter the two agree and the other one
 * keeps its finer place. A carried place further on is taken by either answer; only an older one
 * is a question: the chapter you're on, or whichever is further on.
 */
fun switchOutcome(carriedMs: Long, ownMs: Long?, ownChapterStartMs: Long?, setting: PairSwitch): SwitchOutcome = when {
    ownMs == null || ownMs <= 0L -> if (carriedMs > 0L) SwitchOutcome.CARRY else SwitchOutcome.OWN
    carriedMs == (ownChapterStartMs ?: ownMs) || kotlin.math.abs(carriedMs - ownMs) < AGREE_MS -> SwitchOutcome.OWN
    carriedMs > ownMs -> SwitchOutcome.CARRY
    setting == PairSwitch.CURRENT -> SwitchOutcome.CARRY
    setting == PairSwitch.FURTHER -> SwitchOutcome.OWN
    else -> SwitchOutcome.ASK
}

/** Places this close (an audiobook with no chapters) are the same place. */
private const val AGREE_MS = 30_000L

/** issue #617 — the pairs among one Library list, by each entry's [AggregatedBook.key]. */
data class LibraryPairs(
    /** Books whose audiobook is in the list too: they wear the headphones badge. */
    val books: Set<String> = emptySet(),
    /** Those audiobooks, for leaving out when they're folded into their books. */
    val audiobooks: Set<String> = emptySet(),
)

/**
 * Pairs among [books] by title and author (a list has no ISBNs), and pairs made by hand
 * ([byHand], "serverId::bookId" of the book to the audiobook's, or [PairingSettings.UNPAIRED]).
 * [autoPair] off leaves only the pairs made by hand.
 */
fun libraryPairs(books: List<AggregatedBook>, byHand: Map<String, String>, autoPair: Boolean): LibraryPairs {
    val audiobooks = books.filter { it.format == ContentFormat.AUDIOBOOK && it.opensGroup == null }
    if (audiobooks.isEmpty()) return LibraryPairs()
    val audioByCopy = audiobooks.flatMap { audio -> audio.copies.map { "${it.serverId}::${it.bookId}" to audio } }.toMap()
    val pairedBooks = mutableSetOf<String>()
    val pairedAudio = mutableSetOf<String>()
    for (book in books) {
        if (book.format != ContentFormat.EPUB || book.opensGroup != null) continue
        val hand = book.copies.firstNotNullOfOrNull { byHand["${it.serverId}::${it.bookId}"] }
        // A server book's own audiobook ([AudiobookHalf]), listed beside it.
        val sameBook = book.copies.firstNotNullOfOrNull { audioByCopy[pairKeyOf(it.serverId, AudiobookHalf.idOf(it.bookId))] }
        val audio = when {
            hand == PairingSettings.UNPAIRED -> null
            hand != null -> audioByCopy[hand]
            sameBook != null -> sameBook
            !autoPair -> null
            else -> {
                val own = PairIdentity(book.title, book.authors.firstOrNull())
                audiobooks.firstOrNull { pairMatch(own, PairIdentity(it.title, it.authors.firstOrNull()), PairMatchBy.ISBN_THEN_TITLE) != null }
            }
        } ?: continue
        if (audio.key == book.key) continue
        pairedBooks += book.key
        pairedAudio += audio.key
    }
    return LibraryPairs(pairedBooks, pairedAudio)
}

/** Where an audiobook was left, from its saved `{"position":<ms>}` (else its percent); null when never started. */
fun audioPositionMsOf(locatorJson: String?, percent: Double?, durationMs: Long): Long? {
    val position = locatorJson?.let { json ->
        runCatching { Json.parseToJsonElement(json).jsonObject["position"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.toLong() }.getOrNull()
    }
    return position ?: percent?.takeIf { durationMs > 0L }?.let { (it * durationMs).toLong() }
}
