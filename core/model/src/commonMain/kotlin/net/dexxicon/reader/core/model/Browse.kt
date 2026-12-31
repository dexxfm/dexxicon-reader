package net.dexxicon.reader.core.model

/**
 * issue #543 — one level of a catalog's own folder structure (an OPDS navigation feed): the
 * folders it links to and the first page of the books it lists. Either may be empty — a
 * catalog's root is usually folders only, an author's feed books only.
 */
data class CatalogFolder(
    /** This folder's feed — also the shelf id that pages its books further. */
    val url: String,
    val title: String,
    val folders: List<CatalogFolderLink>,
    val books: BookPage,
)

/** A folder inside a [CatalogFolder]. [subtitle] is the catalog's own line about it, if any
 *  ("214 authors", "Books sorted by title"). */
data class CatalogFolderLink(val url: String, val title: String, val subtitle: String? = null)

/** One page of book results. */
data class BookPage(
    val books: List<BookSummary>,
    val page: Int,
    val hasMore: Boolean,
    val total: Int? = null,
    /** issue #293 — the catalog's own sort/filter choices for this list (OPDS facets). */
    val facets: List<FacetGroup> = emptyList(),
    /** False when the source can't apply [BookSort] (OPDS: a catalog sorts only through its own
     *  facets, if at all), so screens offer the catalog's sort instead of the app's. */
    val appSortApplies: Boolean = true,
    /**
     * issue #616 — some books on this page still show their file names: their details are read
     * from the files on Wi-Fi only, and the device isn't on Wi-Fi.
     */
    val detailsWaitForWifi: Boolean = false,
)

/**
 * issue #293 — one of a catalog's sort or filter dimensions (an OPDS facet group), e.g.
 * Open Library's "Language" or Project Gutenberg's "Sort order". Choosing a [Facet] reloads the
 * list from its [Facet.href].
 */
data class FacetGroup(val title: String, val facets: List<Facet>) {
    /** The choice in effect, when the catalog says (OPDS `activeFacet` / `properties.active`). */
    val active: Facet? get() = facets.firstOrNull { it.active }

    /** A sort order rather than a filter, judged by the group's title. */
    val isSort: Boolean get() = SORT_TITLE.containsMatchIn(title)

    /** Narrowed from the default: something other than the group's first ("All") choice. */
    val isNarrowed: Boolean get() = active != null && active != facets.firstOrNull()

    private companion object {
        val SORT_TITLE = Regex("sort|order", RegexOption.IGNORE_CASE)
    }
}

data class Facet(
    val title: String,
    /** The list with this facet applied. */
    val href: String,
    val active: Boolean = false,
    /** How many books it holds, when the catalog says. */
    val count: Int? = null,
)

/** One server's copy of a book, as merged into an [AggregatedBook]. */
data class BookCopy(
    val serverId: String,
    val serverName: String,
    val bookId: String,
    /** This copy's page in its server's web app (issue #260), when the server has one. */
    val webUrl: String? = null,
    /**
     * issue #298 — this copy comes from an OPDS catalog, not a BookOrbit/Grimmory server:
     * it can be read (and, later, borrowed), but a catalog keeps no reading status, rating,
     * highlights or offline copy for it.
     */
    val isCatalog: Boolean = false,
    /** issue #327 — whether this copy's server keeps a rating (Komga doesn't). */
    val hasRating: Boolean = !isCatalog,
    /** issue #327 — the reading statuses this copy's server can store. */
    val statuses: List<ReadingStatus> = if (isCatalog) emptyList() else ReadingStatus.entries,
    /** issue #551 — whether this copy's server keeps your own review of a book (BookOrbit). */
    val hasReview: Boolean = false,
)

/**
 * issue #551 — your own written review of a book, as the server keeps it. BookOrbit calls it a
 * personal note; only you can see it.
 */
data class BookReview(
    val text: String,
    /** When it was last changed, in epoch milliseconds, when the server says. */
    val updatedAt: Long? = null,
)

/**
 * A book as shown in the merged Browse list: one entry per (title, author, format),
 * with every server that carries it listed in [copies].
 */
data class AggregatedBook(
    val title: String,
    val authors: List<String> = emptyList(),
    val series: String? = null,
    val seriesIndex: Double? = null,
    val coverUrl: String? = null,
    val format: ContentFormat = ContentFormat.UNKNOWN,
    val copies: List<BookCopy> = emptyList(),
    /** issue #328 — see [BookSummary.opensGroup]: a card that opens this group's list. */
    val opensGroup: BookGroup? = null,
    /** See [BookSummary.coverAspect]. */
    val coverAspect: Float? = null,
    /** See [BookSummary.detailsPending]. */
    val detailsPending: Boolean = false,
    /** See [BookSummary.issue]. */
    val issue: MagazineIssue? = null,
) {
    val authorLine: String get() = authors.joinToString(", ")

    /** Stable list key across recompositions / reorders. */
    val key: String get() = opensGroup?.key ?: copies.joinToString(",") { "${it.serverId}:${it.bookId}" }

    val primary: BookCopy get() = copies.first()
}

