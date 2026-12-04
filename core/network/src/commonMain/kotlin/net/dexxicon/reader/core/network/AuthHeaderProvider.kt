package net.dexxicon.reader.core.network

import io.ktor.http.Url

/**
 * Supplies the `Authorization` header for outbound requests. Implemented in `:core:data`
 * (which knows about servers + credentials); consumed by the platform HTTP client's auth
 * interceptor/plugin so the network layer stays free of persistence dependencies.
 *
 * Both methods may block briefly (a local DB read, or a token refresh call) — callers on
 * Android already run them off an OkHttp dispatcher thread; a Ktor plugin equivalent should
 * do the same off its own IO dispatcher rather than the caller's.
 */
interface AuthHeaderProvider {

    /**
     * Header value for a [method] request to [url], or null if this URL is not tied to a known
     * server. Issue #329 — the method matters where the header signs the request (Digest).
     */
    fun authHeader(url: Url, method: String = "GET"): String?

    /**
     * Called after a 401 for a request sent with the header value [rejected]. Should obtain
     * a fresh token for [url]'s server and return the new header value — or null if re-auth
     * failed. Issue #334: when several requests 401 at once, only the first should refresh;
     * the rest find the session already replaced (it no longer matches [rejected]) and reuse
     * the new token. Returning [rejected] itself means "nothing better right now": callers
     * then hand back the 401 instead of retrying with the same header.
     */
    fun refreshAuthHeader(url: Url, rejected: String? = null): String?

    /**
     * Issue #337 — suspending forms of the two above, for Ktor's (suspending) plugin. The
     * blocking forms exist for OkHttp's synchronous interceptor; called from a coroutine they
     * pin a thread in `runBlocking` for as long as a token refresh takes and can't be
     * cancelled, so a timeout around an unreachable server's request didn't actually end it.
     * Forwarding wrappers must forward these too, or they fall back to the blocking forms.
     */
    suspend fun awaitAuthHeader(url: Url, method: String = "GET"): String? = authHeader(url, method)

    suspend fun awaitRefreshedAuthHeader(url: Url, rejected: String?): String? = refreshAuthHeader(url, rejected)

    /**
     * Issue #329 — for a server that wants each request signed in answer to its challenge
     * (Calibre's Digest sign-in): after a 401 carrying [challenge] (its `WWW-Authenticate`
     * value), the header to retry with. Null for every other server, which retries through
     * [refreshAuthHeader] instead. Never makes a request of its own.
     */
    fun answerChallenge(url: Url, method: String, challenge: String): String? = null

    suspend fun awaitChallengeAnswer(url: Url, method: String, challenge: String): String? =
        answerChallenge(url, method, challenge)

    /**
     * Issue #329 — a header good right now, for a reader that is handed one and sends it itself
     * (the iOS readers): it can't answer a challenge, so a server that signs by challenge is
     * asked for a new one first, in case it has restarted since the last.
     */
    suspend fun freshAuthHeader(url: Url): String? = awaitAuthHeader(url)

    /**
     * Issue #511 — whether an answer of [status] to a request for [url] means its credentials
     * were turned down, so a fresh token is worth a retry. A 401 everywhere; Codex (Django REST
     * Framework with session sign-in) never answers 401 and says 403 instead.
     */
    fun isAuthRejection(url: Url, status: Int): Boolean = status == 401
}

/**
 * Issue #329 — how many times a read answered with 408 is sent again. Calibre's content server
 * closes an idle connection by writing "408 Request Timeout" on it, which a client reusing that
 * connection takes for the answer to its next request. Each retry uses up one such connection,
 * and a client keeps about five.
 */
const val STALE_CONNECTION_RETRIES = 5

/**
 * Issue #329 — marks a request that must go out without an `Authorization` header: the one that
 * asks a server for its sign-in challenge, which would otherwise wait on itself.
 */
const val NO_AUTH_HEADER = "X-Dexxicon-No-Auth"

/** No-op default so the network module is usable before `:core:data` binds a real one. */
object NoAuthHeaderProvider : AuthHeaderProvider {
    override fun authHeader(url: Url, method: String): String? = null
    override fun refreshAuthHeader(url: Url, rejected: String?): String? = null
}
