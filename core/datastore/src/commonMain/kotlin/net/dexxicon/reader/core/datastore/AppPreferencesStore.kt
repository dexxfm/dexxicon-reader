package net.dexxicon.reader.core.datastore

import androidx.datastore.preferences.core.stringSetPreferencesKey
import net.dexxicon.reader.core.model.REVIEW_AFTER_BOOKS
import net.dexxicon.reader.core.model.isReviewDue
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.BookViewMode
import net.dexxicon.reader.core.model.HomeLayout
import net.dexxicon.reader.core.model.stats.StatsCard
import net.dexxicon.reader.core.model.stats.StatsCardOrder
import net.dexxicon.reader.core.model.stats.StatsCardTab
import okio.Path.Companion.toPath

/** issue #613 adds [EINK]: black on white everywhere, for e-ink screens. */
enum class AppTheme(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
    EINK("E-ink"),
}

/** What tapping a book cover does in the per-server catalog and the merged Browse screen.
 * Home's Continue/On Deck shelves always jump straight to the reader regardless of this —
 * they're a separate, deliberate shortcut, not a generic "cover tap." */
enum class CoverTapAction { OPEN_DETAILS, OPEN_BOOK }

/** issue #567 — the hashtags a shared post gets until the user changes them. */
const val DEFAULT_SHARE_HASHTAGS = "#mybooks #readingupdate"

/**
 * issue #557 — the first-open welcome and the tour.
 *
 * [welcomeDone] is null until the app has decided what a first open shows (the welcome for a new
 * user, the tour offer for one updating), and true once that's been answered. [tourOn] is the
 * Settings switch; [tourSeen] holds the screens whose tip has been shown.
 */
data class TourPrefs(
    val welcomeDone: Boolean? = null,
    val tourOn: Boolean = false,
    val tourSeen: Set<String> = emptySet(),
)

/** 10 GB — the out-of-the-box cap on downloaded media. */
const val DEFAULT_DOWNLOAD_LIMIT_BYTES: Long = 10L * 1024 * 1024 * 1024

data class AppPreferences(
    val theme: AppTheme = AppTheme.SYSTEM,
    val downloadsWifiOnly: Boolean = false,
    /**
     * issue #616 — a WebDAV server's book details (title, author, cover) are read from inside the
     * files on Wi-Fi only, unless this is on.
     */
    val bookDetailsOnMobileData: Boolean = false,
    /** Cap on total downloaded-media size; null = no limit. */
    val downloadLimitBytes: Long? = DEFAULT_DOWNLOAD_LIMIT_BYTES,
    /** The layout new lists start with, chosen in Settings. */
    val bookViewDefault: BookViewMode = BookViewMode.GRID,
    /** Browse's current layout — its own toggle, falls back to [bookViewDefault]. */
    val browseView: BookViewMode = BookViewMode.GRID,
    /** A server catalog's current layout — its own toggle, falls back to [bookViewDefault]. */
    val catalogView: BookViewMode = BookViewMode.GRID,
    /** The sort order new lists start with, chosen in Settings (issue #218). */
    val bookSortDefault: BookSort = BookSort.RECENT,
    /** Browse's current sort — its own choice, falls back to [bookSortDefault]. */
    val browseSort: BookSort = BookSort.RECENT,
    /** A server catalog's current sort — its own choice, falls back to [bookSortDefault]. */
    val catalogSort: BookSort = BookSort.RECENT,
    /** issue #543 — the OPDS catalogs browsed by their own folders rather than as one list. */
    val folderViewServers: Set<String> = emptySet(),
    /** What tapping a cover does in the catalog / Browse screens. */
    val coverTapAction: CoverTapAction = CoverTapAction.OPEN_DETAILS,
    /** Colour-coded file-type tag on covers (issue #252). */
    val showFormatBadges: Boolean = true,
    /** A book's series number on its cover (issue #257). Off by default — opt-in. */
    val showSeriesNumbers: Boolean = false,
    /** Order and visibility of Home's shelves (issue #255). */
    val homeLayout: HomeLayout = HomeLayout(),
    /** issue #259 — where Book Detail's "save a copy" button puts book files: a folder the
     *  user picked (on Android, a persisted Storage Access Framework tree URI), or null for the
     *  device's Downloads folder. [saveCopiesFolderName] is its display name. */
    val saveCopiesFolderUri: String? = null,
    val saveCopiesFolderName: String? = null,
    /** issue #534 — report reading and listening sessions to BookOrbit and Grimmory. On by default. */
    val sendReadingTime: Boolean = true,
)

