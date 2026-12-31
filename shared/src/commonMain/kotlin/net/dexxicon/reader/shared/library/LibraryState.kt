package net.dexxicon.reader.shared.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.datastore.CoverTapAction
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.AggregatedBookPage
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.HomeSection
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookPage
import net.dexxicon.reader.core.model.FacetGroup
import net.dexxicon.reader.core.model.Facet
import net.dexxicon.reader.core.model.BookViewMode
import net.dexxicon.reader.core.model.ContentFilter
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.UnreadFilter
import net.dexxicon.reader.core.network.HostHealth
import net.dexxicon.reader.shared.OnOpenReader
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.home.HomeState
import net.dexxicon.reader.shared.openToRead
import net.dexxicon.reader.shared.toBookDetail

/**
 * What a [LibraryState] lists (issues #253, #254, #256). The main Library tab starts at [All]
 * and can narrow to one library; the collection/series screens are each a fixed scope.
 */
sealed interface LibraryScope {
    /** Every book on every server, merged. */
    data object All : LibraryScope

    /** The books in [groups] — one library or collection, or one series across servers. */
    data class Groups(val title: String, val groups: List<BookGroup>) : LibraryScope

    /** A series known only by name (opened from a book's series line), looked up on every
     *  server the first time it loads — see [net.dexxicon.reader.core.data.CatalogRepository.seriesNamed]. */
    data class SeriesNamed(val name: String) : LibraryScope

    data class Home(val section: HomeSection) : LibraryScope

    /** Series come back in series order and can't be searched on every server, so screens
     *  hide their sort chip and search field. */
    val isSeries: Boolean
        get() = this is SeriesNamed || (this is Groups && groups.isNotEmpty() && groups.all { it.kind == BookGroupKind.SERIES })
}

/** The main Library's tabs (Batch B — issues #253, #254, #256). */
enum class LibraryTab(val label: String) {
    BOOKS("Books"),
    SERIES("Series"),

    /** issue #784 — only while a server has magazines (BookOrbit 3.13.0 and later); see [LibraryState.tabs]. */
    MAGAZINES("Magazines"),
    COLLECTIONS("Collections"),
}

data class LibraryUiState(
    val scope: LibraryScope = LibraryScope.All,
    val query: String = "",
    val sort: BookSort = BookSort.RECENT,
    val filter: ContentFilter = ContentFilter.ALL,
    /** issue #832 — only books not finished (see [UnreadFilter]); goes with [filter]. */
    val unreadOnly: Boolean = false,
    val viewMode: BookViewMode = BookViewMode.GRID,
    val coverTapAction: CoverTapAction = CoverTapAction.OPEN_DETAILS,
    val books: List<AggregatedBook> = emptyList(),
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val refreshing: Boolean = false,
    val endReached: Boolean = false,
    val error: String? = null,
    /** issue #293 — the current list's own sort/filter choices (one OPDS catalog's facets). */
    val facets: List<FacetGroup> = emptyList(),
    /** The facet chosen from [facets], listed instead of the scope's usual books. */
    val facetHref: String? = null,
    /** False for a catalog that only sorts through its own facets — see [BookPage.appSortApplies]. */
    val appSortApplies: Boolean = true,
    /** issue #448 — no server answered, so [books] are the downloaded books on this device and
     *  [error] says which server couldn't be reached. */
    val offline: Boolean = false,
)

/** Per-book overlays keyed by "serverId::bookId" — a row matches on any of its copies. */
data class BookOverlays(
    val progress: Map<String, Float> = emptyMap(),
    val downloaded: Set<String> = emptySet(),
)

/** The overlays by the book's own id: the format last read, and any that is kept (issue #932). */
internal fun bookOverlays(progress: Map<String, ReadingProgress>, downloads: List<Download>) = BookOverlays(
    progress = progress.values.latestFormats()
        .associate { FormatCopy.wholeId(it.key) to (it.percent ?: 0.0).toFloat().coerceIn(0f, 1f) }
        .filterValues { it > 0f },
    downloaded = downloads
        .filter { it.status == DownloadStatus.DONE }
        .map { FormatCopy.wholeId(it.key) }
        .toSet(),
)

