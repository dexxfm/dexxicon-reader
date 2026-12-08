package net.dexxicon.reader.core.data.sites

import kotlin.math.roundToInt
import net.dexxicon.reader.core.data.hardcover.HardcoverRules
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.comicvine.CvVolume
import net.dexxicon.reader.core.serverapi.mal.MalManga
import net.dexxicon.reader.core.serverapi.mal.MalStatus
import net.dexxicon.reader.core.serverapi.metron.MtIssueSummary

/**
 * issues #585, #586, #587 — the pure rules behind the reading sites: which books each site
 * gets, how a volume, chapter or issue number is read off a server book, how a search result
 * is judged to be the same series, and how stars become a MyAnimeList score. Kept apart from
 * the network code so they're tested on their own.
 */
/** [serverId]'s copy of this merged card as a [BookSummary], or null for a group card or none there. */
fun AggregatedBook.summaryOn(serverId: String): BookSummary? {
    if (opensGroup != null) return null
    val copy = copies.firstOrNull { it.serverId == serverId } ?: return null
    return BookSummary(
        id = copy.bookId, serverId = serverId, title = title, authors = authors, series = series,
        seriesIndex = seriesIndex, coverUrl = coverUrl, format = format,
    )
}

object SiteRules {

    /** Servers that hold comics and manga, whose books MyAnimeList is asked about. */
    private val COMIC_SERVERS = setOf(ServerType.KAVITA, ServerType.KOMGA, ServerType.CODEX, ServerType.STUMP)

    /**
     * Whether MyAnimeList is asked about [book]: manga are comics anywhere, and light novels sit
     * on the comic servers next to them. Plain novels elsewhere aren't searched for, which keeps
     * Not found on MyAnimeList to books that could be manga.
     */
    fun isMangaCandidate(serverType: ServerType?, book: BookSummary): Boolean =
        book.opensGroup == null && book.format != ContentFormat.AUDIOBOOK &&
            (book.format == ContentFormat.COMIC || serverType in COMIC_SERVERS)

    /** Whether Metron and Comic Vine are asked about [book]: comics, one issue each. */
    fun isComicCandidate(book: BookSummary): Boolean =
        book.opensGroup == null && book.format == ContentFormat.COMIC

    // ---- numbers off a server book

    private val VOLUME = Regex("""(?i)\b(?:vol(?:ume)?\.?|v)\s*0*(\d{1,4})\b""")
    private val CHAPTER = Regex("""(?i)\b(?:ch(?:apter)?\.?|c)\s*0*(\d{1,5})(?:\.\d+)?\b""")
    private val ISSUE = Regex("""#\s*([0-9]+(?:\.[0-9]+)?[a-zA-Z]?|½)""")
    private val TRAILING = Regex("""(?i)[\s,:\-–]*(?:\(\d{4}\)\s*)?(?:#\s*\S+|\b(?:vol(?:ume)?\.?|v|ch(?:apter)?\.?|c)\s*\d+(?:\.\d+)?)\b.*$""")
    private val YEAR = Regex("""\b(19[3-9]\d|20[0-9]\d)\b""")

    /** The volume [title] names ("Vol. 6", "Volume 06", "v06"), else the series index. */
    fun volumeOf(title: String, seriesIndex: Double?): Int? =
        VOLUME.find(title)?.groupValues?.get(1)?.toIntOrNull()
            ?: seriesIndex?.takeIf { it >= 1 && CHAPTER.find(title) == null }?.roundToInt()

    /** The chapter [title] names ("Ch. 48", "Chapter 48", "c048"), if any. */
    fun chapterOf(title: String): Int? = CHAPTER.find(title)?.groupValues?.get(1)?.toIntOrNull()

    /** The issue number [title] names ("#7", "# 7.1"), else the series index as a number. */
    fun issueNumberOf(title: String, seriesIndex: Double?): String? =
        ISSUE.find(title)?.groupValues?.get(1)
            ?: seriesIndex?.takeIf { it >= 0 }?.let { if (it == it.roundToInt().toDouble()) it.roundToInt().toString() else it.toString() }

    /** The series [book] belongs to: its series, else its title without "Vol. 6" or "#7". */
    fun seriesName(book: BookSummary): String =
        book.series?.takeIf { it.isNotBlank() }?.let(::stripYear)
            ?: stripYear(book.title.replace(TRAILING, "").trim().ifBlank { book.title })

    /** A four-digit year in [text] ("Harbor Knights (2024)"). */
    fun yearOf(text: String?): Int? = text?.let { YEAR.find(it)?.value?.toIntOrNull() }

    private fun stripYear(name: String) = name.replace(Regex("""\s*\(\d{4}\)\s*$"""), "").trim()