/**
 * Phase 4 Stage D (issue #133) — moved to commonMain so `shared/library/LibraryState` can
 * read `browseView`/`coverTapAction` directly (and `AppContainer` can build it for
 * `AndroidDownloadRepository`, which already took one). `@Inject`/`@Singleton` dropped, same
 * as every other Stage B1/C conversion; the previous Android-only `Context.preferencesDataStore`
 * delegate is replaced with [appPreferencesFilePath] (expect, one `actual` per platform) plus
 * the same [dataStoreFor] memoization [SyncStateStore] uses.
 *
 * That memoization matters more here than it first looks: the old `Context.preferencesDataStore`
 * delegate had its *own* built-in per-`Context` instance cache, so constructing this class
 * twice (once from `:app`'s Hilt graph, once from `:shared`'s `AppContainer`) was accidentally
 * safe. `PreferenceDataStoreFactory.createWithPath` has no such cache — without memoizing by
 * resolved path here, this class would hit the exact crash Stage C's `SyncStateStore` did
 * (`IllegalStateException`: two `DataStore<Preferences>` instances open on the same file).
 *
 * [appPreferencesFilePath]'s Android `actual` deliberately reproduces
 * `Context.preferencesDataStore("app_prefs")`'s original file location
 * (`filesDir/datastore/app_prefs.preferences_pb`) rather than [SyncStateStore]'s flatter
 * `filesDir/sync_state.preferences_pb` convention — this file holds real, already-populated
 * user preferences (theme, download limits, view mode), and getting the path wrong would
 * silently reset them all to defaults on upgrade.
 */
class AppPreferencesStore internal constructor(private val dataStore: DataStore<Preferences>) : BackupPrefsSection {
    constructor(context: PlatformStorageContext) : this(dataStoreFor(appPreferencesFilePath(context)))

    /** issue #628 — this file's part of a backup. */
    override val backupName: String = "app"

    private fun deviceOnly(name: String): Boolean = name.startsWith("review_") || name.startsWith("save_copies_folder_") || name == "eink_device_checked" || name == "comic_ends_corrected" || name == "cover_shapes"

    override suspend fun exportForBackup(): Map<String, PrefValue> = dataStore.exportPrefs(::deviceOnly)

    override suspend fun importFromBackup(values: Map<String, PrefValue>, replace: Boolean) =
        dataStore.importPrefs(values, replace, ::deviceOnly)

    /**
     * issue #408 — counts [bookKey] towards the rating request: how many different books have
     * been opened (no more are kept than the request needs), and when the first one was.
     */
    suspend fun noteBookOpened(bookKey: String, now: Long) {
        dataStore.edit {
            val books = it[Keys.REVIEW_BOOKS].orEmpty()
            if (books.size < REVIEW_AFTER_BOOKS) it[Keys.REVIEW_BOOKS] = books + bookKey
            if (it[Keys.REVIEW_FIRST_OPENED_AT] == null) it[Keys.REVIEW_FIRST_OPENED_AT] = now
        }
    }

    /** True when a rating request is due, recording that it has now been made. */
    suspend fun takeReviewRequest(now: Long): Boolean {
        var due = false
        dataStore.edit {
            due = isReviewDue(
                booksOpened = it[Keys.REVIEW_BOOKS].orEmpty().size,
                firstOpenedAt = it[Keys.REVIEW_FIRST_OPENED_AT] ?: 0L,
                askedAt = it[Keys.REVIEW_ASKED_AT] ?: 0L,
                now = now,
            )
            if (due) it[Keys.REVIEW_ASKED_AT] = now
        }
        return due
    }

