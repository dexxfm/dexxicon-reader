package net.dexxicon.reader.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toPath

/**
 * issues #585, #586, #587 — what the app keeps about one reading site (MyAnimeList, Comic Vine,
 * Metron) apart from its token or key, which live in the credential store: the account as
 * shown in Settings, the switches, the matches and what was last sent. Like [HardcoverStore], a
 * file of its own per site, so disconnecting wipes it in one go.
 *
 * Values are plain strings; `:core:data` decides what goes in them.
 */
class SiteStore(context: PlatformStorageContext, val site: String) {
    private val dataStore: DataStore<Preferences> = dataStoreFor(siteFilePath(context, site))

    /** The signed-in account, as `:core:data` encoded it; null when not connected. */
    val account: Flow<String?> = dataStore.data.map { it[ACCOUNT] }.distinctUntilChanged()

    suspend fun setAccount(value: String?) {
        dataStore.edit { if (value == null) it.remove(ACCOUNT) else it[ACCOUNT] = value }
    }

    /** A switch, by its key; [default] until the user changes it. */
    fun switch(key: String, default: Boolean = true): Flow<Boolean> =
        dataStore.data.map { it[booleanPreferencesKey(SWITCH + key)] ?: default }.distinctUntilChanged()

    suspend fun setSwitch(key: String, on: Boolean) {
        dataStore.edit { it[booleanPreferencesKey(SWITCH + key)] = on }
    }

    /** A named group of records ("match", "pushed", "copy"…): key → record. */
    fun records(kind: String): Flow<Map<String, String>> = dataStore.data.map { prefs ->
        val prefix = "$kind:"
        prefs.asMap().mapNotNull { (k, v) ->
            if (k.name.startsWith(prefix) && v is String) k.name.removePrefix(prefix) to v else null
        }.toMap()
    }.distinctUntilChanged()

    suspend fun record(kind: String, key: String): String? = dataStore.data.first()[stringPreferencesKey("$kind:$key")]

    suspend fun setRecord(kind: String, key: String, value: String?) {
        val name = stringPreferencesKey("$kind:$key")
        dataStore.edit { if (value == null) it.remove(name) else it[name] = value }
    }

    val lastSyncAt: Flow<Long?> = dataStore.data.map { it[LAST_SYNC] }.distinctUntilChanged()

    suspend fun setLastSyncAt(millis: Long) {
        dataStore.edit { it[LAST_SYNC] = millis }
    }

    /** Disconnect: forget everything, switches included. */
    suspend fun clear() {
        dataStore.edit { it.clear() }
    }

    private companion object {
        val ACCOUNT = stringPreferencesKey("account")
        val LAST_SYNC = longPreferencesKey("last_sync_at")
        const val SWITCH = "switch:"

        /** One DataStore per file per process — see [SyncStateStore]'s doc comment. */
        private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

        private fun dataStoreFor(path: String): DataStore<Preferences> =
            dataStores.getOrPut(path) {
                PreferenceDataStoreFactory.createWithPath(produceFile = { path.toPath() })
            }
    }
}

/** Where [site]'s store lives: `<site>.preferences_pb` next to the app's other DataStore files. */
expect fun siteFilePath(context: PlatformStorageContext, site: String): String
