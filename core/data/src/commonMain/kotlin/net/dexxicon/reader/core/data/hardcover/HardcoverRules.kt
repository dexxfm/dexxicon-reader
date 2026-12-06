package net.dexxicon.reader.core.data.hardcover

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.datetime.LocalDate
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverGoal
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverSearchHit

/**
 * issue #568 — the pure rules behind Hardcover sync: status ids, how stars compare, ISBNs,
 * how a search result is judged to be the same book, and a goal's pace. Kept apart from the
 * network code so they're tested on their own.
 */
object HardcoverRules {

    const val WANT_TO_READ = 1
    const val READING = 2
    const val READ = 3
    const val PAUSED = 4
    const val DID_NOT_FINISH = 5

    /** The app's status as a Hardcover status id; null for Unread, which isn't sent. */
    fun statusId(status: ReadingStatus?): Int? = when (status) {
        ReadingStatus.WANT_TO_READ -> WANT_TO_READ
        ReadingStatus.READING, ReadingStatus.REREADING -> READING
        ReadingStatus.READ -> READ
        ReadingStatus.ON_HOLD -> PAUSED
        ReadingStatus.ABANDONED -> DID_NOT_FINISH
        ReadingStatus.UNREAD, null -> null
    }

    fun statusLabel(statusId: Int?): String? = when (statusId) {
        WANT_TO_READ -> "Want to read"
        READING -> "Currently reading"
        READ -> "Read"
        PAUSED -> "Paused"
        DID_NOT_FINISH -> "Did not finish"
        else -> null
    }

    /**
     * Whether Hardcover's [hardcover] rating already says what the server's whole-star
     * [server] rating says. A server that only keeps whole stars can't hold a half, so 4.5 on
     * Hardcover agrees with a 4 or a 5 on the server and is left alone (owner, 2026-12-06:
     * the server keeps its whole stars, Hardcover keeps the half).
     */
    fun ratingAgrees(server: Int?, hardcover: Double?): Boolean = when {
        server == null || server <= 0 -> hardcover == null || hardcover <= 0.0
        hardcover == null -> false
        else -> abs(hardcover - server) < 0.75
    }

    /** Digits (and a final X) of every ISBN in [raw], each as given and as its other form. */
    fun isbns(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val found = Regex("[0-9Xx][0-9Xx\\- ]{8,20}[0-9Xx]").findAll(raw)
            .map { it.value.filter { c -> c.isDigit() || c == 'X' || c == 'x' }.uppercase() }
            .filter { it.length == 10 || it.length == 13 }
            .toList()
        return found.flatMap { isbn ->
            listOfNotNull(isbn, if (isbn.length == 10) isbn10To13(isbn) else isbn13To10(isbn))
        }.distinct()
    }

