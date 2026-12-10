package net.dexxicon.reader.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toPath

/** issue #583 — the shelves What's next can show, in their default order. */
enum class WhatsNextShelf(val key: String) {
    SERIES("series"),
    SIMILAR("similar"),
    GENRE("genre"),
    AUTHOR("author"),

    /** issue #608 — manga drawn by someone other than the writer, from AniList; off by default. */
    ARTIST("artist"),
    ;

    companion object {
        fun fromKey(key: String): WhatsNextShelf? = entries.firstOrNull { it.key == key }
    }
}

/** issue #608 — where manga suggestions come from. */
enum class MangaSource(val key: String) {
    /** Both sites in one shelf, each series once; series on both lists first. */
    COMBINED("combined"),

    /** Only the site with the most votes for this series. */
    BEST_MATCH("best"),
    MYANIMELIST("mal"),
    ANILIST("anilist"),
    ;

    companion object {
        fun fromKey(key: String?): MangaSource = entries.firstOrNull { it.key == key } ?: COMBINED
    }
}

/**
 * issue #583 — how What's next is set up: one setup for books and audiobooks (owner,
 * 2026-12-07). [shelves] is every shelf in the order shown; [shown] the ones switched on.
 */
data class WhatsNextSetup(
    val shelves: List<WhatsNextShelf> = WhatsNextShelf.entries,
    val shown: Set<WhatsNextShelf> = setOf(WhatsNextShelf.SERIES, WhatsNextShelf.SIMILAR, WhatsNextShelf.GENRE),
    /** Leave out books read on your servers or on Hardcover. */
    val hideRead: Boolean = true,
    /** Only books on your servers. */
    val onlyMine: Boolean = false,
    /** After an audiobook, audiobooks first in every shelf. */
    val audiobooksFirst: Boolean = true,
    val perShelf: Int = DEFAULT_PER_SHELF,
    /** issue #608 — where Like this, More in the genre and More by come from after a manga. */
    val mangaSource: MangaSource = MangaSource.COMBINED,
    /** issue #608 — manga after manga, comics after comics, books after books. */
    val sameKindOnly: Boolean = true,
) {
    /** The shelves to show, in order. */
    val visible: List<WhatsNextShelf> get() = shelves.filter { it in shown }

    companion object {
        const val DEFAULT_PER_SHELF = 10
        val PER_SHELF_CHOICES = listOf(5, 10, 20)
    }
}

/** issue #583 — what happens when you finish a book or an audiobook. */
data class EndOfBookSettings(
    val reviewBooks: Boolean = true,
    val reviewAudiobooks: Boolean = true,
    val whatsNextBooks: Boolean = true,
    val whatsNextAudiobooks: Boolean = true,
    val whatsNext: WhatsNextSetup = WhatsNextSetup(),
)

/**
 * issue #583 — the end-of-book switches (Settings › Books and Settings › Audiobooks, kept
 * apart) and the What's next setup, in a file of their own.
 */
class EndOfBookStore(context: PlatformStorageContext) : BackupPrefsSection {
    private val dataStore: DataStore<Preferences> = dataStoreFor(endOfBookFilePath(context))

    /** issue #628 — this file's part of a backup. */
    override val backupName: String = "end_of_book"

    private fun deviceOnly(name: String): Boolean = false

    override suspend fun exportForBackup(): Map<String, PrefValue> = dataStore.exportPrefs(::deviceOnly)

    override suspend fun importFromBackup(values: Map<String, PrefValue>, replace: Boolean) =
        dataStore.importPrefs(values, replace, ::deviceOnly)

    val settings: Flow<EndOfBookSettings> = dataStore.data.map { p ->
        val order = p[ORDER]?.split(',')?.mapNotNull(WhatsNextShelf::fromKey).orEmpty()
        val shelves = (order + WhatsNextShelf.entries).distinct()
        val shown = p[SHOWN]?.split(',')?.mapNotNull(WhatsNextShelf::fromKey)?.toSet()
        EndOfBookSettings(
            reviewBooks = p[REVIEW_BOOKS] ?: true,
            reviewAudiobooks = p[REVIEW_AUDIOBOOKS] ?: true,
            whatsNextBooks = p[NEXT_BOOKS] ?: true,
            whatsNextAudiobooks = p[NEXT_AUDIOBOOKS] ?: true,
            whatsNext = WhatsNextSetup(
                shelves = shelves,
                shown = shown ?: WhatsNextSetup().shown,
                hideRead = p[HIDE_READ] ?: true,
                onlyMine = p[ONLY_MINE] ?: false,
                audiobooksFirst = p[AUDIOBOOKS_FIRST] ?: true,
                perShelf = p[PER_SHELF]?.takeIf { it > 0 } ?: WhatsNextSetup.DEFAULT_PER_SHELF,
                mangaSource = MangaSource.fromKey(p[MANGA_SOURCE]),
                sameKindOnly = p[SAME_KIND_ONLY] ?: true,
            ),
        )
    }.distinctUntilChanged()

    suspend fun setReview(audiobooks: Boolean, on: Boolean) {
        dataStore.edit { it[if (audiobooks) REVIEW_AUDIOBOOKS else REVIEW_BOOKS] = on }
    }

    suspend fun setWhatsNext(audiobooks: Boolean, on: Boolean) {
        dataStore.edit { it[if (audiobooks) NEXT_AUDIOBOOKS else NEXT_BOOKS] = on }
    }

    suspend fun setWhatsNextSetup(setup: WhatsNextSetup) {
        dataStore.edit {
            it[ORDER] = setup.shelves.joinToString(",") { s -> s.key }
            it[SHOWN] = setup.shown.joinToString(",") { s -> s.key }
            it[HIDE_READ] = setup.hideRead
            it[ONLY_MINE] = setup.onlyMine
            it[AUDIOBOOKS_FIRST] = setup.audiobooksFirst
            it[PER_SHELF] = setup.perShelf
            it[MANGA_SOURCE] = setup.mangaSource.key
            it[SAME_KIND_ONLY] = setup.sameKindOnly
        }
    }

    private companion object {
        val REVIEW_BOOKS = booleanPreferencesKey("review_books")
        val REVIEW_AUDIOBOOKS = booleanPreferencesKey("review_audiobooks")
        val NEXT_BOOKS = booleanPreferencesKey("whats_next_books")
        val NEXT_AUDIOBOOKS = booleanPreferencesKey("whats_next_audiobooks")
        val ORDER = stringPreferencesKey("whats_next_order")
        val SHOWN = stringPreferencesKey("whats_next_shown")
        val HIDE_READ = booleanPreferencesKey("whats_next_hide_read")
        val ONLY_MINE = booleanPreferencesKey("whats_next_only_mine")
        val AUDIOBOOKS_FIRST = booleanPreferencesKey("whats_next_audiobooks_first")
        val PER_SHELF = intPreferencesKey("whats_next_per_shelf")
        val MANGA_SOURCE = stringPreferencesKey("whats_next_manga_source")
        val SAME_KIND_ONLY = booleanPreferencesKey("whats_next_same_kind_only")

        /** One DataStore per file per process — see [SyncStateStore]'s doc comment. */
        private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

        private fun dataStoreFor(path: String): DataStore<Preferences> =
            dataStores.getOrPut(path) {
                PreferenceDataStoreFactory.createWithPath(produceFile = { path.toPath() })
            }
    }
}

/** Beside Hardcover's file, in the same folder on each platform. */
internal fun endOfBookFilePath(context: PlatformStorageContext): String =
    hardcoverFilePath(context).replace("hardcover.preferences_pb", "end_of_book.preferences_pb")