    private object Keys {
        val REVIEW_BOOKS = stringSetPreferencesKey("review_books_opened")
        val REVIEW_FIRST_OPENED_AT = longPreferencesKey("review_first_opened_at")
        val REVIEW_ASKED_AT = longPreferencesKey("review_asked_at")
        val THEME = stringPreferencesKey("theme")
        val WIFI_ONLY = booleanPreferencesKey("downloads_wifi_only")
        val DETAILS_ON_MOBILE_DATA = booleanPreferencesKey("book_details_on_mobile_data")
        val DOWNLOAD_LIMIT = longPreferencesKey("download_limit_bytes")
        val BOOK_VIEW_DEFAULT = stringPreferencesKey("book_view")
        val BROWSE_VIEW = stringPreferencesKey("book_view_browse")
        val CATALOG_VIEW = stringPreferencesKey("book_view_catalog")
        val BOOK_SORT_DEFAULT = stringPreferencesKey("book_sort")
        val BROWSE_SORT = stringPreferencesKey("book_sort_browse")
        val CATALOG_SORT = stringPreferencesKey("book_sort_catalog")
        val FOLDER_VIEW_SERVERS = stringSetPreferencesKey("catalog_folder_view_servers")
        val COVER_TAP_ACTION = stringPreferencesKey("cover_tap_action")
        val SHOW_FORMAT_BADGES = booleanPreferencesKey("show_format_badges")
        val SHOW_SERIES_NUMBERS = booleanPreferencesKey("show_series_numbers")
        val HOME_LAYOUT = stringPreferencesKey("home_layout")
        val STATS_LAYOUT_ME = stringPreferencesKey("stats_layout_me")
        val STATS_LAYOUT_SERVER = stringPreferencesKey("stats_layout_server")
        val STATS_CARDS_SEEN = stringSetPreferencesKey("stats_cards_seen")
        val SAVE_COPIES_FOLDER_URI = stringPreferencesKey("save_copies_folder_uri")
        val SAVE_COPIES_FOLDER_NAME = stringPreferencesKey("save_copies_folder_name")
        val COVER_SHAPES = stringPreferencesKey("cover_shapes")
        val SEND_READING_TIME = booleanPreferencesKey("send_reading_time")
        val WELCOME_DONE = booleanPreferencesKey("welcome_done")
        val TOUR_ON = booleanPreferencesKey("tour_on")
        val TOUR_SEEN = stringSetPreferencesKey("tour_seen")
        val SHARE_HASHTAGS = stringPreferencesKey("share_hashtags")
        val EINK_DEVICE_CHECKED = booleanPreferencesKey("eink_device_checked")
        val COMIC_ENDS_CORRECTED = booleanPreferencesKey("comic_ends_corrected")
        val PEEK_BOOKS = stringSetPreferencesKey("peek_books")
        val BOOK_FORMATS = stringSetPreferencesKey("book_formats")
    }

    /**
     * issue #822 — the books set to Peek on their page ("serverId::bookId"): they open without
     * saving the place or sending progress. A book not in the set tracks, as every book did before.
     */
    val peekBooks: Flow<Set<String>> = dataStore.data.map { it[Keys.PEEK_BOOKS].orEmpty() }.distinctUntilChanged()

    /** issue #822 — puts [books] on Peek, or back on Track. */
    suspend fun setPeek(books: Collection<String>, peek: Boolean) {
        dataStore.edit {
            val now = it[Keys.PEEK_BOOKS].orEmpty()
            val next = if (peek) now + books else now - books.toSet()
            if (next.isEmpty()) it.remove(Keys.PEEK_BOOKS) else it[Keys.PEEK_BOOKS] = next
        }
    }

    /**
     * issue #932 — the format picked for each book that has several, as that format's
     * "serverId::bookId". A book without a pick isn't in the set.
     */
    val bookFormats: Flow<Set<String>> = dataStore.data.map { it[Keys.BOOK_FORMATS].orEmpty() }.distinctUntilChanged()

    /** issue #932 — keeps [key] as its book's pick, in place of any other [sameBook] one. */
    suspend fun setBookFormat(key: String, sameBook: (String) -> Boolean) {
        dataStore.edit { it[Keys.BOOK_FORMATS] = it[Keys.BOOK_FORMATS].orEmpty().filterNot(sameBook).toSet() + key }
    }

    /**
     * issue #613 — true once only: the first time it's asked, and only while the theme is
     * still the default (System). The app asks it on an e-ink device to turn E-ink on once,
     * without ever overriding a theme the user picked.
     */
    suspend fun takeEinkDeviceCheck(): Boolean {
        var first = false
        dataStore.edit { p ->
            if (p[Keys.EINK_DEVICE_CHECKED] != true) {
                p[Keys.EINK_DEVICE_CHECKED] = true
                first = (p[Keys.THEME] ?: AppTheme.SYSTEM.name) == AppTheme.SYSTEM.name
            }
        }
        return first
    }

