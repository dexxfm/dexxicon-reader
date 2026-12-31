package net.dexxicon.reader.shared.home

import net.dexxicon.reader.core.common.trace.OpenBookTrace
import androidx.compose.material3.SnackbarDuration
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.shared.detailForReading
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.sync.ServerSyncFailure
import net.dexxicon.reader.core.data.sync.SyncReport
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.HomeLayout
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.network.HostHealth
import net.dexxicon.reader.shared.OnOpenReader
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.library.latestFormats
import net.dexxicon.reader.shared.openReader
import net.dexxicon.reader.shared.toBookDetail

data class ContinueItem(
    val serverId: String,
    val bookId: String,
    val title: String,
    val author: String?,
    val coverUrl: String?,
    val format: ContentFormat,
    val percent: Float,
    /** issue #257 — cover's series-number badge. */
    val seriesIndex: Double? = null,
    /** issue #258 — this book's offline copy, if any, so the card can show the same
     * "downloaded" badge and download/remove menu state every other shelf does. */
    val downloadStatus: DownloadStatus? = null,
)

/** A one-off note for Home's snackbar (issue #251), optionally with an action like "Undo". */
data class HomeMessage(
    val text: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
) {
    /** issue #508 — never [SnackbarDuration.Indefinite], which Compose picks for any snackbar
     *  with an action: an Undo stays long enough to reach, then goes on its own. */
    val snackbarDuration: SnackbarDuration
        get() = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short
}

/** A book the user flagged "Want to read" on a server — shown in the On Deck shelf. */
data class OnDeckItem(
    val serverId: String,
    val bookId: String,
    val title: String,
    val author: String?,
    val coverUrl: String?,
    val format: ContentFormat,
    /** issue #257 — cover's series-number badge. */
    val seriesIndex: Double? = null,
    /** issue #258 — see [ContinueItem.downloadStatus]. */
    val downloadStatus: DownloadStatus? = null,
    /** See [BookSummary.coverAspect]. */
    val coverAspect: Float? = null,
    /** issue #784 — the magazine issue this is, for stacking new issues on a pinned shelf. */
    val issue: net.dexxicon.reader.core.model.MagazineIssue? = null,
)

