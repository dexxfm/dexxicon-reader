package net.dexxicon.reader.shared.servers

import net.dexxicon.reader.core.data.sync.hasOwnProgressSync
import net.dexxicon.reader.core.data.catalog.WebDavCatalogSource
import net.dexxicon.reader.core.data.webdav.WebDavConnection
import net.dexxicon.reader.core.data.webdav.WebDavLibraries

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.ktor.client.plugins.ResponseException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.ServerProber
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.auth.OidcAuthenticator
import net.dexxicon.reader.core.data.auth.ServerAddresses
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerProbeResult
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.oidc.OidcClient
import net.dexxicon.reader.core.serverapi.oidc.OidcHandshake
import net.dexxicon.reader.core.serverapi.opds.OpdsClient
import net.dexxicon.reader.core.serverapi.opds.OpdsFormatException
import net.dexxicon.reader.shared.sso.Pkce
import net.dexxicon.reader.shared.sso.OidcRedirectResult
import net.dexxicon.reader.shared.sso.buildAuthorizeUrl
import net.dexxicon.reader.shared.sso.readOidcRedirect
import net.dexxicon.reader.shared.sso.webViewSignInNote

/**
 * The add/edit-server form's state + behaviour — the shared-UI equivalent of the native
 * `AddEditServerViewModel` (`feature/servers`), scoped down to what's actually needed here:
 * (issue #70) SSO always runs in the in-app web view, for both server families. There's no `ViewModel`/Hilt here (see [net.dexxicon.reader.shared.di.AppContainer]'s
 * doc comment) — a plain class holding the [scope] the caller got from
 * `rememberCoroutineScope()` plays the same role.
 *
 * [editingId] (issue #90), when non-null, switches this from "add" to "edit": the constructor
 * loads the existing [Server] from [serverRepository] and pre-fills the form, [canSave] no
 * longer requires a fresh [test] pass first (the user may just be fixing a display name), and
 * [save] keeps the server's existing id/type/auth-mode rather than minting a new one. A blank
 * [password] on save means "keep the stored one" — [ServerRepository.save]'s `password` param
 * is already nullable for exactly this.
 *
 * Phase 4 Stage G (issue #144): the form itself is always the same regardless of the loaded
 * server's auth mode — matching native's `AddEditServerScreen` exactly — with "Sign in with
 * SSO" as one more optional action on the form (via [ssoState]/[discoverSso]), not a
 * different screen. An earlier version of this class swapped to a reauth-only UI for OIDC
 * servers (issue #94); that traded away the ability to rename/re-point an SSO server at all,
 * which native never did, so it's gone. [reauth], when the caller is landing here from
 * native's session-expiry notification/banner (`ReauthCoordinator`/`SignInNotifier` —
 * necessarily Android-only, `MainActivity`'s launch-intent extra and a system notification
 * have no portable equivalent, so that detection stays in `:app`), immediately kicks off
 * [discoverSso] instead of waiting for the user to tap the button — same as native's
 * `AddEditServerRoute.reauth`/`AddEditServerViewModel.init`.
 */