    /** issue #656 — the one-time correction of old comic places has been done on this device. */
    suspend fun comicEndsCorrected(): Boolean = dataStore.data.first()[Keys.COMIC_ENDS_CORRECTED] == true

    suspend fun setComicEndsCorrected() {
        dataStore.edit { it[Keys.COMIC_ENDS_CORRECTED] = true }
    }

    /** issue #557 — the welcome and the tour. */
    val tour: Flow<TourPrefs> = dataStore.data.map { p ->
        TourPrefs(
            welcomeDone = p[Keys.WELCOME_DONE],
            tourOn = p[Keys.TOUR_ON] ?: false,
            tourSeen = p[Keys.TOUR_SEEN].orEmpty(),
        )
    }

    /** issue #557 — the welcome (or, for an existing user, the tour offer) has been answered. */
    suspend fun setWelcomeDone() {
        dataStore.edit { it[Keys.WELCOME_DONE] = true }
    }

    /** issue #557 — the tour switch. Turning it on shows every screen's tip again. */
    suspend fun setTourOn(on: Boolean) {
        dataStore.edit {
            it[Keys.TOUR_ON] = on
            if (on) it.remove(Keys.TOUR_SEEN)
        }
    }

    /**
     * issue #567 — the hashtags added to every shared post, as typed (space-separated). Never
     * set means [DEFAULT_SHARE_HASHTAGS]; an empty string means none.
     */
    val shareHashtags: Flow<String> = dataStore.data.map { it[Keys.SHARE_HASHTAGS] ?: DEFAULT_SHARE_HASHTAGS }

    suspend fun setShareHashtags(tags: String) {
        dataStore.edit { it[Keys.SHARE_HASHTAGS] = tags }
    }

    /** issue #567 — back to [DEFAULT_SHARE_HASHTAGS]. */
    suspend fun resetShareHashtags() {
        dataStore.edit { it.remove(Keys.SHARE_HASHTAGS) }
    }

    /** issue #557 — [screen]'s tip has been shown, so it doesn't show again. */
    suspend fun markTourSeen(screen: String) {
        dataStore.edit { it[Keys.TOUR_SEEN] = it[Keys.TOUR_SEEN].orEmpty() + screen }
    }

    /** Cover shapes (width / height) the servers have declared, by cover URL, so Home can draw
     *  a book's cover in its declared frame before anything has re-fetched it. */
    val coverShapes: Flow<Map<String, Float>> = dataStore.data.map { p -> decodeCoverShapes(p[Keys.COVER_SHAPES]) }

    private fun decodeCoverShapes(raw: String?): Map<String, Float> = buildMap {
        raw?.lineSequence()?.forEach { line ->
            val tab = line.lastIndexOf('\t')
            val ratio = if (tab > 0) line.substring(tab + 1).toFloatOrNull() else null
            if (ratio != null) put(line.substring(0, tab), ratio)
        }
    }

    /** Merges [shapes] into the saved ones; the newest entries survive the size cap. */
    suspend fun addCoverShapes(shapes: Map<String, Float>) {
        if (shapes.isEmpty()) return
        dataStore.edit { p ->
            val merged = LinkedHashMap(decodeCoverShapes(p[Keys.COVER_SHAPES]))
            if (merged.entries.containsAll(shapes.entries)) return@edit
            for ((url, ratio) in shapes) {
                merged.remove(url)
                merged[url] = ratio
            }
            p[Keys.COVER_SHAPES] = merged.entries.toList().takeLast(MAX_COVER_SHAPES)
                .joinToString("\n") { "${it.key}\t${it.value}" }
        }
    }

