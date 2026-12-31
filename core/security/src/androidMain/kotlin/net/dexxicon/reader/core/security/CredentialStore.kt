package net.dexxicon.reader.core.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import net.dexxicon.reader.core.common.profile.ProfileSpace
import net.dexxicon.reader.core.common.profile.profileNoBackupDir
import javax.inject.Inject
import javax.inject.Singleton

private val Context.credentialDataStore by preferencesDataStore(name = "dexxicon_credentials")

/** One per file, however many [CredentialStore]s use it: DataStore allows no more (issue #937). */
private val profileStores = mutableMapOf<String, DataStore<Preferences>>()

private fun credentialStoreOf(context: Context, profile: String): DataStore<Preferences> {
    if (profile == ProfileSpace.FIRST) return context.credentialDataStore
    return synchronized(profileStores) {
        profileStores.getOrPut(profile) {
            val app = context.applicationContext
            PreferenceDataStoreFactory.create {
                app.profileNoBackupDir(profile).resolve("credentials.preferences_pb")
            }
        }
    }
}

/**
 * Android [actual]: values are AES-GCM encrypted by [CryptoStore] before hitting disk; the
 * DataStore only ever holds ciphertext (unlike the iOS actual, which needs no separate
 * cipher — see the [expect] declaration).
 *
 * Issue #937 — each profile has a file of its own; Hilt's is the running profile's.
 */
@Singleton
actual class CredentialStore(
    context: Context,
    private val cryptoStore: CryptoStore,
    profile: String,
) {
    @Inject
    constructor(@ApplicationContext context: Context, cryptoStore: CryptoStore) :
        this(context, cryptoStore, ProfileSpace.active)

    private val dataStore: DataStore<Preferences> = credentialStoreOf(context, profile)

    actual suspend fun putPassword(serverId: String, password: String) =
        put(passwordKey(serverId), password)

    actual suspend fun getPassword(serverId: String): String? =
        get(passwordKey(serverId))

    actual suspend fun putRefreshToken(serverId: String, token: String) =
        put(refreshKey(serverId), token)

    actual suspend fun getRefreshToken(serverId: String): String? =
        get(refreshKey(serverId))

    actual suspend fun putSession(serverId: String, session: String) =
        put(sessionKey(serverId), session)

    actual suspend fun getSession(serverId: String): String? =
        get(sessionKey(serverId))

    actual suspend fun removeSession(serverId: String) {
        dataStore.edit { it.remove(stringPreferencesKey(sessionKey(serverId))) }
    }

    actual suspend fun putSyncSecret(serverId: String, providerKey: String, secret: String) =
        put(syncKey(serverId, providerKey), secret)

    actual suspend fun getSyncSecret(serverId: String, providerKey: String): String? =
        get(syncKey(serverId, providerKey))

    actual suspend fun clear(serverId: String) {
        dataStore.edit { prefs ->
            prefs.asMap().keys
                .filter { it.name.startsWith("$serverId$DELIMITER") }
                .forEach { prefs.remove(it) }
        }
    }

    private suspend fun put(key: String, value: String) {
        val encrypted = cryptoStore.encrypt(value)
        dataStore.edit { it[stringPreferencesKey(key)] = encrypted }
    }

    private suspend fun get(key: String): String? {
        val encrypted = dataStore.data
            .map { it[stringPreferencesKey(key)] }
            .first() ?: return null
        return runCatching { cryptoStore.decrypt(encrypted) }.getOrNull()
    }

    private fun passwordKey(serverId: String) = "$serverId${DELIMITER}password"
    private fun refreshKey(serverId: String) = "$serverId${DELIMITER}refresh"
    private fun sessionKey(serverId: String) = "$serverId${DELIMITER}session"
    private fun syncKey(serverId: String, providerKey: String) =
        "$serverId${DELIMITER}sync${DELIMITER}$providerKey"

    private companion object {
        const val DELIMITER = "::"
    }
}
