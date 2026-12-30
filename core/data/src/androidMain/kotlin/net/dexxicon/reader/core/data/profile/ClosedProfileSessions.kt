package net.dexxicon.reader.core.data.profile

import android.content.Context
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.profile.ProfileSpace
import net.dexxicon.reader.core.data.auth.TokenManager
import net.dexxicon.reader.core.database.databaseFile
import net.dexxicon.reader.core.database.finish
import net.dexxicon.reader.core.database.getDatabaseBuilder
import net.dexxicon.reader.core.network.NoAuthHeaderProvider
import net.dexxicon.reader.core.network.PersistentCookieJar
import net.dexxicon.reader.core.network.createHttpClient
import net.dexxicon.reader.core.security.CredentialStore
import net.dexxicon.reader.core.security.CryptoStore
import net.dexxicon.reader.core.serverapi.auth.NativeAuthApi
import net.dexxicon.reader.core.serverapi.auth.NativeAuthClient
import okhttp3.OkHttpClient

/**
 * issue #937 — keeps the sign-ins of the profiles that aren't open from running out, as
 * `SessionRefreshWorker` does for the open one: a child's profile opened once a month would
 * otherwise ask for its SSO sign-in every time.
 *
 * Each profile gets just enough for that, opened and closed again: its server list, its sign-ins
 * and its cookies. None of it is the open profile's, so nothing here can touch a live session.
 */
class ClosedProfileSessions(private val context: Context, private val profiles: () -> ProfileList) {

    suspend fun refresh() = withContext(Dispatchers.IO) {
        profiles().profiles.map { it.id }.filter { it != ProfileSpace.active }.forEach { id ->
            try {
                refresh(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "A closed profile's sign-ins weren't renewed: ${e.message}")
            }
        }
    }

    private suspend fun refresh(id: String) {
        // Never opened yet: nothing to renew, and no reason to make its files.
        if (!databaseFile(context, id).exists()) return
        val database = getDatabaseBuilder(context, id).finish(Dispatchers.IO)
        try {
            val servers = database.serverDao().getAll().map { it.toDomain() }.filter { it.enabled }
            if (servers.isEmpty()) return
            val crypto = CryptoStore()
            val okHttp = OkHttpClient.Builder().cookieJar(PersistentCookieJar(context, crypto, id)).build()
            createHttpClient(OkHttp.create { preconfigured = okHttp }, NoAuthHeaderProvider).use { http ->
                val tokens = TokenManager(NativeAuthClient(NativeAuthApi(http)), CredentialStore(context, crypto, id))
                servers.forEach { tokens.refreshIfStale(it) }
            }
        } finally {
            database.close()
        }
    }

    private companion object {
        const val TAG = "ClosedProfileSessions"
    }
}
