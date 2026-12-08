package net.dexxicon.reader.core.data.sites

/**
 * issues #585, #586, #587 — the reading sites beside Hardcover: MyAnimeList for manga, and
 * Metron and Comic Vine for comics. [id] names each one's store file and credential slot.
 */
enum class ReadingSite(val id: String, val label: String) {
    MYANIMELIST("myanimelist", "MyAnimeList"),
    METRON("metron", "Metron"),
    COMIC_VINE("comicvine", "Comic Vine"),

    /** issue #603 — manga, beside MyAnimeList. */
    ANILIST("anilist", "AniList"),
}

/** A Find result on a Not found screen. [volumes] is MyAnimeList's volume count. */
data class SiteCandidate(val id: Int, val title: String, val subtitle: String, val coverUrl: String?, val volumes: Int? = null)

/**
 * issues #585, #587 (boards 5 and 15) — what finishing a book would send to a site, for the
 * end-of-book page's Update card. [found] false: the site is on but hasn't got this book.
 */
class SiteEndPreview(
    val site: ReadingSite,
    val found: Boolean,
    /** The update as one line for these stars: "Reading · 6 of 12 volumes · score 8". */
    val line: (stars: Int?) -> String = { "" },
    /** MyAnimeList's score for these stars, to show beside the rating; null for other sites. */
    val score: (stars: Int?) -> Int? = { null },
    /** The book's page on the site. */
    val webUrl: String? = null,
)

/** A site that hears about status and star changes made in the app (BookActions). */
interface SiteListener {
    fun onStatus(copies: List<Pair<String, String>>, status: net.dexxicon.reader.core.model.ReadingStatus)
    fun onRating(copies: List<Pair<String, String>>, rating: Int)

    /** The end-of-book card for [detail]; null when this site doesn't take it (or isn't on). */
    suspend fun endPreview(serverId: String, detail: net.dexxicon.reader.core.model.BookDetail): SiteEndPreview? = null

    /** Leaving the end-of-book page with this site switched on: [detail] is Read, with [rating] (null keeps the server's). */
    fun onEnd(serverId: String, detail: net.dexxicon.reader.core.model.BookDetail, rating: Int?) {}
}

/** The switches on each site's Settings screen; every one starts on. */
object SiteSwitch {
    const val STATUS = "sync_status"
    const val PROGRESS = "sync_progress"
    const val RATINGS = "sync_ratings"
    const val IN_COLLECTIONS = "in_collections"
    /** issue #602 — reviews only now (friends went with Jikan); the stored name stays. */
    const val REVIEWS = "reviews_and_friends"
    const val ISSUE_DETAILS = "issue_details"
    const val NEW_THIS_WEEK = "new_this_week"

    /** issue #603 — AniList: people you follow in My feed, and on a manga's page and Trending. */
    const val FRIENDS_IN_SOCIAL = "friends_in_social"
    const val FRIENDS_ON_MANGA = "friends_on_manga"
}