class AddServerState(
    private val serverProber: ServerProber,
    private val serverRepository: ServerRepository,
    private val oidcAuthenticator: OidcAuthenticator,
    /** issue #291 — tests OPDS catalogs (they have no native sign-in to probe). */
    private val opdsClient: OpdsClient,
    private val scope: CoroutineScope,
    private val editingId: String? = null,
    private val reauth: Boolean = false,
    /** issue #616 — tests WebDAV addresses and lists their folders for Libraries. */
    private val webDav: WebDavCatalogSource? = null,
    /**
     * issue #867 — the platform has a system sign-in sheet (iPhone), so SSO opens there with the
     * app's own redirect when the server and its sign-in provider take it, and in the in-app web
     * view otherwise.
     */
    private val hasSystemSheet: Boolean = false,
) {
    /** issue #291 — what's being added: a BookOrbit/Grimmory server, a custom OPDS catalog, or
     *  one of the built-in OPDS catalogs. */
    var kind by mutableStateOf(ServerKind.NATIVE)
        private set

    var displayName by mutableStateOf("")
        private set
    var baseUrl by mutableStateOf("")
        private set
    var username by mutableStateOf("")
        private set
    var password by mutableStateOf("")
        private set
    /** issue #542 — the sync server picked under Reading sync, or null for none. */
    var syncServerId: String? by mutableStateOf(null)
        private set
    var testState: TestState by mutableStateOf(TestState.Idle)
        private set
    var saving by mutableStateOf(false)
        private set
    var ssoState: SsoState by mutableStateOf(SsoState.Idle)
        private set

    /**
     * issue #544 — the form's Enabled switch. Off saves the server turned off (kept, not browsed
     * or synced) without a connection test, e.g. one that can't be reached right now.
     */
    var enabled by mutableStateOf(true)
        private set

    /** issue #616 — a WebDAV server's libraries: the folders ticked in the Libraries sheet. */
    var libraryPaths: List<String> by mutableStateOf(emptyList())
        private set

    /** issue #616 — reading progress in a file beside each book (else on the device, or KOReader sync). */
    var progressFile by mutableStateOf(true)
        private set

    /** issue #616 — that file also carries highlights and bookmarks. */
    var progressAnnotations by mutableStateOf(true)
        private set

    /** issue #616 — the Libraries sheet's folders, while it's open. */
    val libraryPicker: WebDavLibraryPicker? = webDav?.let { source ->
        WebDavLibraryPicker(scope) { path -> source.pickerFolders(webDavAddress(), path, webDavAuthorization()) }
    }

    private var pendingPkce: Pkce? = null

    /** Set once the edit target loads; null while loading and for a plain "add" form. */
    private var loadedServer: Server? by mutableStateOf(null)
        private set

    val isEditing: Boolean get() = editingId != null

    init {
        if (editingId != null) {
            scope.launch {
                serverRepository.get(editingId)?.let { server ->
                    loadedServer = server
                    kind = ServerKind.forServer(server)
                    displayName = server.displayName
                    baseUrl = server.baseUrl
                    username = server.username
                    syncServerId = server.syncServerId
                    enabled = server.enabled
                    libraryPaths = server.libraryPaths
                    progressFile = server.progressFile
                    progressAnnotations = server.progressAnnotations
                    if (reauth) discoverSso()
                }
            }
        }
    }

    /** Adding a server requires a successful connection test first — same rule as the native
     * form, so a server never gets saved with a type/auth-mode nobody actually verified.
     * Editing doesn't — the user may not be touching the URL/credentials at all. */
    val canTest: Boolean
        get() = enabled && testState != TestState.Testing && when (kind) {
            // issue #616 — editing keeps the saved password when the field is left blank.
            ServerKind.WEBDAV ->
                baseUrl.isNotBlank() && username.isNotBlank() && (password.isNotBlank() || isEditing)
            ServerKind.NATIVE, ServerKind.KAVITA, ServerKind.KOMGA, ServerKind.AUDIOBOOKSHELF, ServerKind.STUMP,
            ServerKind.CODEX, ServerKind.STORYTELLER ->
                baseUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()
            // Credentials are optional for a catalog, and for Calibre with accounts off
            // (issue #329); a username without a password isn't.
            ServerKind.OPDS, ServerKind.CALIBRE ->
                baseUrl.isNotBlank() && (username.isBlank() || password.isNotBlank() || isEditing)
            else -> true
        }
    val canSave: Boolean
        get() = displayName.isNotBlank() && baseUrl.isNotBlank() &&
            (!needsTest || testState is TestState.Success) && !saving

    /** issue #544 — Save waits for a passing test: see [saveNeedsTest]. */
    val needsTest: Boolean
        get() = saveNeedsTest(enabled, isEditing, loadedServer?.enabled)

    fun onEnabledChange(value: Boolean) { enabled = value }

    /** issue #291 — a built-in catalog fills in its own address and name; nothing else to type. */
    fun onKindChange(value: ServerKind) {
        if (value == kind) return
        val previousPreset = kind.presetName
        kind = value
        testState = TestState.Idle
        ssoState = SsoState.Idle
        baseUrl = value.presetUrl ?: if (previousPreset != null) "" else baseUrl
        if (displayName.isBlank() || displayName == previousPreset) displayName = value.presetName.orEmpty()
        if (value.presetUrl != null) {
            username = ""
            password = ""
        }
    }

    fun onDisplayNameChange(value: String) { displayName = value }
    fun onBaseUrlChange(value: String) {
        baseUrl = value
        testState = TestState.Idle
        ssoState = SsoState.Idle
    }
    fun onUsernameChange(value: String) { username = value; testState = TestState.Idle }
    fun onPasswordChange(value: String) { password = value; testState = TestState.Idle }
    /** issue #542 — Reading sync's picker. */
    fun onSyncServerChange(id: String?) { syncServerId = id }

    /**
     * issue #616 — the Reading progress sheet: on the WebDAV server ([progressFile]), on this
     * device only, or a KOReader sync server ([syncServerId]). Exactly one of them.
     */
    fun onProgressChoice(file: Boolean, syncServer: String?) {
        progressFile = file
        syncServerId = if (file) null else syncServer
    }

    fun onProgressAnnotationsChange(value: Boolean) { progressAnnotations = value }

    /** issue #616 — the Libraries sheet's Done: its ticked folders become the libraries. */
    fun onLibrariesChosen(paths: List<String>) {
        libraryPaths = WebDavLibraries.normalize(paths)
        countWebDavBooks()
    }

    /** issue #616 — the Libraries field can open once the address and sign-in are known to work. */
    val canChooseLibraries: Boolean
        get() = kind == ServerKind.WEBDAV && (testState is TestState.Success || (isEditing && testState !is TestState.Failure))

    /** The address the Libraries sheet lists: the tested one, else what's typed. */
    private fun webDavAddress(): String =
        (testState as? TestState.Success)?.baseUrl ?: loadedServer?.baseUrl?.takeIf { baseUrl.isBlank() } ?: untestedUrl(baseUrl, isCatalog = false)

    /** Typed credentials, sent while adding; once saved (editing), the app's own sign-in is used. */
    private fun webDavAuthorization(): String? =
        password.takeIf { it.isNotBlank() }?.let { WebDavConnection.basicAuthorization(username.trim(), it) }

    /** "Connection successful. 2 libraries, 532 books." — counted once libraries are chosen. */
    private fun countWebDavBooks() {
        val source = webDav ?: return
        val success = testState as? TestState.Success ?: return
        val libraries = libraryPaths
        if (libraries.isEmpty()) {
            testState = success.copy(detail = WEBDAV_CONNECTED)
            return
        }
        scope.launch {
            val count = runCatching { source.booksUnder(success.baseUrl, libraries, webDavAuthorization()).size }.getOrNull()
            val now = testState as? TestState.Success ?: return@launch
            if (libraryPaths != libraries) return@launch
            testState = now.copy(detail = webDavConnectedLine(libraries.size, count))
        }
    }

    private suspend fun testWebDav(): TestState {
        val source = webDav ?: return TestState.Failure("WebDAV isn't available")
        return when (
            val result = WebDavConnection.test(baseUrl, webDavAuthorization()) { url, auth -> source.list(url, "", auth, fresh = true) }
        ) {
            is WebDavConnection.Result.Connected -> {
                baseUrl = result.url
                if (displayName.isBlank()) displayName = prettyHost(result.url)
                TestState.Success(ServerType.WEBDAV, WEBDAV_CONNECTED, result.url).also { countAfterTest = true }
            }
            is WebDavConnection.Result.Failed -> TestState.Failure(result.message)
        }
    }

    private var countAfterTest = false

    /** issue #542 — keeps positions through its own API, so a sync server is an "also". */
    val hasOwnSync: Boolean
        get() {
            val type = if (kind.isOpds) ServerType.GENERIC
            else (testState as? TestState.Success)?.type ?: loadedServer?.type ?: kind.defaultType
            return hasOwnProgressSync(Server(id = "", displayName = "", baseUrl = "", type = type, username = username.trim()))
        }

    fun test() {
        if (!canTest) return
        testState = TestState.Testing
        if (kind == ServerKind.WEBDAV) {
            scope.launch {
                testState = notTaken(testWebDav())
                if (countAfterTest) { countAfterTest = false; countWebDavBooks() }
            }
            return
        }
        if (kind.isOpds) {
            scope.launch { testState = notTaken(testOpds()) }
            return
        }
        scope.launch {
            // issue #177: matches save()'s existing `username.trim()` — without it, stray
            // leading/trailing whitespace a keyboard's predictive-text bar can silently insert
            // (confirmed live on iOS: the submitted username failed a round-trip trim check)
            // makes the connection test fail even though the exact same credentials work
            // everywhere else, since save() would have trimmed it but test() never got that far.
            testState = notTaken(when (val result = serverProber.probe(baseUrl, username.trim(), password)) {
                is ServerProbeResult.Success -> {
                    if (displayName.isBlank()) displayName = prettyHost(result.baseUrl)
                    // issue #347 — the address is what it is: if it turned out to be another
                    // family than the one picked (a Kavita under "Komga"), the menu follows it.
                    ServerKind.forType(result.detectedType)?.let { detected -> if (detected != kind) kind = detected }
                    // issue #267 — show the address that actually worked (the scheme may have
                    // been filled in), so what's saved is what the user sees. Set directly
                    // rather than via onBaseUrlChange, which would reset this very result.
                    baseUrl = result.baseUrl
                    TestState.Success(result.detectedType, connectedLabel(result.detectedType, result.baseUrl), result.baseUrl)
                }
                is ServerProbeResult.InvalidCredentials -> TestState.Failure(result.message)
                is ServerProbeResult.Unreachable -> TestState.Failure(result.message)
                is ServerProbeResult.NotAServer -> TestState.Failure(result.message)
            })
        }
    }

    /**
     * issue #578 — the saved server already at [address], other than the one being edited: two
     * entries at one address would share one sign-in, so a second is refused.
     */
    private suspend fun takenBy(address: String): Server? =
        ServerAddresses.takenBy(serverRepository.allServers.first(), address, exceptId = editingId)

    /** A passing test at an address another server already uses fails, saying which. */
    private suspend fun notTaken(result: TestState): TestState {
        if (result !is TestState.Success) return result
        return takenBy(result.baseUrl)?.let { TestState.Failure(ServerAddresses.takenMessage(it)) } ?: result
    }

    /** issue #430 — the user didn't allow the local network access this address needs. */
    fun localNetworkRefused() { testState = TestState.Failure(LOCAL_NETWORK_REFUSED) }
    fun ssoLocalNetworkRefused() { ssoState = SsoState.Error(LOCAL_NETWORK_REFUSED) }

    fun save(onSaved: () -> Unit) {
        if (!canSave) return
        val success = testState as? TestState.Success
        val failure = testState as? TestState.Failure
        val base = loadedServer
        // issue #544 — a server saved turned off may never have been tested: its menu entry
        // stands in for the type until Turn on's test finds out.
        val type = if (kind.isOpds) ServerType.GENERIC else success?.type ?: base?.type ?: kind.defaultType
        val testedAt = if (success != null || failure != null) currentTimeMillis() else base?.lastTestedAt
        val address = success?.baseUrl ?: kind.presetUrl ?: normalizeUrl(baseUrl)
        saving = true
        scope.launch {
            // issue #578 — also when saved untested (turned off).
            takenBy(address)?.let {
                testState = TestState.Failure(ServerAddresses.takenMessage(it))
                saving = false
                return@launch
            }
            serverRepository.save(
                // issue #96: copy from the loaded server, not a bare Server(...) — editing
                // only ever changes the fields this form surfaces; building from scratch
                // silently reset sortOrder/createdAt/koSync* to their defaults on every save.
                server = (base ?: Server(id = "", displayName = "", baseUrl = "")).copy(
                    id = editingId ?: "",
                    displayName = displayName.trim(),
                    // A built-in catalog is always at its own address.
                    baseUrl = address,
                    type = type,
                    // Keep an existing server's auth mode — editing a field shouldn't
                    // silently downgrade an SSO server to password auth. An OIDC server can
                    // still edit its name/URL/username here; re-authenticating is a separate
                    // action (discoverSso/completeSso) matching native's form exactly.
                    // issue #291 — an OPDS catalog is always HTTP Basic (with no password
                    // saved, nothing is sent).
                    // issue #327 — Komga signs every request with HTTP Basic, like a catalog.
                    // issue #329 — Calibre's requests answer its sign-in challenge.
                    authMode = if (kind.isOpds) AuthMode.BASIC else authModeFor(type, base?.authMode ?: AuthMode.NATIVE),
                    username = username.trim(),
                    // issue #542 — sync servers replace the per-catalog KOReader account.
                    syncServerId = syncServerId,
                    // issue #616 — a WebDAV server's libraries and where its progress is kept.
                    libraryPaths = libraryPaths,
                    progressFile = progressFile,
                    progressAnnotations = progressAnnotations,
                    enabled = enabled,
                    // issue #544 — a failed test is kept to show on the turned-off row.
                    lastError = if (success != null) null else failure?.message ?: base?.lastError,
                    lastTestedAt = testedAt,
                ),
                // Blank means "keep the stored password" when editing — never overwrite a
                // real secret with an empty one just because the field was left untouched.
                password = password.takeIf { it.isNotBlank() },
            )
            saving = false
            onSaved()
        }
    }

    /** Step 1 of SSO: discover the provider + fetch a fresh `state`/PKCE pair. */
    fun discoverSso() = discoverSso(inApp = false, note = null)

    /** [inApp] skips the system sheet (issue #867), with [note] saying why. */
    private fun discoverSso(inApp: Boolean, note: String?) {
        if (baseUrl.isBlank() || ssoState == SsoState.Discovering) return
        ssoState = SsoState.Discovering
        scope.launch {
            val candidate = ssoCandidateServer()
            // issue #578 — as for a password sign-in.
            takenBy(candidate.baseUrl)?.let {
                ssoState = SsoState.Error(ServerAddresses.takenMessage(it))
                return@launch
            }
            val pkce = Pkce.generate()
            when (val result = oidcAuthenticator.beginHandshake(candidate, pkce.challenge)) {
                is Outcome.Success -> {
                    pendingPkce = pkce
                    ssoState = chooseSignInPlace(result.value, pkce, inApp, note)
                }
                is Outcome.Failure -> ssoState =
                    SsoState.Error(result.error.message ?: "SSO is not available")
            }
        }
    }

    /**
     * issue #867 — the system sheet when it can finish the sign-in: the app's own redirect, which
     * the identity provider must accept (Audiobookshelf's sign-in already uses it, so no check).
     * Otherwise the in-app web view with the server's web callback, saying which address the
     * administrator can add for passkeys.
     */
    private suspend fun chooseSignInPlace(handshake: OidcHandshake, pkce: Pkce, inApp: Boolean, note: String?): SsoState {
        if (!hasSystemSheet) return SsoState.Ready(handshake, pkce)
        val app = handshake.usingAppRedirect()
        if (!inApp && app != null) {
            val accepted = handshake.redirectsToApp ||
                oidcAuthenticator.providerAcceptsRedirect(buildAuthorizeUrl(app, pkce))
            if (accepted) return SsoState.Sheet(app, pkce)
        }
        return SsoState.Ready(handshake, pkce, note = note ?: webViewSignInNote(handshake))
    }

    /** issue #867 — the system sheet ended on [capturedUrl], or was closed (null). */
    fun onSheetResult(handshake: OidcHandshake, capturedUrl: String?, onSaved: () -> Unit) {
        if (capturedUrl == null) {
            onSsoCancelled()
            return
        }
        when (val result = readOidcRedirect(capturedUrl, handshake)) {
            is OidcRedirectResult.Code -> completeSso(handshake, result.code, onSaved)
            is OidcRedirectResult.Error -> onSsoError(result.message)
        }
    }

    /** Step 2: [SsoWebViewScreen][net.dexxicon.reader.shared.sso.SsoWebViewScreen] captured an
     * authorization code — exchange it and persist the server. */
    fun completeSso(handshake: OidcHandshake, code: String, onSaved: () -> Unit) {
        val pkce = pendingPkce ?: run {
            ssoState = SsoState.Error("Sign-in state was lost — try again")
            return
        }
        ssoState = SsoState.Exchanging
        scope.launch {
            when (
                val result = oidcAuthenticator.completeAndSave(
                    pendingServer = ssoCandidateServer(),
                    handshake = handshake,
                    code = code,
                    codeVerifier = pkce.verifier,
                    nonce = pkce.nonce,
                )
            ) {
                is Outcome.Success -> {
                    pendingPkce = null
                    ssoState = SsoState.Idle
                    onSaved()
                }
                is Outcome.Failure -> if (handshake.redirectsToApp && OidcClient.isRedirectRefusal(result.error)) {
                    // issue #867 — the server doesn't take the app's own redirect: sign in again in
                    // the web view with its web callback, saying which address would allow the sheet.
                    ssoState = SsoState.Idle
                    discoverSso(inApp = true, note = webViewSignInNote(handshake, serverRefused = true))
                } else {
                    ssoState = SsoState.Error(result.error.message ?: "Sign-in failed")
                }
            }
        }
    }

    fun onSsoError(message: String) { ssoState = SsoState.Error(message) }
    fun onSsoCancelled() { ssoState = SsoState.Idle }

    private fun ssoCandidateServer(): Server {
        // issue #96: copy from the loaded server (reauth) rather than building a bare
        // Server(...) — same fix as save(), same reason: sortOrder/createdAt/koSync* would
        // otherwise silently reset to their defaults on every reauth.
        val base = loadedServer
        return (base ?: Server(id = "", displayName = "", baseUrl = "")).copy(
            // Reauth (issue #94) keeps the existing id so the save updates that row instead
            // of inserting a new one; a plain add still mints a fresh one via
            // ServerRepository.save.
            id = editingId ?: "",
            displayName = displayName.trim().ifBlank { prettyHost(baseUrl) },
            baseUrl = (testState as? TestState.Success)?.baseUrl ?: normalizeUrl(baseUrl),
            authMode = AuthMode.OIDC,
            // issue #544 — signing in proves it connects, so it's saved turned on.
            enabled = true,
            syncServerId = syncServerId,
            lastError = null,
            // issue #352 — the menu says it's Audiobookshelf; the others are told apart by asking.
            type = if (kind == ServerKind.AUDIOBOOKSHELF) ServerType.AUDIOBOOKSHELF else base?.type ?: ServerType.GENERIC,
        )
    }

    /**
     * issue #291 — an OPDS catalog "connects" when its root feed parses: OPDS 2.0 if the catalog
     * offers it, else 1.2 (see [OpdsClient]). A typed address without a scheme tries HTTPS, then
     * HTTP, the same rule as [ServerProber] (issue #267).
     */
    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun testOpds(): TestState {
        val typed = (kind.presetUrl ?: baseUrl).trim()
        val candidates = if (typed.startsWith("http://", true) || typed.startsWith("https://", true)) {
            listOf(typed)
        } else {
            listOf("https://$typed", "http://$typed")
        }
        val user = username.trim()
        val authorization = user.takeIf { it.isNotBlank() && password.isNotBlank() }
            ?.let { "Basic " + Base64.Default.encode("$it:$password".encodeToByteArray()) }
        var unreachable: String? = null
        for (url in candidates) {
            try {
                // Issue #548 — a bare site (unglue.it) finds its catalog, e.g. at /api/opds/.
                val feed = opdsClient.discover(url, authorization)
                if (displayName.isBlank()) displayName = kind.presetName ?: feed.title
                // Issue #541 — keep the address the catalog answered from, after any redirect.
                val answered = feed.url
                baseUrl = answered
                return TestState.Success(
                    ServerType.GENERIC,
                    "${feed.version.label} · ${feed.title}" +
                        if (answered.startsWith("http://", ignoreCase = true)) " (not encrypted — HTTP)" else "",
                    answered,
                )
            } catch (e: ResponseException) {
                return TestState.Failure(opdsFailure(e, hasLogin = authorization != null))
            } catch (e: OpdsFormatException) {
                return TestState.Failure(opdsFailure(e, hasLogin = authorization != null))
            } catch (e: Exception) {
                unreachable = e.message
            }
        }
        return TestState.Failure("Couldn't reach the catalog" + (unreachable?.let { " ($it)" } ?: ""))
    }

    /** "Bookorbit · connected", plus a nudge when that connection is plain HTTP (issue #267)
     *  — worth knowing on a LAN, worth fixing if the server is reachable from the internet. */
    private fun connectedLabel(type: ServerType, url: String): String =
        type.name.lowercase().replaceFirstChar(Char::uppercase) + " · connected" +
            if (url.startsWith("http://", ignoreCase = true)) " (not encrypted — HTTP)" else ""

    /** Only for a URL that was never tested (editing a saved server): a missing scheme
     *  defaults to https, same as before issue #267. A tested URL uses [TestState.Success.baseUrl]. */
    private fun normalizeUrl(raw: String): String = untestedUrl(raw, isCatalog = kind.isOpds)

    private fun prettyHost(url: String): String =
        url.substringAfter("://").substringBefore('/').substringBefore(':')
}