/** One page of merged Browse results. */
data class AggregatedBookPage(
    val books: List<AggregatedBook>,
    val hasMore: Boolean,
    /** issue #293 — see [BookPage.facets]; only for a list from a single catalog. */
    val facets: List<FacetGroup> = emptyList(),
    /** See [BookPage.appSortApplies]. */
    val appSortApplies: Boolean = true,
    /** Total reported by a single source, when available. */
    val total: Int? = null,
)

/** A book/comic/audiobook as shown in a grid — enough to render a card and open detail. */
data class BookSummary(
    val id: String,
    val serverId: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val series: String? = null,
    val seriesIndex: Double? = null,
    val coverUrl: String? = null,
    val format: ContentFormat = ContentFormat.UNKNOWN,
    val shelfId: String? = null,
    /** How this book's server addresses its series (issue #256) — BookOrbit's numeric series
     *  id; null where the server keys series by [series] name alone (Grimmory). */
    val seriesId: String? = null,
    /**
     * issue #328 — set when this card stands for a group rather than one book: a Kavita series
     * of several files is listed as one card, and opening it shows the series' books. [id] is
     * then the group's own id, never a book's.
     */
    val opensGroup: BookGroup? = null,
    /** Cover width / height when the source declares one (BookOrbit's per-library setting);
     *  null lets the UI infer it from the cover image. */
    val coverAspect: Float? = null,
    /**
     * issue #616 — a WebDAV book whose details (title, author, cover) haven't been read from
     * its file yet: it shows its file name, and "Details not loaded" where the author goes.
     */
    val detailsPending: Boolean = false,
    /** issue #784 — the issue of a magazine this book is (BookOrbit 3.13.0 and later). */
    val issue: MagazineIssue? = null,
    /**
     * issue #832 — your reading status, where the server's list says (for the Library's "Unread
     * only"); null where it doesn't, or for a book with none.
     */
    val readingStatus: ReadingStatus? = null,
) {
    val authorLine: String get() = authors.joinToString(", ")
}

/** Full detail for the book detail sheet. */
data class BookDetail(
    val summary: BookSummary,
    val description: String? = null,
    val publisher: String? = null,
    val publishedDate: String? = null,
    val language: String? = null,
    val isbn: String? = null,
    val pageCount: Int? = null,
    val narrators: List<String> = emptyList(),
    val categories: List<String> = emptyList(),
    val acquisitions: List<Acquisition> = emptyList(),
    /** The primary file's extension, lower-case, no dot (e.g. `epub`, `cbz`, `m4b`). */
    val fileExtension: String? = null,
    val fileSizeBytes: Long? = null,
    /** Populated for [ContentFormat.AUDIOBOOK] — chapters + total duration. */
    val audio: AudiobookInfo? = null,
    /** The server's per-user reading status, if it has one set. */
    val readingStatus: ReadingStatus? = null,
    /** The server's per-user 1–5 star rating, if one has been set. BookOrbit and Grimmory
     *  both support this natively (issue #264) — null on any other server type, or when this
     *  user hasn't rated the book yet. */
    val rating: Int? = null,
    /**
     * issue #349 — set when the book is read page by page from the server (a Kavita chapter
     * made of several files has no single file to fetch). Such a book can't be downloaded.
     */
    val pageStream: PageStreamInfo? = null,
    /** issue #495 — set when the book's EPUB has narration to read along with (BookOrbit). */
    val readAlong: ReadAlongInfo? = null,
    /** issue #551 — your own review of this book, on a server that keeps one. */
    val review: BookReview? = null,
    /** issue #783 — your CAWPILE scores for this book (BookOrbit 3.13.0 and later). */
    val cawpile: CawpileRating? = null,
    /**
     * issue #616 — more label/value rows for the Details card, where the server says something
     * the fields above don't (a WebDAV book's file and when it changed).
     */
    val extraDetails: List<Pair<String, String>> = emptyList(),
    /** issue #707 — put together from a download on this device rather than the server's answer. */
    val savedCopy: Boolean = false,
    /** issue #932 — the formats to pick from, when the server has the book in more than one. */
    val formats: List<BookFormatFile> = emptyList(),
) {
    val narratorLine: String get() = narrators.joinToString(", ")

    val primaryAcquisition: Acquisition?
        get() = acquisitions.minByOrNull { it.format.priority }
}

data class AudiobookInfo(
    val durationMs: Long,
    val chapters: List<Chapter> = emptyList(),
    /**
     * issue #352 — set when the audiobook is several files played one after another
     * (Audiobookshelf), in order. Positions and [chapters] run across the whole book. Empty for
     * a single file, which is simply the book's acquisition.
     */
    val tracks: List<AudioTrack> = emptyList(),
)

/** One file of a multi-file audiobook: where it is, and where it sits in the whole book. */
data class AudioTrack(
    val url: String,
    val startMs: Long,
    val durationMs: Long,
    /** The file's extension, lower-case, no dot (e.g. `mp3`). */
    val fileExtension: String? = null,
    /** issue #674 — the file's size, when the server gives it (for download progress). */
    val sizeBytes: Long? = null,
)

/** How book listings are ordered. */
enum class BookSort { RECENT, TITLE, SERIES }