    /** "007", "7" and "7.0" are one issue number. */
    fun sameNumber(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        fun norm(s: String) = s.trim().trimStart('0').removeSuffix(".0").lowercase().ifBlank { "0" }
        return norm(a) == norm(b)
    }

    // ---- matching

    /**
     * The MyAnimeList entry that is [series]: the same title (or English title or synonym),
     * ignoring punctuation and articles, and a shared author surname when both sides know the
     * authors. Among several, the one most readers have. Null when nothing is safe — a wrong
     * series on someone's list is worse than one that doesn't sync.
     */
    fun bestManga(series: String, authors: List<String>, hits: List<MalManga>): MalManga? {
        val wanted = HardcoverRules.normalizeTitle(series)
        if (wanted.isBlank()) return null
        val names = HardcoverRules.surnames(authors)
        return hits.filter { hit ->
            val titles = listOfNotNull(hit.title, hit.englishTitle) + hit.synonyms
            titles.any { HardcoverRules.normalizeTitle(it) == wanted } &&
                (names.isEmpty() || hit.authors.isEmpty() || HardcoverRules.surnames(hit.authors).any { it in names })
        }.maxByOrNull { it.members ?: 0 }
    }

    /**
     * The Comic Vine volume (a run of a series) that is [series]: the same name, and the same
     * start year when the server knows one. Without a year, only a name nobody else has is safe;
     * otherwise the run with the most issues.
     */
    fun bestVolume(series: String, year: Int?, volumes: List<CvVolume>): CvVolume? {
        val wanted = HardcoverRules.normalizeTitle(series)
        if (wanted.isBlank()) return null
        val named = volumes.filter { HardcoverRules.normalizeTitle(it.name) == wanted }
        if (year != null) named.filter { it.startYear == year }.maxByOrNull { it.issueCount ?: 0 }?.let { return it }
        return named.singleOrNull() ?: if (year == null) named.maxByOrNull { it.issueCount ?: 0 } else null
    }

    /** The Metron issue that is issue [number] of [series], from [year]'s run when known. */
    fun bestIssue(series: String, number: String?, year: Int?, hits: List<MtIssueSummary>): MtIssueSummary? {
        val wanted = HardcoverRules.normalizeTitle(series)
        if (wanted.isBlank()) return null
        val same = hits.filter { hit ->
            val name = hit.series?.name ?: return@filter false
            HardcoverRules.normalizeTitle(name) == wanted && (number == null || sameNumber(hit.number, number))
        }
        if (year != null) same.firstOrNull { it.series?.yearBegan == year }?.let { return it }
        return same.singleOrNull() ?: if (year == null) same.firstOrNull() else null
    }

    // ---- MyAnimeList scores and statuses

    /** Stars as MyAnimeList's 1–10: 4½ stars is 9. Null for no stars. */
    fun malScore(stars: Double?): Int? = stars?.takeIf { it > 0 }?.let { (it * 2).roundToInt().coerceIn(1, 10) }

    /** A MyAnimeList score as whole stars (9 → 5, 8 → 4); null for no score. */
    fun starsOf(score: Int): Int? = score.takeIf { it > 0 }?.let { ((it + 1) / 2).coerceIn(1, 5) }

    /** A MyAnimeList status as the app says it. */
    fun malStatusLabel(status: MalStatus?): String? = when (status) {
        MalStatus.READING -> "Reading"
        MalStatus.COMPLETED -> "Completed"
        MalStatus.ON_HOLD -> "On hold"
        MalStatus.DROPPED -> "Dropped"
        MalStatus.PLAN_TO_READ -> "Plan to read"
        null -> null
    }

    /** Metron keeps whole stars; a half rounds up (3½ becomes 4). */
    fun metronRating(stars: Double?): Int? = stars?.takeIf { it > 0 }?.let { kotlin.math.ceil(it).toInt().coerceIn(1, 5) }

    /** A server status as a MyAnimeList status for a single volume; null sends none. */
    fun malStatusFor(status: ReadingStatus?, lastVolume: Boolean): MalStatus? = when (status) {
        ReadingStatus.READING, ReadingStatus.REREADING -> MalStatus.READING
        // Finishing one volume of a series still running is reading the series.
        ReadingStatus.READ -> if (lastVolume) MalStatus.COMPLETED else MalStatus.READING
        ReadingStatus.ON_HOLD -> MalStatus.ON_HOLD
        ReadingStatus.ABANDONED -> MalStatus.DROPPED
        ReadingStatus.WANT_TO_READ -> MalStatus.PLAN_TO_READ
        ReadingStatus.UNREAD, null -> null
    }
}
