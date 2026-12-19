package net.dexxicon.reader.core.data.catalog

import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookGroupPage
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookPage
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.CatalogFolder
import net.dexxicon.reader.core.model.Server

/** Browsing backend for one server family. */
interface CatalogSource {

    /**
     * issue #732 — changes this server's collections; null where they can't be changed from here
     * (no collections, or no way to change them).
     */
    val collectionEditor: CollectionEditor? get() = null

    /** A page of books, optionally scoped to a shelf and/or filtered by a search query. */
    /**
     * [formats] (issue #287): only these content formats, null = all. A source that can filter
     * server-side should — [net.dexxicon.reader.core.data.CatalogRepository] still filters the
     * page it gets back, so one that can't may ignore it, but then a rare format can sit many
     * pages deep in a large catalogue.
     */
    suspend fun books(
        server: Server,
        shelfId: String?,
        query: String?,
        sort: BookSort,
        page: Int,
        pageSize: Int,
        formats: Set<ContentFormat>? = null,
        /** issue #293 — a catalog facet (see [BookPage.facets]) to list instead: its URL. */
        facetHref: String? = null,
        /**
         * issue #832 — only books not finished. A source that can ask its server for them should;
         * [net.dexxicon.reader.core.data.CatalogRepository] still drops finished books from the page
         * it gets back (by [BookSummary.readingStatus]), so one that can't may ignore it.
         */
        unreadOnly: Boolean = false,
    ): Outcome<BookPage>

    suspend fun detail(server: Server, bookId: String): Outcome<BookDetail>

    /**
     * issue #543 — one level of the catalog's own folders: [url]'s, or the root's when null.
     * Only OPDS catalogs have one; its books page further through [books] with the folder's
     * url as the shelf.
     */
    suspend fun folder(server: Server, url: String?): Outcome<CatalogFolder> =
        Outcome.Failure(DexxiconError.NotFound("Not supported by this server"))

    /**
     * Books the user has flagged as wanting to read on the server ("On Deck").
     * Returns an empty list for server families that don't track a reading status.
     */
    suspend fun wantToRead(server: Server): Outcome<List<BookSummary>> =
        Outcome.Success(emptyList())

    /**
     * This server's libraries, collections or smart shelves (issues #253, #254) — every one of
     * [kind] the user can see. [BookGroupKind.SERIES] isn't listed here: a library can hold
     * thousands, so they're paged and searched through [series] instead. Empty for server
     * families without the concept (generic OPDS).
     */
    suspend fun groups(server: Server, kind: BookGroupKind): Outcome<List<BookGroup>> =
        Outcome.Success(emptyList())

    /** issue #553 — what a series is about, for the top of its screen; null where unknown. */
    suspend fun groupAbout(server: Server, group: BookGroup): String? = null

    /** A page of this server's series by name (issue #256), narrowed by [query] if given. */
    suspend fun series(server: Server, query: String?, page: Int, pageSize: Int): Outcome<BookGroupPage> =
        Outcome.Success(BookGroupPage(emptyList(), hasMore = false))

    /**
     * A page of [group]'s books (issues #253, #254, #256). A series always comes back in series
     * order, whatever [sort] says — that order is the point of browsing one. [query] is ignored
     * where the server can't search within that kind of group.
     */
    suspend fun groupBooks(
        server: Server,
        group: BookGroup,
        query: String?,
        sort: BookSort,
        page: Int,
        pageSize: Int,
        formats: Set<ContentFormat>? = null,
        facetHref: String? = null,
        unreadOnly: Boolean = false,
    ): Outcome<BookPage> = Outcome.Failure(DexxiconError.NotFound("Not supported by this server"))
}
