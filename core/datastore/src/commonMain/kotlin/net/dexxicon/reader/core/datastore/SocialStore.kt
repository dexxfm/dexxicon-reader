package net.dexxicon.reader.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toPath

/**
 * issue #569 — what Social keeps on the device for servers that have no follows of their own
 * (Kavita): the readers you follow on each server, and the readers the app has come across in
 * reviews (a reader who isn't an admin can't list a server's readers, so Friends offers those).
 * Hardcover's follows live on Hardcover and aren't kept here.
 *
 * Keys are "serverId::readerId"; values the reader's name.
 */
class SocialStore internal constructor(private val dataStore: DataStore<Preferences>) : BackupPrefsSection {
    constructor(context: PlatformStorageContext) : this(dataStoreFor(socialFilePath(context)))

    /** issue #628 — this file's part of a backup. */
    override val backupName: String = "social"

    private fun deviceOnly(name: String): Boolean = false

    override suspend fun exportForBackup(): Map<String, PrefValue> = dataStore.exportPrefs(::deviceOnly)

    override suspend fun importFromBackup(values: Map<String, PrefValue>, replace: Boolean) =
        dataStore.importPrefs(values, replace, ::deviceOnly)

    /** "serverId::readerId" → name, for the readers you follow. */
    val following: Flow<Map<String, String>> = prefixed(FOLLOW)

    /** "serverId::readerId" → name, for the readers seen in reviews. */
    val seen: Flow<Map<String, String>> = prefixed(SEEN)

    suspend fun setFollowing(key: String, name: String?) = put(FOLLOW + key, name)

    /** Remembers readers seen in reviews; names already kept are refreshed. */
    suspend fun addSeen(readers: Map<String, String>) {
        if (readers.isEmpty()) return
        dataStore.edit { prefs -> readers.forEach { (key, name) -> prefs[stringPreferencesKey(SEEN + key)] = name } }
    }

    /** issue #576 — the Trending period last picked (a Hardcover duration name), or null. */
    val trendingPeriod: Flow<String?> = dataStore.data.map { it[stringPreferencesKey(TRENDING_PERIOD)] }.distinctUntilChanged()

    suspend fun setTrendingPeriod(value: String) = put(TRENDING_PERIOD, value)

    /** issue #595 — the Trending service last picked ("HARDCOVER", "MYANIMELIST"), or null. */
    val trendingService: Flow<String?> = dataStore.data.map { it[stringPreferencesKey(TRENDING_SERVICE)] }.distinctUntilChanged()

    suspend fun setTrendingService(value: String) = put(TRENDING_SERVICE, value)

    /** issue #595 — MyAnimeList's ranking last picked on Trending (a ranking type name), or null. */
    val malRanking: Flow<String?> = dataStore.data.map { it[stringPreferencesKey(MAL_RANKING)] }.distinctUntilChanged()

    suspend fun setMalRanking(value: String) = put(MAL_RANKING, value)

    /** A server was removed: forget its readers. */
    suspend fun forgetServer(serverId: String) = forgetReaders { it == serverId }

    /**
     * issue #721 — forgets the readers of every server not in [serverIds]: ones left behind by
     * servers removed before the app cleared them, or brought back by an older backup.
     */
    suspend fun keepServers(serverIds: Set<String>) = forgetReaders { it !in serverIds }

    private suspend fun forgetReaders(ofServer: (serverId: String) -> Boolean) {
        dataStore.edit { prefs ->
            prefs.asMap().keys.filter { k ->
                val prefix = listOf(FOLLOW, SEEN).firstOrNull { k.name.startsWith(it) }
                prefix != null && ofServer(k.name.removePrefix(prefix).substringBefore("::"))
            }.forEach { prefs.remove(it) }
        }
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
        const val FOLLOW = "follow:"
        const val SEEN = "seen:"
        const val TRENDING_PERIOD = "trending_period"
        const val TRENDING_SERVICE = "trending_service"
        const val MAL_RANKING = "trending_mal_ranking"

        /** One DataStore per file per process — see [SyncStateStore]'s doc comment. */
        private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

        private fun dataStoreFor(path: String): DataStore<Preferences> =
            dataStores.getOrPut(path) {
                PreferenceDataStoreFactory.createWithPath(produceFile = { path.toPath() })
            }
    }
}

/** Beside Hardcover's file, in the same folder on each platform. */
internal fun socialFilePath(context: PlatformStorageContext): String =
    hardcoverFilePath(context).replace("hardcover.preferences_pb", "social.preferences_pb")
