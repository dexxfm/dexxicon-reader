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
 * issue #568 — everything the app keeps about Hardcover except the tokens (those live in the
 * credential store): the signed-in account, the sync switches, each server's BookOrbit choice,
 * and which Hardcover book each server book was matched to. A file of its own, so it can be
 * wiped in one go on disconnect.
 *
 * Values are plain strings here; `:core:data` decides what goes in them.
 */
class HardcoverStore(context: PlatformStorageContext) {
    private val dataStore: DataStore<Preferences> = dataStoreFor(hardcoverFilePath(context))

    /** The signed-in account, as `:core:data` encoded it; null when not connected. */
    val account: Flow<String?> = dataStore.data.map { it[ACCOUNT] }.distinctUntilChanged()

    suspend fun setAccount(value: String?) {
        dataStore.edit { if (value == null) it.remove(ACCOUNT) else it[ACCOUNT] = value }
    }

    /** A sync switch ([HardcoverSwitch]); every switch starts on. */
    fun switch(which: HardcoverSwitch): Flow<Boolean> =
        dataStore.data.map { it[booleanPreferencesKey(which.key)] ?: true }.distinctUntilChanged()

    suspend fun setSwitch(which: HardcoverSwitch, on: Boolean) {
        dataStore.edit { it[booleanPreferencesKey(which.key)] = on }
    }

    /** serverId → true when the app syncs that BookOrbit server's books itself. A server not in
     *  the map hasn't been asked yet; BookOrbit syncs it (the default choice). */
    val bookOrbitChoices: Flow<Map<String, Boolean>> = dataStore.data.map { prefs ->
        prefs.asMap().mapNotNull { (k, v) ->
            if (k.name.startsWith(BOOKORBIT) && v is Boolean) k.name.removePrefix(BOOKORBIT) to v else null
        }.toMap()
    }.distinctUntilChanged()

    suspend fun setBookOrbitChoice(serverId: String, appSyncs: Boolean) {
        dataStore.edit { it[booleanPreferencesKey(BOOKORBIT + serverId)] = appSyncs }
    }

    /** "serverId::bookId" → the match record. */
    val matches: Flow<Map<String, String>> = prefixed(MATCH)

    suspend fun match(key: String): String? = dataStore.data.first()[stringPreferencesKey(MATCH + key)]

    suspend fun setMatch(key: String, value: String?) = put(MATCH + key, value)

    /** "serverId::bookId" → what was last sent to Hardcover for that book. */
    suspend fun pushed(key: String): String? = dataStore.data.first()[stringPreferencesKey(PUSHED + key)]

    suspend fun setPushed(key: String, value: String?) = put(PUSHED + key, value)

    /** issue #583 — "serverId::bookId" of books whose review you chose not to post to Hardcover:
     *  sync leaves their Hardcover review as it is. */
    suspend fun reviewKeptOff(key: String): Boolean = dataStore.data.first()[booleanPreferencesKey(REVIEW_OFF + key)] == true

    suspend fun setReviewKeptOff(key: String, off: Boolean) {
        dataStore.edit { if (off) it[booleanPreferencesKey(REVIEW_OFF + key)] = true else it.remove(booleanPreferencesKey(REVIEW_OFF + key)) }
    }

    /** issue #573 — server groups copied to Hardcover as lists, by "serverId::groupId" (JSON each). */
    val copies: Flow<Map<String, String>> = prefixed(COPY)

    suspend fun setCopy(key: String, value: String?) = put(COPY + key, value)

    val lastSyncAt: Flow<Long?> = dataStore.data.map { it[LAST_SYNC] }.distinctUntilChanged()

    suspend fun setLastSyncAt(millis: Long) {
        dataStore.edit { it[LAST_SYNC] = millis }
    }

    /** Disconnect: forget everything, switches included. */
    suspend fun clear() {
        dataStore.edit { it.clear() }
    }

    private fun prefixed(prefix: String): Flow<Map<String, String>> = dataStore.data.map { prefs ->
        prefs.asMap().mapNotNull { (k, v) ->
            if (k.name.startsWith(prefix) && v is String) k.name.removePrefix(prefix) to v else null
        }.toMap()
    }.distinctUntilChanged()

    private suspend fun put(name: String, value: String?) {
        dataStore.edit { if (value == null) it.remove(stringPreferencesKey(name)) else it[stringPreferencesKey(name)] = value }
    }

    private companion object {
        val ACCOUNT = stringPreferencesKey("account")
        val LAST_SYNC = longPreferencesKey("last_sync_at")
        const val BOOKORBIT = "bookorbit_app_syncs:"
        const val MATCH = "match:"
        const val PUSHED = "pushed:"
        const val REVIEW_OFF = "review_off:"
        const val COPY = "list_copy:"

        /** One DataStore per file per process — see [SyncStateStore]'s doc comment. */
        private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

        private fun dataStoreFor(path: String): DataStore<Preferences> =
            dataStores.getOrPut(path) {
                PreferenceDataStoreFactory.createWithPath(produceFile = { path.toPath() })
            }
    }
}

/** The switches on Settings › Hardcover. */
enum class HardcoverSwitch(val key: String) {
    STATUS("sync_status"),
    PROGRESS("sync_progress"),
    RATINGS("sync_ratings"),
    FRIENDS_IN_SOCIAL("friends_in_social"),
    REVIEWS_ON_DETAILS("reviews_on_details"),
    GOALS_ON_STATS("goals_on_stats"),

    /** issue #573 — your Hardcover lists under Library › Collections. */
    LISTS_IN_COLLECTIONS("lists_in_collections"),

    /** issue #573 — off once "Not now" is tapped on the card asking to allow lists. */
    ASK_FOR_LISTS("ask_for_lists"),
}

expect fun hardcoverFilePath(context: PlatformStorageContext): String