/** issue #616 — the test's line once the address and sign-in work. */
internal const val WEBDAV_CONNECTED = "Connection successful."

/** "Connection successful. 2 libraries, 532 books." (the count left out when it couldn't be made). */
internal fun webDavConnectedLine(libraries: Int, books: Int?): String = buildString {
    append("Connection successful. ")
    append(if (libraries == 1) "1 library" else "$libraries libraries")
    books?.let { append(if (it == 1) ", 1 book" else ", $it books") }
    append(".")
}

private const val LOCAL_NETWORK_REFUSED =
    "This server is on your local network. Allow Nearby devices for Dexxicon Reader in the " +
        "phone's settings, then try again."

sealed interface TestState {
    data object Idle : TestState
    data object Testing : TestState
    data class Success(val type: ServerType, val detail: String, val baseUrl: String) : TestState
    data class Failure(val message: String) : TestState
}

sealed interface SsoState {
    data object Idle : SsoState
    data object Discovering : SsoState
    /** The in-app web view; [note] (issue #867) says why it isn't the system sheet. */
    data class Ready(val handshake: OidcHandshake, val pkce: Pkce, val note: String? = null) : SsoState

    /** issue #867 — the system sign-in sheet is open (iPhone). */
    data class Sheet(val handshake: OidcHandshake, val pkce: Pkce) : SsoState
    data object Exchanging : SsoState
    data class Error(val message: String) : SsoState
}