/** issue #932 — one row for each book: a book read in several formats, as the last one read. */
internal fun Collection<ReadingProgress>.latestFormats(): List<ReadingProgress> =
    sortedWith(compareByDescending<ReadingProgress> { it.percent != null }.thenByDescending { it.updatedAt })
        .distinctBy { FormatCopy.wholeId(it.key) }

/**
 * Phase 4 Stage D (issue #133) — the one Library state class, replacing native's Hilt
 * `BrowseViewModel` (`feature/catalog/BrowseViewModel.kt`). Ports its logic verbatim: the
 * merged, de-duplicated grid across every configured server — debounced search, sort,
 * content-format filter, a persisted grid/list toggle, capped auto-paging past
 * filter-empty pages, and the same per-book progress/download overlays. Built from
 * [AppContainer] + a [CoroutineScope], constructed once (same shape as
 * [net.dexxicon.reader.shared.home.HomeState] — no per-item key).
 *
 * Replaces `:shared`'s previous thin `catalog/BrowseState.kt` (issue #82 MVP — no filter
 * chips, no infinite scroll, no context menu, and a since-superseded "Continue reading"
 * on-deck shelf duplicating what Stage C's Home shelves already do properly).
 */
@OptIn(FlowPreview::class)
class LibraryState(
    private val container: AppContainer,
    private val scope: CoroutineScope,
    initialScope: LibraryScope = LibraryScope.All,
    private val homeState: HomeState? = null,
) {
    private val _uiState = MutableStateFlow(LibraryUiState(scope = initialScope))

    /** issue #617 — for showing books with their audiobooks. */
    val pairingSettings = container.pairingSettings
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    /** issue #253 — every server's libraries, for the Books tab's library picker. Only the
     *  main Library (an [LibraryScope.All]-rooted state) ever loads these. */
    private val _libraries = MutableStateFlow<List<BookGroup>>(emptyList())
    val libraries: StateFlow<List<BookGroup>> = _libraries.asStateFlow()
    private val browsesAll = initialScope == LibraryScope.All

    /** [LibraryScope.SeriesNamed] resolves to real groups once, then reuses them. */
    private var resolvedSeries: List<BookGroup>? = null

    /** Which tab the main Library shows. Held here rather than in the composable so it
     *  survives the two-pane layout's Library pane coming and going (see `App.kt`). */
    var tab by mutableStateOf(LibraryTab.BOOKS)

    /** Created on first use, i.e. the first time each tab is opened. */
    val series: SeriesListState by lazy { SeriesListState(container, scope) }
    val collections: CollectionsState by lazy { CollectionsState(container, scope) }
    val magazines: MagazinesListState by lazy { MagazinesListState(container, scope) }

    /**
     * issue #784 — the View menu's choices: Magazines only while a server has a magazine. When
     * none has any more, a Library left on Magazines goes back to Books.
     */
    val tabs: StateFlow<List<LibraryTab>> = container.magazines.withMagazines
        .map { servers -> LibraryTab.entries.filter { it != LibraryTab.MAGAZINES || servers.isNotEmpty() } }
        .stateIn(scope, SharingStarted.Eagerly, LibraryTab.entries - LibraryTab.MAGAZINES)

    val overlays: StateFlow<BookOverlays> =
        combine(
            container.progressRepository.observeAll(),
            container.downloadRepository.downloads,
        ) { progress, downloads ->
            bookOverlays(progress, downloads)
        }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), BookOverlays())

    private var nextPage = 0
    private var autoPagesLeft = MAX_AUTO_PAGES
    private var homeRequestId = 0

    private companion object {
        const val MAX_AUTO_PAGES = 12
    }

    init {
        require(initialScope !is LibraryScope.Home || homeState != null)
        reload()
        if (initialScope is LibraryScope.Home) {
            scope.launch {
                requireNotNull(homeState).uiState.map { state ->
                    when (initialScope.section) {
                        HomeSection.CONTINUE_READING -> state.continueReading
                        HomeSection.CONTINUE_LISTENING -> state.continueListening
                        HomeSection.ON_DECK -> state.onDeck
                        HomeSection.DOWNLOADED -> state.downloads
                    }
                }.distinctUntilChanged().drop(1).collect { reload() }
            }
        }
        if (browsesAll) loadLibraries()
        // issue #784 — which servers have magazines, asked again whenever the servers change.
        if (browsesAll) {
            scope.launch {
                container.serverRepository.servers.collect { servers -> container.magazines.refresh(servers) }
            }
            scope.launch {
                tabs.collect { shown -> if (tab !in shown) tab = LibraryTab.BOOKS }
            }
        }
        scope.launch {
            container.appPreferences.preferences.map { it.browseView }.distinctUntilChanged().collect { mode ->
                _uiState.update { it.copy(viewMode = mode) }
            }
        }
        scope.launch {
            container.appPreferences.preferences.map { it.browseSort }.distinctUntilChanged().collect { sort ->
                if (sort == _uiState.value.sort) return@collect
                _uiState.update { it.copy(sort = sort) }
                reload()
            }
        }
        scope.launch {
            container.appPreferences.preferences.map { it.coverTapAction }.distinctUntilChanged().collect { action ->
                _uiState.update { it.copy(coverTapAction = action) }
            }
        }
        scope.launch {
            _uiState.map { it.query }
                .distinctUntilChanged()
                .drop(1)
                .debounce(350)
                .collect { reload() }
        }
        // issue #642 — a WebDAV server's book details read in the background, or a folder found to
        // hold separate audiobooks, show here without pulling to refresh.
        scope.launch {
            container.webDavSource.detailsLoaded
                .filter { id -> _uiState.value.books.any { book -> book.copies.any { it.serverId == id } } }
                .debounce(1_000)
                .collect { quietReload() }
        }
        // A server added (or removed) in Settings must show up here without a manual refresh.
        scope.launch {
            container.catalogRepository.serverIds
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    // A removed server's library can't stay selected.
                    val current = _uiState.value.scope
                    if (browsesAll && current is LibraryScope.Groups &&
                        current.groups.any { g -> g.serverId !in it }
                    ) {
                        _uiState.update { s -> s.copy(scope = LibraryScope.All) }
                    }
                    resolvedSeries = null
                    reload()
                    if (browsesAll) loadLibraries()
                }
        }
    }

    private fun loadLibraries() {
        scope.launch {
            (container.catalogRepository.groups(BookGroupKind.LIBRARY) as? Outcome.Success)
                ?.let { _libraries.value = it.value }
        }
    }

    /** issue #253 — narrow the Books tab to one library, or back to everything (null). */
    fun selectLibrary(library: BookGroup?) {
        val next = library?.let { LibraryScope.Groups(it.name, listOf(it)) } ?: LibraryScope.All
        if (next == _uiState.value.scope) return
        _uiState.update { it.copy(scope = next, facetHref = null, facets = emptyList(), appSortApplies = true) }
        reload()
    }

    // issue #293 — a chosen facet belongs to the old search's results, so a new search drops it.
    fun onQueryChange(value: String) = _uiState.update { it.copy(query = value, facetHref = null) }

    /** issue #293 — list one of the catalog's own sort/filter choices instead. */
    fun onFacetSelected(facet: Facet) {
        if (facet.href == _uiState.value.facetHref) return
        _uiState.update { it.copy(facetHref = facet.href) }
        reload()
    }

    /** Persists Library's own sort choice — the Settings default is untouched. The actual
     *  [LibraryUiState.sort] update and [reload] happen when that write is reflected back
     *  through the preference collector above, same as [toggleViewMode]. */
    fun onSortSelected(sort: BookSort) {
        if (sort == _uiState.value.sort) return
        scope.launch { container.appPreferences.setBrowseSort(sort) }
    }

    fun onFilterSelected(filter: ContentFilter) {
        if (filter == _uiState.value.filter) return
        _uiState.update { it.copy(filter = filter) }
        reload()
    }

    /** issue #832 — "Unread only", on or off; it stays as set until turned off, like the type. */
    fun onUnreadOnlyChanged(on: Boolean) {
        if (on == _uiState.value.unreadOnly) return
        _uiState.update { it.copy(unreadOnly = on) }
        reload()
    }

    /** Flips Library's own layout — the Settings default is untouched. */
    fun toggleViewMode() {
        val next = if (_uiState.value.viewMode == BookViewMode.LIST) BookViewMode.GRID else BookViewMode.LIST
        scope.launch { container.appPreferences.setBrowseView(next) }
    }

    /** issue #732 — a book taken out of the collection on screen goes at once; the call returned puts it back. */
    fun takeOut(book: AggregatedBook): () -> Unit {
        val at = _uiState.value.books.indexOfFirst { it.key == book.key }
        _uiState.update { s -> s.copy(books = s.books.filterNot { it.key == book.key }) }
        return {
            _uiState.update { s ->
                if (at < 0 || s.books.any { it.key == book.key }) return@update s
                s.copy(books = s.books.take(at) + book + s.books.drop(at))
            }
        }
    }

    fun markRead(copies: List<Pair<String, String>>) {
        container.bookActions.markFinished(copies, true)
        dropFromUnread(copies)
    }
    fun markUnread(copies: List<Pair<String, String>>) = container.bookActions.markFinished(copies, false)
    fun setReadingStatus(copies: List<Pair<String, String>>, status: ReadingStatus) {
        container.bookActions.setReadingStatus(copies, status)
        if (status.countsAsFinished) dropFromUnread(copies)
    }

    /** issue #832 — a book marked finished from its menu leaves an "Unread only" list at once. */
    private fun dropFromUnread(copies: List<Pair<String, String>>) {
        if (!_uiState.value.unreadOnly) return
        _uiState.update { s -> s.copy(books = s.books.filterNot { b -> b.copies.any { (it.serverId to it.bookId) in copies } }) }
    }
    fun downloadOrRemove(serverId: String, bookId: String, status: DownloadStatus?) =
        container.bookActions.downloadOrRemove(serverId, bookId, status, everyFormat = true)

    /** A cover tap when [LibraryUiState.coverTapAction] is `OPEN_BOOK` — unlike Book
     * Detail's "Read" button, a grid card only has [AggregatedBook]'s lightweight metadata,
     * so this fetches the full detail first, then hands off through the same
     * [net.dexxicon.reader.shared.openReader] helper every other tap-to-read site uses.
     *
     * issue #248: don't gate on that (network) fetch succeeding — offline, it used to fail
     * and this silently returned before [onOpenReader] ever fired, same bug as Home's
     * Continue reading/listening cards had. issue #250 follow-up: the offline branch
     * reconstructs a real `BookDetail` via [net.dexxicon.reader.shared.toBookDetail] and
     * routes it through [container.openReader] like every other call site, rather than
     * hand-building a partial [OnOpenReader] call with a hardcoded null `audiobook` — see
     * [net.dexxicon.reader.shared.home.HomeState.continueReading]'s doc comment for why that
     * silently broke a downloaded audiobook's duration/position display. */
    fun openBook(book: AggregatedBook, onOpenReader: OnOpenReader) {
        val serverId = book.primary.serverId
        val bookId = book.primary.bookId
        scope.launch {
            container.openToRead(serverId, bookId, onOpenReader)
        }
    }

    fun reload() {
        if (_uiState.value.scope is LibraryScope.Home) homeRequestId++
        nextPage = 0
        autoPagesLeft = MAX_AUTO_PAGES
        // issue #448 — offline, the downloaded books narrow at once rather than waiting on the
        // servers again; they're still asked behind it.
        if (_uiState.updateAndGet { it.reloading() }.showsDownloads) {
            scope.launch {
                val downloads = container.downloadRepository.downloads.first()
                val servers = container.serverRepository.allServers.first()
                val finished = finishedHere()
                _uiState.update { it.withDownloads(downloads, servers, finished) }
            }
        }
        fetchPage(replace = true)
    }

    fun refresh() {
        if (_uiState.value.refreshing) return
        // issue #507 — asked to try again: servers that just failed to answer are asked again.
        HostHealth.shared.clear()
        if (_uiState.value.scope is LibraryScope.Home) {
            homeRequestId++
            requireNotNull(homeState).refresh()
        }
        nextPage = 0
        autoPagesLeft = MAX_AUTO_PAGES
        _uiState.update { it.refreshing() }
        fetchPage(replace = true)
    }

    /** The first page fetched again behind the list, which stays up; nothing changes if it fails. */
    private fun quietReload() {
        val state = _uiState.value
        if (state.scope is LibraryScope.Home || state.loading || state.loadingMore || state.refreshing || state.books.isEmpty()) return
        scope.launch {
            val fresh = (fetch(state, page = 0) as? Outcome.Success)?.value?.books ?: return@launch
            _uiState.update { now ->
                val same = now.scope == state.scope && now.query == state.query && now.sort == state.sort &&
                    now.filter == state.filter && now.unreadOnly == state.unreadOnly && now.facetHref == state.facetHref
                if (!same || now.loading || now.refreshing) now else now.copy(books = (fresh + now.books.drop(fresh.size)).distinctBy { it.key })
            }
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.loading || state.loadingMore || state.endReached ||
            state.error != null || state.books.isEmpty()
        ) {
            return
        }
        _uiState.update { it.copy(loadingMore = true) }
        fetchPage(replace = false)
    }

    private suspend fun fetch(state: LibraryUiState, page: Int = nextPage): Outcome<AggregatedBookPage> {
        val query = state.query.takeIf { it.isNotBlank() }
        val groups = when (val s = state.scope) {
            LibraryScope.All -> return container.catalogRepository.allBooks(
                query = query,
                sort = state.sort,
                page = page,
                formats = state.filter.formats,
                unread = unreadFilter(state),
            )
            is LibraryScope.Groups -> s.groups
            is LibraryScope.SeriesNamed -> resolvedSeries
                ?: container.catalogRepository.seriesNamed(s.name).also { resolvedSeries = it }
            is LibraryScope.Home -> return fetchHome(s.section, state)
        }
        return container.catalogRepository.groupBooks(
            groups = groups,
            query = query.takeUnless { state.scope.isSeries },
            sort = state.sort,
            page = page,
            formats = state.filter.formats,
            facetHref = state.facetHref,
            unread = unreadFilter(state),
        )
    }

    /** issue #832 — "Unread only" for the servers' lists, or null when it's off. */
    private suspend fun unreadFilter(state: LibraryUiState): UnreadFilter? =
        if (state.unreadOnly) UnreadFilter(finishedHere()) else null

    /** issue #832 — the books read to the end on this device. */
    private suspend fun finishedHere(): Set<String> =
        UnreadFilter.finishedKeys(container.progressRepository.observeAll().first())

    private suspend fun fetchHome(section: HomeSection, state: LibraryUiState): Outcome<AggregatedBookPage> {
        val home = requireNotNull(homeState).uiState.first { !it.loading }
        val servers = container.serverRepository.servers.first()
        return Outcome.Success(AggregatedBookPage(homeShelfBooks(section, home, servers, state, finishedHere()), hasMore = false))
    }

    private fun fetchPage(replace: Boolean): Job = scope.launch {
        val state = _uiState.value
        val requestId = homeRequestId
        val result = fetch(state)
        if (state.scope is LibraryScope.Home && requestId != homeRequestId) return@launch
        when (result) {
            is Outcome.Success -> {
                // issue #448 — a Library opened offline has no libraries to pick from until a
                // server answers.
                if (replace && browsesAll && _libraries.value.isEmpty()) loadLibraries()
                nextPage += 1
                val endReached = !result.value.hasMore
                val books = _uiState.updateAndGet {
                    val prev: List<AggregatedBook> = if (replace) emptyList() else it.books
                    val merged = prev + result.value.books
                    it.copy(
                        books = merged.distinctBy { book -> book.key },
                        // issue #293 — a list's facets come with its first page.
                        facets = if (replace) result.value.facets else it.facets,
                        appSortApplies = if (replace) result.value.appSortApplies else it.appSortApplies,
                        offline = false,
                        endReached = endReached,
                        refreshing = false,
                        error = null,
                        // Keep showing the spinner while we auto-page past empty filtered pages.
                        loading = merged.isEmpty() && !endReached,
                        loadingMore = false,
                    )
                }.books
                // A format filter can leave a fetched page with nothing to show — pull the
                // next one until we have results, run out, or hit the cap.
                if (books.isEmpty() && !endReached && autoPagesLeft-- > 0) {
                    fetchPage(replace = false)
                } else if (books.isEmpty()) {
                    _uiState.update { it.copy(loading = false) }
                }
            }

            is Outcome.Failure -> {
                // issue #448 — when every server fails, the Books tab lists what's downloaded.
                val downloads = container.downloadRepository.downloads.first()
                val servers = container.serverRepository.allServers.first()
                val finished = finishedHere()
                _uiState.update {
                    it.failed(result.error.message ?: "Couldn't load books", replace, downloads, servers, finished)
                }
            }
        }
    }
}
