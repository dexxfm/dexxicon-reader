package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import java.lang.reflect.Proxy
import java.security.Provider
import java.security.Security
import java.util.Collections
import kotlin.coroutines.Continuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import net.dexxicon.reader.core.data.auth.TokenManager
import net.dexxicon.reader.core.data.download.DownloadRepository
import net.dexxicon.reader.core.database.dao.BookmarkDao
import net.dexxicon.reader.core.database.dao.HighlightDao
import net.dexxicon.reader.core.database.dao.ReadingProgressDao
import net.dexxicon.reader.core.database.dao.SavedWordDao
import net.dexxicon.reader.core.database.dao.ServerDao
import net.dexxicon.reader.core.database.entity.ServerEntity
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.security.CredentialStore
import net.dexxicon.reader.core.security.CryptoStore
import net.dexxicon.reader.core.serverapi.auth.NativeAuthApi
import net.dexxicon.reader.core.serverapi.auth.NativeAuthClient
import net.dexxicon.reader.core.serverapi.user.NativeUserApi
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** issue #721 — what a server kept outside the database goes when the server does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerRepositoryTest {

    private val client = HttpClient(MockEngine { respondOk() })
    private val secrets = run {
        // Robolectric has no Android key store; nothing here is encrypted, so a plain one does.
        Security.addProvider(object : Provider("AndroidKeyStore", 1.0, "") {
            init { put("KeyStore.AndroidKeyStore", "sun.security.pkcs12.PKCS12KeyStore") }
        })
        CredentialStore(RuntimeEnvironment.getApplication(), CryptoStore())
    }
    private val saved = listOf(server("home"), server("off").copy(enabled = false)).map(ServerEntity::fromDomain)
    private val deleted: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val swept: MutableList<Set<String>> = Collections.synchronizedList(mutableListOf())

    private val repository = ServerRepository(
        serverDao = fake<ServerDao> { if (it == "getAll") saved else Unit },
        credentialStore = secrets,
        tokenManager = TokenManager(NativeAuthClient(NativeAuthApi(client)), secrets),
        nativeUserApi = NativeUserApi(client),
        io = Dispatchers.Unconfined,
        bookmarkDao = fake<BookmarkDao>(),
        highlightDao = fake<HighlightDao>(),
        readingProgressDao = fake<ReadingProgressDao>(),
        savedWordDao = fake<SavedWordDao>(),
        downloadRepository = fake<DownloadRepository>(),
        onDeleted = { deleted += it },
        onSweep = { swept += it },
    )

    @Test
    fun `removing a server clears what else it left`() = runBlocking<Unit> {
        repository.delete("home")

        assertThat(deleted).containsExactly("home")
    }

    @Test
    fun `the sweep keeps every saved server, one that is turned off included`() = runBlocking<Unit> {
        repository.sweepOrphanedData()

        assertThat(swept).containsExactly(setOf("home", "off"))
    }

    private fun server(id: String) =
        Server(id = id, displayName = id, baseUrl = "https://$id.test", type = ServerType.KAVITA, authMode = AuthMode.NATIVE)

    /** Answers every call with [answer] for its name; nothing else here reads what comes back. */
    private inline fun <reified T> fake(crossinline answer: (String) -> Any? = { Unit }): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            answer(method.name).takeIf { args?.lastOrNull() is Continuation<*> || method.returnType == Any::class.java }
        } as T
}
