package net.dexxicon.reader.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toPath

/** issue #619 — Settings › Book Defaults › Dictionary and translation. */
data class LookUpSettings(
    /** The sheet opens as soon as a word is selected, without the menu (owner: off by default). */
    val openOnSelect: Boolean = false,
    /** Wiktionary and Wikipedia may be asked for a word. */
    val online: Boolean = true,
    /**
     * issue #768 — the languages whose dictionary was offered and "Keep using Wiktionary online"
     * chosen instead ("en" too when 2.4.0's English offer was answered that way).
     */
    val wiktionaryFor: Set<String> = emptySet(),
    /** The language translations go into ("de"); null follows the phone. */
    val translateInto: String? = null,
    /** The last language a book in the reader's own language was translated into. */
    val lastOther: String? = null,
)

/** issue #619 — the dictionary and translation settings, in a file of their own. */
class LookUpStore(context: PlatformStorageContext) : BackupPrefsSection {
    private val dataStore: DataStore<Preferences> = dataStoreFor(lookUpFilePath(context))

    /** issue #628 — this file's part of a backup. */
    override val backupName: String = "lookup"

    private fun deviceOnly(name: String): Boolean = false

    override suspend fun exportForBackup(): Map<String, PrefValue> = dataStore.exportPrefs(::deviceOnly)

    override suspend fun importFromBackup(values: Map<String, PrefValue>, replace: Boolean) =
        dataStore.importPrefs(values, replace, ::deviceOnly)

    val settings: Flow<LookUpSettings> = dataStore.data.map { p ->
        LookUpSettings(
            openOnSelect = p[OPEN_ON_SELECT] ?: false,
            online = p[ONLINE] ?: true,
            wiktionaryFor = p[WIKTIONARY_FOR].orEmpty() + if (p[WIKTIONARY_INSTEAD] == true) setOf("en") else emptySet(),
            translateInto = p[TRANSLATE_INTO],
            lastOther = p[LAST_OTHER],
        )
    }.distinctUntilChanged()

    suspend fun setOpenOnSelect(on: Boolean) {
        dataStore.edit { it[OPEN_ON_SELECT] = on }
    }

    suspend fun setOnline(on: Boolean) {
        dataStore.edit { it[ONLINE] = on }
    }

    /** Wiktionary in place of [language]'s dictionary, which also lets it be asked. */
    suspend fun useWiktionaryInstead(language: String) {
        dataStore.edit {
            it[WIKTIONARY_FOR] = it[WIKTIONARY_FOR].orEmpty() + language
            it[ONLINE] = true
        }
    }

    /** Null goes back to following the phone's language. */
    suspend fun setTranslateInto(language: String?) {
        dataStore.edit { if (language == null) it.remove(TRANSLATE_INTO) else it[TRANSLATE_INTO] = language }
    }

    suspend fun setLastOther(language: String) {
        dataStore.edit { it[LAST_OTHER] = language }
    }

    private companion object {
        val OPEN_ON_SELECT = booleanPreferencesKey("open_on_select")
        val ONLINE = booleanPreferencesKey("online")
        /** 2.4.0's answer for English, still read; [WIKTIONARY_FOR] has every language's since. */
        val WIKTIONARY_INSTEAD = booleanPreferencesKey("wiktionary_instead")
        val WIKTIONARY_FOR = stringSetPreferencesKey("wiktionary_for")
        val TRANSLATE_INTO = stringPreferencesKey("translate_into")
        val LAST_OTHER = stringPreferencesKey("last_other")

        /** One DataStore per file per process — see [SyncStateStore]'s doc comment. */
        private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

        private fun dataStoreFor(path: String): DataStore<Preferences> =
            dataStores.getOrPut(path) {
                PreferenceDataStoreFactory.createWithPath(produceFile = { path.toPath() })
            }
    }
}

/** Beside Hardcover's file, in the same folder on each platform. */
internal fun lookUpFilePath(context: PlatformStorageContext): String =
    hardcoverFilePath(context).replace("hardcover.preferences_pb", "lookup.preferences_pb")
