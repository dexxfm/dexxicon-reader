package net.dexxicon.reader.core.data.sites

import net.dexxicon.reader.core.data.hardcover.HardcoverRules
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.data.social.TrendingRules
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.serverapi.anilist.AniListReview
import net.dexxicon.reader.core.serverapi.mal.MalListStatus
import net.dexxicon.reader.core.serverapi.mal.MalManga
import net.dexxicon.reader.core.serverapi.mal.MalOAuth
import net.dexxicon.reader.core.serverapi.mal.MalRankingType

/** issue #595 — where Social › Trending's list comes from. */
enum class TrendingService(val label: String, val line: String) {
    HARDCOVER("Hardcover", "What its readers are adding most"),
    MYANIMELIST("MyAnimeList", "Its manga rankings"),
}

/** issue #595 — one manga on a MyAnimeList ranking. */
data class MalTrendingBook(
    /** 1 for the top one. */
    val rank: Int,
    /** MyAnimeList's manga id. */
    val id: Int,
    val title: String,
    val englishTitle: String?,
    val synonyms: List<String>,
    val authors: List<String>,
    val coverUrl: String?,
    /** MyAnimeList's mean score out of 10. */
    val mean: Double?,
    /** Its overall rank by score, whatever ranking it was listed in. */
    val scoreRank: Int?,
    /** Members with it on their list. */
    val members: Int?,
    val mediaType: String?,
    val publishing: String?,
    val volumes: Int?,
    val synopsis: String?,
    /** Where it is in your library; null when it isn't known to be. */
    val library: SocialLibraryLink? = null,
    /** How many books that series has on that server, when known. */
    val libraryVolumes: Int? = null,
) {
    val webUrl: String get() = MalOAuth.mangaUrl(id)
}

data class MalTrendingPage(val books: List<MalTrendingBook>, val hasMore: Boolean)

/** issue #596 — a MyAnimeList manga's own screen in the app. */
data class MalBookDetails(
    val book: MalTrendingBook,
    /** "Plan to read", "Reading, vol. 6"; null when it isn't on your list. */
    val yourStatus: String?,
    /** The most helpful reviews, from AniList (#602); empty when Reviews is off. */
    val reviews: List<AniListReview>,
    val aniListUrl: String?,
    /** Why the reviews couldn't be read; the rest still shows. */
    val reviewsProblem: String?,
)

/** issues #595, #596 — the parts of MyAnimeList's Trending that need neither the site nor a server. */
object MalTrendingRules {
    val DEFAULT_RANKING = MalRankingType.ALL

    /** The sites Trending can show, in menu order: only those you're signed in to. */
    fun services(hardcover: Boolean, myAnimeList: Boolean): List<TrendingService> = buildList {
        if (hardcover) add(TrendingService.HARDCOVER)
        if (myAnimeList) add(TrendingService.MYANIMELIST)
    }

    /** The service last picked when it's still there, else the first one; null with none. */
    fun service(saved: String?, available: List<TrendingService>): TrendingService? =
        available.firstOrNull { it.name == saved } ?: available.firstOrNull()

    /** The ranking last picked, or Top manga. */
    fun ranking(saved: String?): MalRankingType = MalRankingType.entries.firstOrNull { it.name == saved } ?: DEFAULT_RANKING

    /** What the list under the fields is. */
    fun rankingLine(type: MalRankingType): String = when (type) {
        MalRankingType.ALL -> "MyAnimeList’s highest scored manga, from every member."
        MalRankingType.MANGA -> "MyAnimeList’s highest scored manga, Japanese comics only."
        MalRankingType.NOVELS -> "MyAnimeList’s highest scored light novels."
        MalRankingType.ONESHOTS -> "MyAnimeList’s highest scored one-shots."
        MalRankingType.MANHWA -> "MyAnimeList’s highest scored manhwa, from Korea."
        MalRankingType.MANHUA -> "MyAnimeList’s highest scored manhua, from China."
        MalRankingType.POPULAR -> "The manga most MyAnimeList members have on their lists."
        MalRankingType.FAVORITE -> "The manga MyAnimeList members pick as favorites most."
    }

    /** [manga] at [rank] on a ranking. */
    fun book(rank: Int, manga: MalManga): MalTrendingBook = MalTrendingBook(
        rank = rank,
        id = manga.id,
        title = manga.title,
        englishTitle = manga.englishTitle,
        synonyms = manga.synonyms,
        authors = manga.authors,
        coverUrl = manga.coverUrl,
        mean = manga.mean?.takeIf { it > 0 },
        scoreRank = manga.rank,
        members = manga.members,
        mediaType = manga.mediaType,
        publishing = manga.publishing,
        volumes = manga.volumes,
        synopsis = manga.synopsis,
    )