    val preferences: Flow<AppPreferences> = dataStore.data.map { p ->
        val default = p.mode(Keys.BOOK_VIEW_DEFAULT) ?: BookViewMode.GRID
        val sortDefault = p.sort(Keys.BOOK_SORT_DEFAULT) ?: BookSort.RECENT
        AppPreferences(
            theme = p[Keys.THEME]?.let { runCatching { AppTheme.valueOf(it) }.getOrNull() }
                ?: AppTheme.SYSTEM,
            downloadsWifiOnly = p[Keys.WIFI_ONLY] ?: false,
            bookDetailsOnMobileData = p[Keys.DETAILS_ON_MOBILE_DATA] ?: false,
            // Absent = default cap; a stored value <= 0 = "no limit".
            downloadLimitBytes = if (p.contains(Keys.DOWNLOAD_LIMIT)) {
                p[Keys.DOWNLOAD_LIMIT]?.takeIf { it > 0L }
            } else {
                DEFAULT_DOWNLOAD_LIMIT_BYTES
            },
            bookViewDefault = default,
            browseView = p.mode(Keys.BROWSE_VIEW) ?: default,
            catalogView = p.mode(Keys.CATALOG_VIEW) ?: default,
            bookSortDefault = sortDefault,
            browseSort = p.sort(Keys.BROWSE_SORT) ?: sortDefault,
            catalogSort = p.sort(Keys.CATALOG_SORT) ?: sortDefault,
            folderViewServers = p[Keys.FOLDER_VIEW_SERVERS].orEmpty(),
            coverTapAction = p[Keys.COVER_TAP_ACTION]
                ?.let { runCatching { CoverTapAction.valueOf(it) }.getOrNull() }
                ?: CoverTapAction.OPEN_DETAILS,
            showFormatBadges = p[Keys.SHOW_FORMAT_BADGES] ?: true,
            showSeriesNumbers = p[Keys.SHOW_SERIES_NUMBERS] ?: false,
            homeLayout = HomeLayout.decode(p[Keys.HOME_LAYOUT]),
            saveCopiesFolderUri = p[Keys.SAVE_COPIES_FOLDER_URI],
            saveCopiesFolderName = p[Keys.SAVE_COPIES_FOLDER_NAME],
            sendReadingTime = p[Keys.SEND_READING_TIME] ?: true,
        )
    }

    private fun Preferences.mode(key: Preferences.Key<String>): BookViewMode? =
        this[key]?.let { runCatching { BookViewMode.valueOf(it) }.getOrNull() }

    private fun Preferences.sort(key: Preferences.Key<String>): BookSort? =
        this[key]?.let { runCatching { BookSort.valueOf(it) }.getOrNull() }

    suspend fun setTheme(theme: AppTheme) {
        dataStore.edit { it[Keys.THEME] = theme.name }
    }

    /** issue #534 — "Send reading time". */
    val sendReadingTime: Flow<Boolean> = dataStore.data.map { it[Keys.SEND_READING_TIME] ?: true }

    suspend fun setSendReadingTime(enabled: Boolean) {
        dataStore.edit { it[Keys.SEND_READING_TIME] = enabled }
    }