data class HomeUiState(
    val onDeck: List<OnDeckItem> = emptyList(),
    val continueReading: List<ContinueItem> = emptyList(),
    val continueListening: List<ContinueItem> = emptyList(),
    val downloads: List<Download> = emptyList(),
    /** Reading progress (0–1) for the Downloaded grid, keyed by "serverId::bookId". */
    val downloadProgress: Map<String, Float> = emptyMap(),
    /** issue #257 — series position for the Downloaded grid's covers, keyed the same way.
     *  Taken from the progress row's cached snapshot; downloads don't store it themselves. */
    val downloadSeriesIndex: Map<String, Double> = emptyMap(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    /** When the last sync pass ran; null before the first one completes. */
    val lastSyncedAt: Long? = null,
    /** Servers that didn't reconcile on the last pass. Empty = everything's current. */
    val syncFailures: List<ServerSyncFailure> = emptyList(),
)

private data class PinnedBooks(val books: List<AggregatedBook>, val count: Int?)
data class PinnedShelfItems(val books: List<OnDeckItem>, val count: Int?)

/**
 * Phase 4 Stage C (issue #130) — the one Home state class, replacing native's Hilt
 * `LibraryViewModel` (native's `feature/library` module — the route class is named
 * `TopLevelRoute.Library` for historical reasons, but it's the screen titled "Home": Continue
 * reading/listening, On Deck, Downloaded). Built from the whole [AppContainer], the same shape
 * [net.dexxicon.reader.shared.catalog.BookDetailState] already uses — every dependency this
 * class needs (`downloadRepository`, `progressRepository`, `catalogRepository`, `bookActions`)
 * was already commonMain and already exposed on [AppContainer] before this class existed, from
 * issue #126's Book Detail unification; no new container wiring was needed for this screen.
 *
 * The `combine(...).stateIn(...)` shape and every shelf-building rule below are ported as-is
 * from `LibraryViewModel`: in-progress rows sorted by recency, split into
 * [HomeUiState.continueReading]/[HomeUiState.continueListening] by format, On Deck de-duped
 * against whatever's already in progress ("a book that's been started isn't 'on deck' any
 * more, whatever the server says").
 */
class HomeState(
    private val container: AppContainer,
    private val scope: CoroutineScope,
) {
    private val refreshing = MutableStateFlow(false)

    /** issue #298 — OPDS catalogs' server ids: their books get only the actions a catalog has. */
    val catalogServerIds: StateFlow<Set<String>> = container.serverRepository.servers
        .map { servers -> servers.filterNot { it.type.supportsNativeApi }.map { it.id }.toSet() }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** issue #930 — whether there's a Library to go to from an empty Home. */
    val hasServers: StateFlow<Boolean> = container.serverRepository.servers
        .map { it.isNotEmpty() }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), false)
    private val onDeck = MutableStateFlow<List<OnDeckItem>>(emptyList())
    private val lastReport = MutableStateFlow<SyncReport?>(null)

    val uiState: StateFlow<HomeUiState> =
        combine(
            container.downloadRepository.downloads,
            container.progressRepository.observeAll(),
            onDeck,
            refreshing,
            // issue #670 — a server removed or turned off since the last pass isn't named as failing.
            combine(lastReport, container.serverRepository.servers) { report, servers ->
                report?.forServers(servers.mapTo(HashSet()) { it.id })
            },
        ) { downloads, progressByKey, onDeckItems, isRefreshing, report ->
            // issue #932 — a book shows once on Continue, in the format last read.
            val inProgress = progressByKey.values.latestFormats()
                // issue #251 — "Remove from Continue" hides a book until it's read further.
                .filter { it.isInProgress && !it.isHiddenFromContinue }
                .sortedByDescending { it.updatedAt }
            // issue #258 — Continue/On Deck cards never learned about downloads at all, so a
            // downloaded book showed no badge there and its long-press menu offered to download
            // it again instead of removing it.
            val downloadStatusByKey = downloads.associate { it.key to it.status }
            val items = inProgress.mapNotNull { it.toContinueItem(downloadStatusByKey[it.key]) }
            val inProgressKeys = inProgress.map { FormatCopy.wholeId(it.key) }.toSet()
            HomeUiState(
                // A book that's been started isn't "on deck" any more, whatever the server says.
                onDeck = onDeckItems
                    .filter { "${it.serverId}::${it.bookId}" !in inProgressKeys }
                    .map { it.copy(downloadStatus = downloadStatusByKey["${it.serverId}::${it.bookId}"]) },
                continueReading = items.filter { it.format != ContentFormat.AUDIOBOOK },
                continueListening = items.filter { it.format == ContentFormat.AUDIOBOOK },
                downloads = downloads,
                downloadProgress = progressByKey
                    .mapValues { (_, p) -> (p.percent ?: 0.0).toFloat().coerceIn(0f, 1f) }
                    .filterValues { it > 0f },
                // issue #282 — the download's own number first: a downloaded book that was never
                // opened has no progress row to borrow it from.
                downloadSeriesIndex = downloads
                    .mapNotNull { d -> (d.seriesIndex ?: progressByKey[d.key]?.seriesIndex)?.let { d.key to it } }
                    .toMap(),
                loading = false,
                refreshing = isRefreshing,
                lastSyncedAt = report?.at,
                syncFailures = report?.failures.orEmpty(),
            )
        }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    /** The user's shelf order and hidden shelves (issue #255), from Settings › Home screen. */
    val layout: StateFlow<HomeLayout> = container.shownHomeLayout()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), HomeLayout())

    /** issue #254 — each pinned group's books, keyed by [net.dexxicon.reader.core.model.HomeShelf.key]. */
    private val pinnedBooks = MutableStateFlow<Map<String, PinnedBooks>>(emptyMap())

    /** issue #254 — the pinned shelves' cards, with the same download state as every other shelf. */
    val pinnedShelves: StateFlow<Map<String, PinnedShelfItems>> =
        combine(pinnedBooks, container.downloadRepository.downloads) { byShelf, downloads ->
            val status = downloads.associate { it.key to it.status }
            byShelf.mapValues { (_, shelf) ->
                // issue #328 — a card standing for a whole series (Kavita) has no book to open
                // from a Home shelf; the series stays reachable from the Library.
                val items = shelf.books.filter { it.opensGroup == null }.map { book ->
                    val copy = book.primary
                    OnDeckItem(
                        serverId = copy.serverId,
                        bookId = copy.bookId,
                        title = book.title,
                        author = book.authorLine.takeIf { it.isNotBlank() },
                        coverUrl = book.coverUrl,
                        format = book.format,
                        seriesIndex = book.seriesIndex,
                        downloadStatus = status["${copy.serverId}::${copy.bookId}"],
                        coverAspect = book.coverAspect,
                        issue = book.issue,
                    )
                }
                PinnedShelfItems(items, shelf.count)
            }
        }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Whether the offline/download shelf should show at all — same platform-capability
     * check [net.dexxicon.reader.shared.catalog.BookDetailState.supportsDownloads] uses. */
    val supportsDownloads: Boolean get() = container.downloadRepository.supportsDownloads

    private val _message = MutableStateFlow<HomeMessage?>(null)
    private var pinnedLoadJob: Job? = null

    init {
        // Reconcile progress with KOReader / other devices (both directions).
        refresh()
        // issue #930 — Home is first loaded behind the welcome, before there's a server to ask.
        scope.launch {
            refreshOnServerChange(container.catalogRepository.serverIds, refreshing) { refresh() }
        }
        // A group pinned or unpinned in the Library shows up here without a manual refresh.
        // (drop(1): refresh() above already loads the current pins.)
        scope.launch {
            container.shownHomeLayout()
                .map { it.pinned }
                .distinctUntilChanged { a, b -> a.map { it.key } == b.map { it.key } }
                .drop(1)
                .collect { requestPinned(it) }
        }
        // issue #732 — so does a book put in a pinned collection, or taken out of one.
        scope.launch {
            container.collections.changed.collect { requestPinned(container.shownHomeLayout().first().pinned) }
        }
    }

    /** issue #251 — shown once by HomeContent's snackbar, then cleared via [messageShown]. */
    val message: StateFlow<HomeMessage?> = _message

    /** Clears [shown] — unless a newer message has already replaced it. */
    fun messageShown(shown: HomeMessage) {
        _message.compareAndSet(shown, null)
    }

    fun refresh() {
        // issue #507 — asked to try again: servers that just failed to answer are asked again.
        HostHealth.shared.clear()
        // issue #534 — and the reading sessions still waiting for a server go out.
        container.readingSessions.flush()
        loadOnDeck()
        scope.launch { requestPinned(container.shownHomeLayout().first().pinned) }
        if (refreshing.value) return
        scope.launch {
            refreshing.value = true
            val report = runCatching { container.progressRepository.syncProgress() }.getOrNull()
            report?.let { lastReport.value = it }
            refreshing.value = false
            report?.let { pruneGone(it) }
        }
    }

    /** issue #251 — after a sync, drop Continue entries whose book the server says is gone
     *  (deleted, or re-imported under a new id). See `ReadingProgressRepository.pruneGone`. */
    private suspend fun pruneGone(report: SyncReport) {
        report.seenOnServer.forEach { (serverId, seen) ->
            runCatching {
                container.progressRepository.pruneGone(serverId, seen) { bookId ->
                    val result = container.catalogRepository.detail(serverId, bookId)
                    (result as? Outcome.Failure)?.error is DexxiconError.NotFound
                }
            }
        }
    }

    /** issue #251 — "Remove from Continue", with an Undo. */
    fun hideFromContinue(item: ContinueItem) {
        scope.launch {
            container.progressRepository.hideFromContinue(item.serverId, item.bookId)
            _message.value = HomeMessage(
                text = "Removed “${item.title}” from Continue",
                actionLabel = "Undo",
                onAction = { scope.launch { container.progressRepository.unhideFromContinue(item.serverId, item.bookId) } },
            )
        }
    }

    /** issue #254 — the newest books in each pinned group. A group that fails to load keeps
     *  whatever it showed last rather than blanking. */
    private fun requestPinned(groups: List<BookGroup>) {
        pinnedLoadJob?.cancel()
        pinnedLoadJob = scope.launch { loadPinned(groups) }
    }

    private suspend fun loadPinned(groups: List<BookGroup>) {
        val loaded = coroutineScope {
            groups.map { group ->
                async {
                    val result = container.catalogRepository.groupBooks(
                        listOf(group), query = null, sort = BookSort.RECENT, page = 0, pageSize = PINNED_SHELF_SIZE,
                    )
                    val first = (result as? Outcome.Success)?.value
                    var count = first?.books?.size ?: 0
                    var page = 1
                    var more = first?.hasMore == true
                    var failed = false
                    while (first != null && first.total == null && more) {
                        when (val next = container.catalogRepository.groupBooks(
                            listOf(group), query = null, sort = BookSort.RECENT, page = page++, pageSize = PINNED_SHELF_SIZE,
                        )) {
                            is Outcome.Success -> {
                                count += next.value.books.size
                                more = next.value.hasMore
                            }
                            is Outcome.Failure -> {
                                failed = true
                                break
                            }
                        }
                    }
                    if (failed) {
                        _message.value = HomeMessage("Couldn't count books in ${group.name}. Pull to refresh to retry.")
                    }
                    net.dexxicon.reader.core.model.HomeShelf.Pinned(group).key to
                        first?.let { PinnedBooks(it.books, if (failed) null else it.total ?: count) }
                }
            }.awaitAll()
        }
        val previous = pinnedBooks.value
        pinnedBooks.value = loaded.mapNotNull { (key, books) -> (books ?: previous[key])?.let { key to it } }.toMap()
    }

    private fun loadOnDeck() {
        scope.launch {
            when (val result = container.catalogRepository.onDeck()) {
                is Outcome.Success -> onDeck.value = result.value.map { it.toOnDeckItem() }
                is Outcome.Failure -> Unit // keep whatever's already there
            }
        }
    }

    private fun BookSummary.toOnDeckItem() = OnDeckItem(
        serverId = serverId,
        bookId = id,
        title = title,
        author = authorLine.takeIf { it.isNotBlank() },
        coverUrl = coverUrl,
        format = format,
        seriesIndex = seriesIndex,
        coverAspect = coverAspect,
    )

    fun markRead(serverId: String, bookId: String) = container.bookActions.markFinished(serverId, bookId, true)
    fun markUnread(serverId: String, bookId: String) = container.bookActions.markFinished(serverId, bookId, false)
    fun setReadingStatus(serverId: String, bookId: String, status: ReadingStatus) =
        container.bookActions.setReadingStatus(serverId, bookId, status)
    fun downloadOrRemove(serverId: String, bookId: String, status: DownloadStatus?) =
        container.bookActions.downloadOrRemove(serverId, bookId, status)

    /** A tap on a Continue reading/listening card — unlike On Deck (which just opens Book
     * Detail), this needs the full [net.dexxicon.reader.core.model.BookDetail] to resolve a
     * reader launch (a [ContinueItem] only carries the lightweight metadata the shelf itself
     * needs), so it fetches first, then hands off through the same
     * [net.dexxicon.reader.shared.openReader] helper Book Detail's "Read"/"Play" button uses.
     *
     * issue #248: that network fetch used to gate the whole tap — offline, it failed and this
     * silently returned before [onOpenReader] ever fired, so a downloaded book's own card did
     * nothing at all (no error, unlike #246/#247's now-fixed in-reader failure, since the
     * reader screen never even opened). Android's reader Activities ignore every argument here
     * except [ContinueItem.serverId]/[ContinueItem.bookId]/[ContinueItem.format] — see
     * `MainActivity`'s `onOpenReader` wiring — and resolve everything else themselves,
     * including a local download (issue #246/#247), so it's safe to still call [onOpenReader]
     * with [item]'s own cached metadata once a local copy is confirmed. issue #250: iOS's
     * native readers *do* use the passed url/authHeader directly (no independent local-file
     * check of their own) — the offline branch below reconstructs a real
     * [net.dexxicon.reader.core.model.BookDetail] via
     * [toBookDetail] and routes it through the same [container.openReader] every other call
     * site uses, rather than hand-building a partial [OnOpenReader] call, so it picks up
     * [net.dexxicon.reader.core.model.Download.durationMs] the same way Book Detail's own
     * Play button does — an earlier version of this fix called [onOpenReader] directly with
     * a hardcoded null `audiobook`, which quietly left a downloaded audiobook's Continue
     * Listening card stuck showing 0:00/0:00 even though it played correctly from Book
     * Detail. */
    fun continueReading(item: ContinueItem, onOpenReader: OnOpenReader) {
        OpenBookTrace.tapped()
        scope.launch {
            val (result, detail) = container.detailForReading(item.serverId, item.bookId)
            if (detail != null) {
                container.openReader(detail, item.serverId, item.bookId, onOpenReader)
                return@launch
            }
            // issue #251 — this used to return silently: a tap that did nothing at all.
            val error = (result as? Outcome.Failure)?.error
            _message.value = if (error is DexxiconError.NotFound) {
                // The server says the book is gone (deleted, or re-imported under a new id) and
                // there's no offline copy — nothing left to open, so stop showing it.
                container.progressRepository.clear(item.serverId, item.bookId)
                HomeMessage("“${item.title}” is no longer on the server, so it was removed from Continue")
            } else {
                HomeMessage("Couldn't open “${item.title}”. Check your connection and try again.")
            }
        }
    }

    private fun ReadingProgress.toContinueItem(downloadStatus: DownloadStatus?): ContinueItem? {
        val fmt = format ?: return null
        val name = title?.takeIf { it.isNotBlank() } ?: return null
        return ContinueItem(
            serverId = serverId,
            bookId = bookId,
            title = name,
            author = author,
            coverUrl = coverUrl,
            format = fmt,
            percent = (percent ?: 0.0).toFloat().coerceIn(0f, 1f),
            seriesIndex = seriesIndex,
            downloadStatus = downloadStatus,
        )
    }
}