    /** "9.47 · 1m members" (the star is drawn). */
    fun rowLine(book: MalTrendingBook): String? = listOfNotNull(
        book.mean?.let(::mean),
        book.members?.takeIf { it > 0 }?.let { members(it) },
    ).joinToString(" · ").ifEmpty { null }

    /** "9.03 · #4 · 380k members", for the book's own screen. */
    fun statsLine(book: MalTrendingBook): String? = listOfNotNull(
        book.mean?.let(::mean),
        book.scoreRank?.takeIf { it > 0 }?.let { "#$it" },
        book.members?.takeIf { it > 0 }?.let { members(it) },
    ).joinToString(" · ").ifEmpty { null }

    /** "Kanehito Yamada, Tsukasa Abe · Manga · Publishing". */
    fun byLine(book: MalTrendingBook): String? = listOfNotNull(
        book.authors.take(3).joinToString(", ").ifEmpty { null },
        mediaLabel(book.mediaType),
        publishingLabel(book.publishing),
    ).joinToString(" · ").ifEmpty { null }

    /** "In your library · Saltmarsh · 41 volumes". */
    fun libraryLine(link: SocialLibraryLink, volumes: Int?): String = listOfNotNull(
        TrendingRules.libraryLine(link),
        volumes?.takeIf { it > 0 }?.let { if (it == 1) "1 volume" else "$it volumes" },
    ).joinToString(" · ")

    /** The book screen's title: "Top manga on MyAnimeList · #4", or "MyAnimeList" off a ranking. */
    fun heading(type: MalRankingType?, rank: Int): String =
        if (type == null || rank <= 0) "MyAnimeList" else "${type.label} on MyAnimeList · #$rank"

    /** "Plan to read", "Reading, vol. 6, ch. 48"; null when it isn't on your list. */
    fun yourStatus(status: MalListStatus?): String? {
        val label = SiteRules.malStatusLabel(status?.status) ?: return null
        return listOfNotNull(
            label,
            status?.volumesRead?.takeIf { it > 0 }?.let { "vol. $it" },
            status?.chaptersRead?.takeIf { it > 0 }?.let { "ch. $it" },
        ).joinToString(", ")
    }

    fun mediaLabel(type: String?): String? = when (type) {
        "manga" -> "Manga"
        "light_novel" -> "Light novel"
        "novel" -> "Novel"
        "one_shot" -> "One-shot"
        "manhwa" -> "Manhwa"
        "manhua" -> "Manhua"
        "doujinshi" -> "Doujinshi"
        "oel" -> "OEL manga"
        else -> null
    }

    fun publishingLabel(status: String?): String? = when (status) {
        "currently_publishing" -> "Publishing"
        "finished" -> "Finished"
        "on_hiatus" -> "On hiatus"
        "discontinued" -> "Discontinued"
        "not_yet_published" -> "Not yet out"
        else -> null
    }

    /**
     * The server book from a title search that belongs to [book]'s series: the same test
     * MyAnimeList's sync uses the other way round ([SiteRules.bestManga]), so a series found
     * here also syncs. Groups (a Kavita series card) and audiobooks aren't a volume.
     */
    fun pick(book: MalTrendingBook, results: List<BookSummary>): BookSummary? {
        val manga = asManga(book)
        return results.filter { it.opensGroup == null }
            .firstOrNull { SiteRules.bestManga(SiteRules.seriesName(it), it.authors, listOf(manga)) != null }
    }

    /** What to search each server for: the main title, then the English one if different. */
    fun searchTitles(book: MalTrendingBook): List<String> =
        listOfNotNull(book.title, book.englishTitle)
            .map { it.substringBefore(':').trim() }
            .filter { it.length >= 2 }
            .distinctBy { HardcoverRules.normalizeTitle(it) }

    private fun asManga(book: MalTrendingBook) = MalManga(
        id = book.id, title = book.title, englishTitle = book.englishTitle, synonyms = book.synonyms, japaneseTitle = null,
        coverUrl = book.coverUrl, mean = book.mean, rank = book.scoreRank, popularity = null, members = book.members,
        mediaType = book.mediaType, publishing = book.publishing, volumes = book.volumes, chapters = null,
        authors = book.authors, synopsis = book.synopsis, myStatus = null,
    )

    private fun mean(value: Double): String {
        val hundredths = kotlin.math.round(value * 100).toInt()
        val whole = hundredths / 100
        val rest = hundredths % 100
        return if (rest == 0) "$whole" else "$whole.${rest.toString().padStart(2, '0').trimEnd('0')}"
    }

    private fun members(n: Int): String = "${MalInfo.compact(n)} ${if (n == 1) "member" else "members"}"
}
