package net.dexxicon.reader.core.data.sites

/**
 * issues #585, #586, #587 — the reading sites beside Hardcover: MyAnimeList for manga, and
 * Metron and Comic Vine for comics. [id] names each one's store file and credential slot.
 */
enum class ReadingSite(val id: String, val label: String) {
    MYANIMELIST("myanimelist", "MyAnimeList"),
    METRON("metron", "Metron"),
    COMIC_VINE("comicvine", "Comic Vine"),
}

/** A Find result on a Not found screen. [volumes] is MyAnimeList's volume count. */
data class SiteCandidate(val id: Int, val title: String, val subtitle: String, val coverUrl: String?, val volumes: Int? = null)

/** A site that hears about status and star changes made in the app (BookActions). */
interface SiteListener {
    fun onStatus(copies: List<Pair<String, String>>, status: net.dexxicon.reader.core.model.ReadingStatus)
    fun onRating(copies: List<Pair<String, String>>, rating: Int)
}

/** The switches on each site's Settings screen; every one starts on. */
object SiteSwitch {
    const val STATUS = "sync_status"
    const val PROGRESS = "sync_progress"
    const val RATINGS = "sync_ratings"
    const val IN_COLLECTIONS = "in_collections"
    const val REVIEWS_AND_FRIENDS = "reviews_and_friends"
    const val ISSUE_DETAILS = "issue_details"
    const val NEW_THIS_WEEK = "new_this_week"
}
