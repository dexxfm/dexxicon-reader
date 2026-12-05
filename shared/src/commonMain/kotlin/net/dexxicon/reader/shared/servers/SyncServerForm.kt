package net.dexxicon.reader.shared.servers

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.SyncServer

/** issue #542 — what Add sync server's Test connection found. */
sealed interface SyncTest {
    data object Idle : SyncTest
    data object Testing : SyncTest
    /** Signed in at [url] — the address that answered, scheme included. */
    data class Passed(val url: String) : SyncTest
    data class Failed(val message: String) : SyncTest
}

/**
 * issue #542 — Add / Edit sync server. Like Add server, a new sync server (or a changed address
 * or account) is saved only once Test connection has signed in; an address typed without
 * `https://` or `http://` tries HTTPS first, then HTTP, and keeps the one that answered.
 *
 * Each server-side step is a function, so the rules can be tested without a server.
 */
class SyncServerFormState(
    private val editingId: String?,
    private val scope: CoroutineScope,
    private val load: suspend (String) -> SyncServer?,
    private val savedPassword: suspend (String) -> String?,
    private val signIn: suspend (url: String, username: String, password: String) -> Boolean,
    private val store: suspend (SyncServer, password: String?) -> SyncServer,
) {
    var name by mutableStateOf("")
        private set
    var url by mutableStateOf("")
        private set
    var username by mutableStateOf("")
        private set
    var password by mutableStateOf("")
        private set
    var testState: SyncTest by mutableStateOf(SyncTest.Idle)
        private set
    var saving by mutableStateOf(false)
        private set

    private var loaded: SyncServer? by mutableStateOf(null)

    val isEditing: Boolean get() = editingId != null

    init {
        if (editingId != null) scope.launch {
            load(editingId)?.let {
                loaded = it
                name = it.displayName
                url = it.url
                username = it.username
            }
        }
    }

    fun onNameChange(value: String) { name = value }
    fun onUrlChange(value: String) { url = value; testState = SyncTest.Idle }
    fun onUsernameChange(value: String) { username = value; testState = SyncTest.Idle }
    fun onPasswordChange(value: String) { password = value; testState = SyncTest.Idle }

    /** A new account, or a changed address or sign-in, has to pass a test before it's saved. */
    val needsTest: Boolean
        get() {
            val saved = loaded ?: return true
            return url.trim().trimEnd('/') != saved.normalizedUrl || username.trim() != saved.username || password.isNotBlank()
        }

    val canTest: Boolean
        get() = url.isNotBlank() && username.isNotBlank() && (password.isNotBlank() || isEditing) &&
            testState != SyncTest.Testing

    val canSave: Boolean
        get() = !saving && url.isNotBlank() && username.isNotBlank() &&
            (!needsTest || testState is SyncTest.Passed)

    fun test() {
        if (!canTest) return
        testState = SyncTest.Testing
        scope.launch {
            val pw = password.ifBlank { editingId?.let { savedPassword(it) }.orEmpty() }
            val answered = syncUrlCandidates(url).firstOrNull { signIn(it, username.trim(), pw) }
            testState = if (answered != null) SyncTest.Passed(answered) else SyncTest.Failed(TEST_FAILED)
        }
    }

    fun save(onSaved: (SyncServer) -> Unit) {
        if (!canSave) return
        saving = true
        scope.launch {
            val base = loaded ?: SyncServer(id = "", displayName = "", url = "", username = "")
            val saved = store(
                base.copy(
                    displayName = name.trim().ifBlank { DEFAULT_NAME },
                    url = (testState as? SyncTest.Passed)?.url ?: syncUrlCandidates(url).first(),
                    username = username.trim(),
                ),
                password.takeIf { it.isNotBlank() },
            )
            saving = false
            onSaved(saved)
        }
    }

    companion object {
        const val DEFAULT_NAME = "KOReader sync"
        const val TEST_FAILED = "Couldn't sign in to that sync server. Check the address, username and password."
    }
}

/** issue #542 — the addresses to try for what was typed: as typed with a scheme, else HTTPS then HTTP. */
internal fun syncUrlCandidates(raw: String): List<String> {
    val typed = raw.trim().trimEnd('/')
    if (typed.isEmpty()) return listOf(typed)
    if (typed.startsWith("https://", ignoreCase = true) || typed.startsWith("http://", ignoreCase = true)) return listOf(typed)
    return listOf("https://$typed", "http://$typed")
}

/**
 * issue #542 — a library's Reading sync, as the Servers list shows it. [ownSync] is a server
 * that keeps positions through its own API; [syncName] the sync server it uses, if any.
 */
internal fun readingSyncLine(ownSync: Boolean, syncName: String?): String = "Reading sync: " + when {
    ownSync && syncName != null -> "built in · also $syncName"
    ownSync -> "built in"
    syncName != null -> syncName
    else -> "none"
}

/** issue #542 — the same, on Edit server's Reading sync row. */
internal fun readingSyncSummary(ownSync: Boolean, sync: SyncServer?): String = when {
    ownSync && sync != null -> "Built in · also ${sync.displayName}"
    ownSync -> "Built in"
    sync != null -> "${sync.displayName} · ${hostOf(sync.url)}"
    else -> "None"
}

/** issue #542 — which libraries use a sync server, on its row. */
internal fun usedByLine(sync: SyncServer, libraries: List<Server>): String {
    val names = libraries.filter { it.syncServerId == sync.id }.map { it.displayName }
    return if (names.isEmpty()) "Not used by a library yet" else "Used by " + names.joinToString(", ")
}

internal fun hostOf(url: String): String = url.substringAfter("://").substringBefore('/')