private const val PINNED_SHELF_SIZE = 20

/** Long enough for a new server's password or sign-in, saved just after it, to be there. */
internal const val SERVER_SETTLE_MS = 1_000L

/**
 * issue #930 — calls [refresh] when a server is added, removed, or turned on or off; not for the
 * servers there at the start. A pass already running started without the change, and
 * [HomeState.refresh] won't start a second one beside it, so it's waited for.
 */
internal suspend fun refreshOnServerChange(
    serverIds: Flow<Set<String>>,
    refreshing: Flow<Boolean>,
    refresh: () -> Unit,
) {
    serverIds.distinctUntilChanged().drop(1).collectLatest {
        delay(SERVER_SETTLE_MS)
        refreshing.first { running -> !running }
        refresh()
    }
}

/**
 * The saved [HomeLayout] minus pins from servers that have since been removed (issue #254) —
 * what Home, the Library's pin buttons and Settings › Arrange Home all work from, so a removed
 * server's shelves quietly disappear everywhere (and Arrange Home's next save drops them for good).
 */
/**
 * issue #507 — what Home shows: [liveHomeLayout] without the pins of servers that are turned
 * off. Those stay saved, and come back when the server is turned on.
 */
internal fun AppContainer.shownHomeLayout(): Flow<HomeLayout> =
    combine(liveHomeLayout(), serverRepository.servers) { layout, servers ->
        layout.forServers(servers.map { it.id }.toSet())
    }

fun AppContainer.liveHomeLayout(): Flow<HomeLayout> =
    // issue #507 — all servers: a turned-off server's pins come back when it's turned on.
    combine(appPreferences.preferences, serverRepository.allServers) { prefs, servers ->
        prefs.homeLayout.forServers(servers.map { it.id }.toSet())
    }
