package net.dexxicon.reader.shared.hardcover

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.hardcover.HardcoverErrors
import net.dexxicon.reader.core.datastore.HardcoverSwitch
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverOAuth
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverRedirect
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverSearchHit
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.sso.Pkce

/** "Sign in with Hardcover", step by step. */
sealed interface HardcoverSignIn {
    data object Idle : HardcoverSignIn
    data class Browsing(val url: String, val state: String, val pkce: Pkce) : HardcoverSignIn
    data object Finishing : HardcoverSignIn
    data class Failed(val message: String) : HardcoverSignIn
}

/** A BookOrbit server and who sends its books to Hardcover. */
data class BookOrbitChoice(val server: Server, val appSyncs: Boolean, val asked: Boolean)

/** issue #568 — Settings › Hardcover, the sign-in, and Not found on Hardcover. */
class HardcoverSettingsState(private val container: AppContainer, private val scope: CoroutineScope) {
    val profile = container.hardcoverAccount.profile
    val expired = container.hardcoverAccount.expired
    val run = container.hardcoverSync.run
    val lastSyncAt = container.hardcoverStore.lastSyncAt
    val unmatched = container.hardcoverMatcher.unmatched

    fun switch(which: HardcoverSwitch): Flow<Boolean> = container.hardcoverStore.switch(which)

    fun setSwitch(which: HardcoverSwitch, on: Boolean) {
        scope.launch { container.hardcoverStore.setSwitch(which, on) }
    }

    val bookOrbit: Flow<List<BookOrbitChoice>> = bookOrbitChoices(container)

    fun setBookOrbit(choices: Map<String, Boolean>) {
        scope.launch { choices.forEach { (id, appSyncs) -> container.hardcoverStore.setBookOrbitChoice(id, appSyncs) } }
    }

    var signIn by mutableStateOf<HardcoverSignIn>(HardcoverSignIn.Idle)
        private set

    fun startSignIn() {
        val pkce = Pkce.generate()
        val state = Pkce.generate().nonce
        signIn = HardcoverSignIn.Browsing(HardcoverOAuth.authorizeUrl(state, pkce.challenge), state, pkce)
    }

    fun cancelSignIn() {
        signIn = HardcoverSignIn.Idle
    }

    fun onRedirect(url: String) {
        val browsing = signIn as? HardcoverSignIn.Browsing ?: return
        when (val result = HardcoverOAuth.readRedirect(url, browsing.state)) {
            HardcoverRedirect.Cancelled -> signIn = HardcoverSignIn.Idle
            is HardcoverRedirect.Failed -> signIn = HardcoverSignIn.Failed(result.message)
            is HardcoverRedirect.Code -> {
                signIn = HardcoverSignIn.Finishing
                scope.launch {
                    container.hardcoverAccount.connect(result.code, browsing.pkce.verifier)
                        .onSuccess { signIn = HardcoverSignIn.Idle }
                        .onFailure { signIn = HardcoverSignIn.Failed(HardcoverErrors.describe(it)) }
                }
            }
        }
    }

    fun syncNow() {
        scope.launch { container.hardcoverSyncNow() }
    }

    /** issue #573 — collections copied to Hardcover, for Settings › Hardcover › Lists. */
    val copies = container.hardcoverLists.copies

    suspend fun needsAllowForLists(): Boolean = container.hardcoverLists.needsAllow()

    fun stopCopy(copy: net.dexxicon.reader.core.data.hardcover.HardcoverCopy) {
        scope.launch { container.hardcoverLists.stopCopy(copy.serverId, copy.groupId) }
    }

    var confirmDisconnect by mutableStateOf(false)

    fun disconnect() {
        confirmDisconnect = false
        scope.launch { container.hardcoverAccount.disconnect() }
    }

    // ---- Not found: Find ------------------------------------------------------------------

    var findResults by mutableStateOf<List<HardcoverSearchHit>?>(null)
        private set
    var findError by mutableStateOf<String?>(null)
        private set
    var finding by mutableStateOf(false)
        private set

    fun find(text: String) {
        if (text.isBlank()) return
        finding = true
        findError = null
        scope.launch {
            container.hardcoverAccount.retryNow()
            runCatching { container.hardcoverMatcher.search(text.trim()) }
                .onSuccess { findResults = it }
                .onFailure { if (it is CancellationException) throw it else findError = HardcoverErrors.describe(it) }
            finding = false
        }
    }

    fun clearFind() {
        findResults = null
        findError = null
    }

    fun pick(serverId: String, bookId: String, hit: HardcoverSearchHit) {
        scope.launch {
            container.hardcoverMatcher.pick(serverId, bookId, hit)
            container.hardcoverSync.pushNow(serverId, bookId)
        }
        clearFind()
    }
}

/** Every BookOrbit server, with who sends its books to Hardcover. */
internal fun bookOrbitChoices(container: AppContainer): Flow<List<BookOrbitChoice>> =
    combine(container.serverRepository.servers, container.hardcoverStore.bookOrbitChoices) { servers, choices ->
        servers.filter { it.type == ServerType.BOOKORBIT }.map { server ->
            BookOrbitChoice(server, appSyncs = choices[server.id] == true, asked = server.id in choices)
        }
    }

/** The BookOrbit servers nobody has been asked about yet, while Hardcover is connected. */
internal fun unaskedBookOrbit(container: AppContainer): Flow<List<BookOrbitChoice>> =
    combine(bookOrbitChoices(container), container.hardcoverAccount.profile) { choices, profile ->
        if (profile == null) emptyList() else choices.filterNot { it.asked }
    }.map { it }
