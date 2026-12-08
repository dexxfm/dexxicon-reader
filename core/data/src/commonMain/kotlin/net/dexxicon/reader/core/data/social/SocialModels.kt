package net.dexxicon.reader.core.data.social

/** Something Social loads on its own, after the screen itself has shown (issue #569). */
sealed interface SocialLoad<out T> {
    data object Loading : SocialLoad<Nothing>
    data class Ready<T>(val value: T) : SocialLoad<T>
    /** [message] says what went wrong, for the reader. */
    data class Failed(val message: String) : SocialLoad<Nothing>
}

/** Where friends come from. */
enum class SocialKind(val label: String) {
    HARDCOVER("Hardcover"),
    KAVITA("Kavita"),

    /** issue #603 — people you follow on AniList (manga list updates). */
    ANILIST("AniList"),
}

/** One place the feed reads from: Hardcover, or one Kavita server. */
data class SocialSource(
    /** "hardcover", or the Kavita server's id. */
    val id: String,
    val kind: SocialKind,
    /** The server's name for Kavita; null for Hardcover. */
    val serverName: String? = null,
) {
    /** "Hardcover", or "Kavita · Home server". */
    val label: String get() = if (serverName == null) kind.label else "${kind.label} · $serverName"

    companion object {
        const val HARDCOVER_ID = "hardcover"
        val Hardcover = SocialSource(HARDCOVER_ID, SocialKind.HARDCOVER)
        const val ANILIST_ID = "anilist"
        val AniList = SocialSource(ANILIST_ID, SocialKind.ANILIST)
    }
}

/** A friend: someone you follow on Hardcover, or a reader on a Kavita server. */
data class SocialPerson(
    val kind: SocialKind,
    val id: String,
    val name: String,
    /** Hardcover's @username; null for Kavita. */
    val handle: String? = null,
    val avatarUrl: String? = null,
    /** The Kavita server they read on; null for Hardcover. */
    val serverId: String? = null,
)

/** What a friend did with a book. */
enum class SocialVerb(val phrase: String) {
    REVIEWED("reviewed"),
    REVIEWED_SERIES("reviewed the series"),
    FINISHED("finished"),
    READING("is reading"),
    WANTS("wants to read"),
    ON_HOLD("put on hold"),
    DROPPED("dropped"),
}

/** Where a book in a friend's entry is in your own library. */
data class SocialLibraryLink(
    val serverId: String,
    val serverName: String?,
    /** A book on the server (Hardcover matches); null for a Kavita series. */
    val bookId: String? = null,
    /** A Kavita series. */
    val seriesId: String? = null,
    val seriesName: String? = null,
)

/** One line of the feed: a friend's latest with one book. */
data class SocialEntry(
    /** Unique within the feed. */
    val key: String,
    val person: SocialPerson,
    val verb: SocialVerb,
    val title: String,
    val author: String?,
    val coverUrl: String?,
    /** Stars out of 5, halves allowed; null when unrated. */
    val rating: Double?,
    val text: String?,
    val spoilers: Boolean,
    /** When it happened, as the server wrote it (ISO date or date-time); null when unknown. */
    val at: String?,
    /** Percent through, while reading. */
    val progress: Int? = null,
    /** The same book in other entries: "hc:<book id>", or "kv:<server>:<series id>". */
    val bookKey: String,
    /** The book's page on the source's website, if it has one. */
    val webUrl: String? = null,
    /** Where it is in your library; null when it isn't. */
    val library: SocialLibraryLink? = null,
    val source: SocialSource,
    /** The year of their last finished read, for "Read in 2025". */
    val finishedYear: Int? = null,
    /** issue #585 — a line of its own under the title ("Chapter 52"), where the source has one. */
    val detail: String? = null,
    /** issue #603 — the words after the name when the source has its own ("read chapters 110–112"); else [verb]'s phrase. */
    val verbText: String? = null,
) {
    val hasReview: Boolean get() = !text.isNullOrBlank()

    /** Sorts newest first across sources: both write ISO dates, so the text sorts. */
    val sortKey: String get() = at?.take(19).orEmpty()
}

/** A reader on a Kavita server, for Friends. */
data class SocialReader(
    val serverId: String,
    val id: Int,
    val name: String,
    val following: Boolean,
    /** Series reviews they share; null when not known (the count couldn't be read). */
    val sharedReviews: Int? = null,
)

/** Friends › one Kavita server. */
data class KavitaFriends(
    val source: SocialSource,
    /** True when this account can list all the server's readers (an admin). */
    val admin: Boolean,
    val readers: List<SocialReader>,
    /** Your own Share reviews; null when this account can't change it (Read Only). */
    val shareReviews: Boolean?,
)

/** Friends › Hardcover. */
data class HardcoverFriends(
    val username: String,
    val count: Int,
    val people: List<SocialPerson>,
)
