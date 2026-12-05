package net.dexxicon.reader.shared.servers

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.network.HostHealth
import net.dexxicon.reader.shared.home.relativeTime

/**
 * Backs the servers list's two extras (issue #92) — both already commonMain since Phase 1 and
 * already used by the native app's `feature/settings/ServerListViewModel`, just never wired
 * into `:shared`: the signed-in account per server ([ServerRepository.signedInAs]) and
 * reordering ([ServerRepository.reorder]). No `:core` changes needed, same as #90.
 *
 * Reordering here is plain up/down, not the native Settings screen's long-press drag gesture
 * (`detectDragGesturesAfterLongPress` + manual offset math) — deliberately simpler, same call
 * as tap-confirm-delete over swipe (#72) or explicit search over per-keystroke (#80): custom
 * gesture code is exactly the kind of thing worth avoiding right before a run of PRs that
 * won't get an `ios-ci` check in between.
 */
class ServersState(
    private val serverRepository: ServerRepository,
    private val scope: CoroutineScope,
    /** issue #544 — Turn on tests first; null turns on at once (as before #544). */
    private val serverCheck: ServerCheck? = null,
) {
    /** serverId -> the account the app is signed in as there ("me" endpoint), when known. */
    var accounts: Map<String, String> by mutableStateOf(emptyMap())
        private set

    init {
        scope.launch {
            serverRepository.servers.collectLatest { list ->
                accounts = list.mapNotNull { server ->
                    serverRepository.signedInAs(server)?.let { server.id to it }
                }.toMap()
            }
        }
    }

    /** issue #507 — turn a server off (kept, but not browsed or synced) or on again. */
    fun setEnabled(id: String, enabled: Boolean) {
        scope.launch { serverRepository.setEnabled(id, enabled) }
    }

    /** issue #544 — the server whose Turn on test is running, if any. */
    var testingId: String? by mutableStateOf(null)
        private set

    /**
     * issue #544 — Turn on tests the connection first: the server is turned on only if it
     * answers; otherwise it stays off with the new error and test time on its row. [onDone]
     * gets whether it's now on.
     */
    fun turnOn(server: Server, onDone: (connected: Boolean) -> Unit) {
        val check = serverCheck ?: run { setEnabled(server.id, true); onDone(true); return }
        if (testingId != null) return
        testingId = server.id
        scope.launch {
            // The user asked to try again: don't fail fast on an earlier failure (#507).
            hostOf(server.baseUrl)?.let(HostHealth.shared::markUp)
            val connected = when (val result = check.check(server)) {
                is ServerCheck.Result.Connected -> {
                    serverRepository.save(
                        result.server.copy(enabled = true, lastError = null, lastTestedAt = currentTimeMillis()),
                        password = null,
                    )
                    true
                }
                is ServerCheck.Result.Failed -> {
                    serverRepository.recordTest(server.id, result.message)
                    false
                }
            }
            testingId = null
            onDone(connected)
        }
    }

    private fun hostOf(url: String): String? =
        url.substringAfter("://", "").substringBefore('/').substringBefore(':').takeIf { it.isNotBlank() }

    fun moveUp(servers: List<Server>, id: String) = move(servers, id, -1)
    fun moveDown(servers: List<Server>, id: String) = move(servers, id, +1)

    private fun move(servers: List<Server>, id: String, delta: Int) {
        val ids = servers.map { it.id }.toMutableList()
        val index = ids.indexOf(id)
        val target = index + delta
        if (index < 0 || target < 0 || target >= ids.size) return
        val moved = ids[index]
        ids[index] = ids[target]
        ids[target] = moved
        scope.launch { serverRepository.reorder(ids) }
    }

    /** Commit a drag-to-reorder result (Phase 4 Stage E1, issue #136) — [orderedIds]
     * top-to-bottom, first = highest priority. Same shape as native's
     * `ServerListViewModel.reorder`; [moveUp]/[moveDown] stay for now since nothing requires
     * removing them. */
    fun reorder(orderedIds: List<String>) {
        scope.launch { serverRepository.reorder(orderedIds) }
    }
}

/**
 * The servers list's menu label for changing a server. Every server can be edited on the same
 * form (issue #144); an SSO server's way back in is signing in again. Issue #540: OPDS catalogs
 * and Komga (HTTP Basic) once had no add flow in `:shared`, so they got no item at all, and
 * kept losing it after the OPDS form arrived (#291).
 */
fun serverEditLabel(authMode: AuthMode): String = when (authMode) {
    AuthMode.OIDC -> "Sign in again"
    AuthMode.NATIVE, AuthMode.BASIC, AuthMode.DIGEST -> "Edit"
}

/** issue #544 — a turned-off server's last test failure and when it ran ("… · tested 2d ago"). */
internal fun testedErrorLine(error: String, testedAt: Long?): String =
    if (testedAt == null) error else "$error · tested ${relativeTime(testedAt)}"

/** issue #544 — what Add/Edit server's Enabled switch means right now. */
internal fun enabledNote(enabled: Boolean, needsTest: Boolean): String = when {
    !enabled -> "Saved turned off: not browsed or synced until you turn it on. No test needed."
    needsTest -> "Browsed and synced. Save needs a passing test."
    else -> "Browsed and synced."
}