/**
 * issue #291 — Add server's "Server type" choice. The built-in catalogs connect directly (no
 * address or account to type); a custom OPDS catalog takes its feed URL and, if it needs one,
 * a username and password (HTTP Basic).
 */
enum class ServerKind(
    val label: String,
    val presetUrl: String? = null,
    val presetName: String? = null,
    val blurb: String? = null,
    /** issue #616 — a second line under the label in the Server type menu. */
    val subtitle: String? = null,
) {
    // issue #347 — one entry per family whose features differ: BookOrbit and Grimmory share
    // theirs (statuses, ratings, synced highlights); Kavita and Komga each have their own.
    NATIVE("BookOrbit or Grimmory"),
    KAVITA("Kavita"),
    KOMGA("Komga"),
    AUDIOBOOKSHELF("Audiobookshelf"),
    // issue #353
    STUMP("Stump"),
    // issue #511
    CODEX("Codex"),
    // issue #354
    STORYTELLER("Storyteller"),
    // issue #329 — the desktop app's own server. Calibre-Web is added as an OPDS catalog.
    CALIBRE(
        "Calibre content server",
        blurb = "The server built into the Calibre desktop app. Leave the username and password empty " +
            "if it doesn't ask for them. For Calibre-Web, choose OPDS catalog.",
    ),
    OPDS(
        "OPDS catalog",
        blurb = "Any OPDS 2.0 or 1.2 catalog: its feed URL (or just the site, to look for it there), plus a username and password if it needs one.",
    ),
    // issue #616 — books read straight from a folder of files.
    WEBDAV("WebDAV folder", subtitle = "Nextcloud, ownCloud or a network drive"),
    GUTENBERG(
        "Project Gutenberg",
        presetUrl = "https://www.gutenberg.org/ebooks.opds/",
        presetName = "Project Gutenberg",
        blurb = "Over 75,000 free ebooks in the public domain. No account needed.",
    ),
    OPEN_LIBRARY(
        "Open Library",
        presetUrl = "https://openlibrary.org/opds/",
        presetName = "Open Library",
        blurb = "The Internet Archive's open catalog. Free open-access books download directly; " +
            "borrowing isn't supported yet.",
    ),
    ;

    val isOpds: Boolean get() = this == OPDS || this == GUTENBERG || this == OPEN_LIBRARY

    /** Single sign-on: BookOrbit, Grimmory and Audiobookshelf (issue #352). */
    val offersSso: Boolean get() = this == NATIVE || this == AUDIOBOOKSHELF

    /**
     * issue #544 — the type saved for a server that was never tested (saved turned off). Turn on's
     * test replaces it with what the server says it is (a Grimmory under "BookOrbit or Grimmory").
     */
    val defaultType: ServerType get() = when (this) {
        NATIVE -> ServerType.BOOKORBIT
        KAVITA -> ServerType.KAVITA
        KOMGA -> ServerType.KOMGA
        AUDIOBOOKSHELF -> ServerType.AUDIOBOOKSHELF
        STUMP -> ServerType.STUMP
        CODEX -> ServerType.CODEX
        STORYTELLER -> ServerType.STORYTELLER
        CALIBRE -> ServerType.CALIBRE
        WEBDAV -> ServerType.WEBDAV
        OPDS, GUTENBERG, OPEN_LIBRARY -> ServerType.GENERIC
    }

    companion object {
        /** The entry a saved server belongs under. */
        fun forServer(server: Server): ServerKind =
            forType(server.type) ?: forCatalogUrl(server.baseUrl)

        /** The entry for a native family; null for a catalog (see [forCatalogUrl]). */
        fun forType(type: ServerType): ServerKind? = when (type) {
            ServerType.BOOKORBIT, ServerType.GRIMMORY -> NATIVE
            ServerType.KAVITA -> KAVITA
            ServerType.KOMGA -> KOMGA
            ServerType.AUDIOBOOKSHELF -> AUDIOBOOKSHELF
            ServerType.CALIBRE -> CALIBRE
            ServerType.STUMP -> STUMP
            ServerType.CODEX -> CODEX
            ServerType.STORYTELLER -> STORYTELLER
            ServerType.WEBDAV -> WEBDAV
            ServerType.GENERIC -> null
        }

        /** A saved generic server: a built-in catalog if its address is one, else custom OPDS. */
        fun forCatalogUrl(url: String): ServerKind {
            val host = url.substringAfter("://").substringBefore('/').removePrefix("www.").removePrefix("m.")
            return entries.firstOrNull { k ->
                k.presetUrl?.substringAfter("://")?.substringBefore('/')?.removePrefix("www.") == host
            } ?: OPDS
        }
    }
}