    fun isbn10To13(isbn10: String): String? {
        if (isbn10.length != 10 || !isbn10.substring(0, 9).all(Char::isDigit)) return null
        val core = "978" + isbn10.substring(0, 9)
        val sum = core.mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) 1 else 3 }.sum()
        return core + ((10 - sum % 10) % 10)
    }

    fun isbn13To10(isbn13: String): String? {
        if (isbn13.length != 13 || !isbn13.startsWith("978") || !isbn13.all(Char::isDigit)) return null
        val core = isbn13.substring(3, 12)
        val sum = core.mapIndexed { i, c -> (c - '0') * (10 - i) }.sum()
        val check = (11 - sum % 11) % 11
        return core + if (check == 10) "X" else check.toString()
    }

    /** A title reduced for comparing: lower case, no subtitle, no punctuation, no leading article. */
    fun normalizeTitle(title: String): String {
        val main = title.substringBefore(':').substringBefore(" (").substringBefore(" - ")
        return main.lowercase()
            .replace('&', ' ')
            .filter { it.isLetterOrDigit() || it.isWhitespace() }
            .split(Regex("\\s+")).filter { it.isNotBlank() }
            .let { words -> if (words.size > 1 && words.first() in ARTICLES) words.drop(1) else words }
            .joinToString(" ")
    }

    /** Lower-case surnames: the last word of each name ("Sir Walter Scott" → "scott"). */
    fun surnames(authors: List<String>): Set<String> = authors.flatMap { name ->
        // "Scott, Walter" puts the surname first.
        val surname = if (',' in name) name.substringBefore(',') else name.trim().substringAfterLast(' ')
        listOf(surname.lowercase().filter { it.isLetter() })
    }.filter { it.length > 1 }.toSet()

    /**
     * The search result that is this book: the same title (ignoring subtitles and articles)
     * and, when the server knows the authors, a shared surname. Among those, the one most
     * Hardcover readers have, which is nearly always the main entry rather than a stray
     * duplicate. Null when nothing is a safe match — a wrong book on someone's shelves is
     * worse than one that doesn't sync.
     */
    fun bestHit(title: String, authors: List<String>, hits: List<HardcoverSearchHit>): HardcoverSearchHit? {
        val wanted = normalizeTitle(title)
        if (wanted.isBlank()) return null
        val names = surnames(authors)
        return hits.filter { hit ->
            normalizeTitle(hit.title) == wanted &&
                (names.isEmpty() || surnames(hit.authors).any { it in names })
        }.maxByOrNull { it.usersCount }
    }

    /** What to search Hardcover for: the title without its subtitle, and the first author. */
    fun searchText(title: String, authors: List<String>): String =
        listOfNotNull(title.substringBefore(':').trim(), authors.firstOrNull()?.trim()).joinToString(" ")

    /** [percent] (0–1) of a book as Hardcover's page count, or null without one. */
    fun pagesAt(percent: Double, pages: Int?): Int? =
        pages?.takeIf { it > 0 }?.let { (percent.coerceIn(0.0, 1.0) * it).roundToInt().coerceIn(0, it) }

    /** [percent] (0–1) of an audiobook as seconds, or null without its length. */
    fun secondsAt(percent: Double, seconds: Int?): Int? =
        seconds?.takeIf { it > 0 }?.let { (percent.coerceIn(0.0, 1.0) * it).roundToInt().coerceIn(0, it) }

    /** A goal as the Stats card shows it. */
    fun goalView(goal: HardcoverGoal, today: LocalDate): HardcoverGoalView? {
        val start = goal.startDate?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: return null
        val end = goal.endDate?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: return null
        if (today < start || today > end || goal.goal <= 0) return null
        val done = goal.progress.toInt()
        val totalDays = (end.toEpochDays() - start.toEpochDays()).toLong().coerceAtLeast(1L)
        val elapsed = (today.toEpochDays() - start.toEpochDays() + 1).toLong().coerceIn(0L, totalDays)
        val expected = goal.goal * elapsed.toDouble() / totalDays
        val ahead = when {
            done >= goal.goal -> 0
            else -> (done - expected).toInt()
        }
        val unit = if (goal.metric == "page") "pages" else "books"
        return HardcoverGoalView(
            id = goal.id,
            name = goal.description?.takeIf { it.isNotBlank() } ?: "Reading goal",
            condition = conditionLabel(goal.readingFormatId, start, end),
            done = done,
            goal = goal.goal,
            unit = unit,
            fraction = (done.toFloat() / goal.goal).coerceIn(0f, 1f),
            reached = done >= goal.goal,
            ahead = ahead,
            daysLeft = (end.toEpochDays() - today.toEpochDays()).toInt(),
        )
    }

    private fun conditionLabel(formatId: Int?, start: LocalDate, end: LocalDate): String {
        val format = when (formatId) {
            1 -> "Read only"
            2 -> "Listened only"
            3 -> "Read and listened"
            4 -> "Ebooks only"
            else -> "Every format"
        }
        return "$format · ${shortDate(start)} to ${shortDate(end)}"
    }

    private fun shortDate(date: LocalDate): String =
        "${date.day} ${MONTHS[date.month.ordinal]}"

    private val ARTICLES = setOf("the", "a", "an")
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
}

/** One goal on Stats › Me. [ahead] is books ahead of schedule (negative: behind). */
data class HardcoverGoalView(
    val id: Int,
    val name: String,
    val condition: String,
    val done: Int,
    val goal: Int,
    val unit: String,
    val fraction: Float,
    val reached: Boolean,
    val ahead: Int,
    val daysLeft: Int,
) {
    val pace: String
        get() = when {
            reached -> "Goal reached"
            ahead > 0 -> "$ahead ${if (ahead == 1) unit.removeSuffix("s") else unit} ahead of schedule"
            ahead < 0 -> "${-ahead} ${if (ahead == -1) unit.removeSuffix("s") else unit} behind schedule"
            else -> "On schedule"
        }

    val left: String
        get() = when (daysLeft) {
            0 -> "Last day"
            1 -> "1 day left"
            else -> "$daysLeft days left"
        }
}