    suspend fun setDownloadsWifiOnly(enabled: Boolean) {
        dataStore.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    /** issue #616 */
    suspend fun setBookDetailsOnMobileData(enabled: Boolean) {
        dataStore.edit { it[Keys.DETAILS_ON_MOBILE_DATA] = enabled }
    }


    /** [bytes] null or <= 0 removes the cap. */
    suspend fun setDownloadLimit(bytes: Long?) {
        dataStore.edit { it[Keys.DOWNLOAD_LIMIT] = bytes?.coerceAtLeast(0L) ?: 0L }
    }

    /** Change the Settings default and snap every screen's current layout back to it. */
    suspend fun setBookViewDefault(mode: BookViewMode) {
        dataStore.edit {
            it[Keys.BOOK_VIEW_DEFAULT] = mode.name
            it.remove(Keys.BROWSE_VIEW)
            it.remove(Keys.CATALOG_VIEW)
        }
    }

    /** Browse's own layout toggle — leaves the Settings default alone. */
    suspend fun setBrowseView(mode: BookViewMode) {
        dataStore.edit { it[Keys.BROWSE_VIEW] = mode.name }
    }

    /** A server catalog's own layout toggle — leaves the Settings default alone. */
    suspend fun setCatalogView(mode: BookViewMode) {
        dataStore.edit { it[Keys.CATALOG_VIEW] = mode.name }
    }

    /** issue #543 — browse [serverId]'s catalog by its folders, or as one list. */
    suspend fun setFolderView(serverId: String, on: Boolean) {
        dataStore.edit {
            val servers = it[Keys.FOLDER_VIEW_SERVERS].orEmpty()
            it[Keys.FOLDER_VIEW_SERVERS] = if (on) servers + serverId else servers - serverId
        }
    }

    /** Change the Settings default and snap every screen's current sort back to it. */
    suspend fun setBookSortDefault(sort: BookSort) {
        dataStore.edit {
            it[Keys.BOOK_SORT_DEFAULT] = sort.name
            it.remove(Keys.BROWSE_SORT)
            it.remove(Keys.CATALOG_SORT)
        }
    }

    /** Browse's own sort choice — leaves the Settings default alone. */
    suspend fun setBrowseSort(sort: BookSort) {
        dataStore.edit { it[Keys.BROWSE_SORT] = sort.name }
    }

    /** A server catalog's own sort choice — leaves the Settings default alone. */
    suspend fun setCatalogSort(sort: BookSort) {
        dataStore.edit { it[Keys.CATALOG_SORT] = sort.name }
    }

    suspend fun setCoverTapAction(action: CoverTapAction) {
        dataStore.edit { it[Keys.COVER_TAP_ACTION] = action.name }
    }

    suspend fun setShowFormatBadges(show: Boolean) {
        dataStore.edit { it[Keys.SHOW_FORMAT_BADGES] = show }
    }

    suspend fun setShowSeriesNumbers(show: Boolean) {
        dataStore.edit { it[Keys.SHOW_SERIES_NUMBERS] = show }
    }

    suspend fun setHomeLayout(layout: HomeLayout) {
        dataStore.edit { it[Keys.HOME_LAYOUT] = layout.encode() }
    }

    /** issue #800 — Arrange Stats: one tab's cards, in order, with the switched-off ones. */
    fun statsLayout(tab: StatsCardTab): Flow<StatsCardOrder> =
        dataStore.data.map { StatsCardOrder.decode(tab, it[statsLayoutKey(tab)]) }.distinctUntilChanged()

    suspend fun setStatsLayout(layout: StatsCardOrder) {
        dataStore.edit { it[statsLayoutKey(layout.tab)] = layout.encode() }
    }

    /** issue #800 — the cards Arrange Stats has shown; any other card is marked NEW there. */
    val statsCardsSeen: Flow<Set<StatsCard>> = dataStore.data.map { p ->
        StatsCard.BEFORE_ARRANGING + p[Keys.STATS_CARDS_SEEN].orEmpty().mapNotNull { name -> StatsCard.entries.firstOrNull { it.name == name } }
    }.distinctUntilChanged()

    suspend fun markStatsCardsSeen(cards: Collection<StatsCard>) {
        dataStore.edit { it[Keys.STATS_CARDS_SEEN] = it[Keys.STATS_CARDS_SEEN].orEmpty() + cards.map { c -> c.name } }
    }

    private fun statsLayoutKey(tab: StatsCardTab) = when (tab) {
        StatsCardTab.ME -> Keys.STATS_LAYOUT_ME
        StatsCardTab.SERVER -> Keys.STATS_LAYOUT_SERVER
    }

    /** issue #259 — a null [uri] goes back to the Downloads folder. */
    suspend fun setSaveCopiesFolder(uri: String?, name: String?) {
        dataStore.edit {
            if (uri == null) {
                it.remove(Keys.SAVE_COPIES_FOLDER_URI)
                it.remove(Keys.SAVE_COPIES_FOLDER_NAME)
            } else {
                it[Keys.SAVE_COPIES_FOLDER_URI] = uri
                if (name != null) it[Keys.SAVE_COPIES_FOLDER_NAME] = name else it.remove(Keys.SAVE_COPIES_FOLDER_NAME)
            }
        }
    }

    private companion object {
        const val MAX_COVER_SHAPES = 5000
        /** Same reasoning as [SyncStateStore]'s own `dataStores` cache — duplicated rather
         * than shared, since two call sites don't justify a shared abstraction. */
        private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

        private fun dataStoreFor(path: String): DataStore<Preferences> =
            dataStores.getOrPut(path) {
                PreferenceDataStoreFactory.createWithPath(produceFile = { path.toPath() })
            }
    }
}

/** Opaque per-platform handle [appPreferencesFilePath] needs to locate the preferences file —
 * see [PlatformStorageContext] (shared with [SyncStateStore]). */
expect fun appPreferencesFilePath(context: PlatformStorageContext): String