/**
 * issue #544 — whether Save waits for a passing connection test. Switched off, never: the server
 * is saved turned off. Switched on, a new server needs one (so it's never saved with a type or
 * sign-in nobody checked), and so does a turned-off server being turned on here, as Turn on
 * tests first; editing a server that's already on doesn't, as before.
 */
internal fun saveNeedsTest(enabled: Boolean, isEditing: Boolean, wasEnabled: Boolean?): Boolean =
    enabled && (!isEditing || wasEnabled == false)

/** The sign-in a server of [type] uses, keeping [previous] where the type doesn't decide it. */
internal fun authModeFor(type: ServerType, previous: AuthMode): AuthMode = when (type) {
    // issue #327 — Komga signs every request with HTTP Basic, like a catalog.
    ServerType.KOMGA -> AuthMode.BASIC
    // issue #329 — Calibre's requests answer its sign-in challenge.
    ServerType.CALIBRE -> AuthMode.DIGEST
    // issue #616 — a WebDAV server signs every request with HTTP Basic.
    ServerType.WEBDAV -> AuthMode.BASIC
    // Keep an existing server's auth mode — editing a field shouldn't silently downgrade an SSO
    // server to password auth; a server that turned out not to be Komga/Calibre drops theirs.
    else -> if (previous == AuthMode.BASIC || previous == AuthMode.DIGEST) AuthMode.NATIVE else previous
}

/** issue #291/#544 — why a catalog's feed couldn't be used, in the form's and the row's words. */
internal fun opdsFailure(e: Throwable, hasLogin: Boolean): String = when (e) {
    is ResponseException -> when (val status = e.response.status.value) {
        401, 403 -> if (hasLogin) "The catalog didn't accept that username and password"
            else "This catalog needs a username and password"
        else -> "The catalog returned HTTP $status — check the address"
    }
    is OpdsFormatException -> "That address didn't return an OPDS catalog. Use the catalog's own feed URL."
    else -> "Couldn't reach the catalog" + (e.message?.let { " ($it)" } ?: "")
}

/**
 * A URL that was never tested (editing a saved server, or one saved turned off): a missing
 * scheme defaults to https, same as before issue #267. A server's address loses a trailing
 * slash; a catalog's doesn't (issue #544): its feed URL is used exactly, and some catalogs only
 * answer with it (Gutenberg's `/ebooks.opds/` is a 404 without the slash).
 */
internal fun untestedUrl(raw: String, isCatalog: Boolean): String {
    val trimmed = raw.trim().let { if (isCatalog) it else it.trimEnd('/') }
    return if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        trimmed
    } else {
        "https://$trimmed"
    }
}
