package net.dexxicon.reader.core.network

import io.ktor.client.HttpClient
import io.ktor.client.call.HttpClientCall
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.plugin
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.io.IOException
import kotlinx.serialization.json.Json

/**
 * Live for the sign-in path (`:core:serverapi`'s `NativeAuthApi`/`OidcApi`, issue #52) —
 * everything else in `:core:serverapi` still talks through Retrofit + OkHttp for now.
 *
 * Takes an already-built [HttpClientEngine] (not a factory) rather than picking Android's
 * OkHttp engine or iOS's Darwin engine itself, so the caller keeps full control over
 * engine-specific config — on Android, `:app`'s Hilt module builds the OkHttp engine with
 * `preconfigured` set to the same [okhttp3.OkHttpClient] Retrofit and Readium share, so this
 * client's traffic gets the identical cookie jar (BookOrbit's HttpOnly refresh-token cookie
 * depends on this) and logging, without wiring either up twice.
 */
fun createHttpClient(
    engine: HttpClientEngine,
    authHeaderProvider: AuthHeaderProvider,
    /** issue #507 — hosts that just failed to answer are refused at once for a few seconds. */
    hostHealth: HostHealth = HostHealth.shared,
): HttpClient {
    val client = HttpClient(engine) {
        // Throw ClientRequestException/ServerResponseException (both ResponseException) on
        // any non-2xx, matching Retrofit's HttpException-on-error-status behaviour.
        expectSuccess = true
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false })
        }
    }
    client.installHostHealth(hostHealth)
    client.installAuthHeaderPlugin(authHeaderProvider)
    return client
}

/** issue #507 — see [HostHealth]. */
internal fun HttpClient.installHostHealth(health: HostHealth) {
    plugin(HttpSend).intercept { request ->
        // issue #659 — a cache-only request never goes to the host, so it says nothing about it.
        if (HostHealth.isCacheOnly(request.headers[HttpHeaders.CacheControl])) return@intercept execute(request)
        val host = request.url.build().let { HostHealth.endpointOf(it.protocol.name, it.host, it.port) }
        health.refusal(host)?.let { throw it }
        val call = try {
            execute(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            // A request given up by the app (the screen closed) says nothing about the server.
            if (e !is ServerUnreachableException && currentCoroutineContext().isActive) {
                health.markDown(host, unreachableReason(e))
            }
            throw e
        }
        val status = call.response.status.value
        if (HostHealth.isGatewayFailure(status)) health.markDown(host, "HTTP $status") else health.markUp(host)
        call
    }
}

/** A short reason for [HostHealth]'s message: the system's own text, or "timed out". */
internal fun unreachableReason(e: Throwable): String = when {
    e::class.simpleName.orEmpty().contains("Timeout") -> "timed out"
    else -> e.message?.lineSequence()?.first()?.take(REASON_LENGTH)?.takeIf { it.isNotBlank() } ?: "no answer"
}

private const val REASON_LENGTH = 80

/**
 * Ktor equivalent of `AuthInterceptor` (androidMain): attaches `Authorization` to every
 * request that belongs to a known server, and retries once with a refreshed token on a 401.
 * Auth/discovery endpoints are skipped so obtaining a token can't recurse into itself — same
 * logic as the OkHttp version, just against Ktor's [HttpSend] interception point instead of
 * an `Interceptor` chain.
 */
private fun HttpClient.installAuthHeaderPlugin(provider: AuthHeaderProvider) {
    plugin(HttpSend).intercept { request ->
        suspend fun send(): HttpClientCall {
            var call = execute(request)
            var retries = 0
            while (call.response.status == HttpStatusCode.RequestTimeout && request.method == HttpMethod.Get &&
                retries++ < STALE_CONNECTION_RETRIES
            ) {
                call = execute(request)
            }
            return call
        }

        if (request.headers.contains(AUTH_HEADER) || request.headers.contains(NO_AUTH_HEADER) ||
            isAuthEndpoint(request.url.encodedPath)
        ) {
            return@intercept send()
        }

        val method = request.method.value
        val header = provider.awaitAuthHeader(request.url.build(), method)
        header?.let { request.headers.set(AUTH_HEADER, it) }
        val call = send()

        if (!provider.isAuthRejection(request.url.build(), call.response.status.value)) return@intercept call

        // issue #329 — a challenge to answer comes first; else a refreshed token, as before.
        val challenge = call.response.headers[CHALLENGE_HEADER]
        val next = challenge?.let { provider.awaitChallengeAnswer(request.url.build(), method, it) }
            ?: header?.let { provider.awaitRefreshedAuthHeader(request.url.build(), it) }
        if (next == null || next == header) return@intercept call
        request.headers.set(AUTH_HEADER, next)
        send()
    }
}

private fun isAuthEndpoint(path: String): Boolean =
    path.contains("/auth/login") ||
        path.contains("/auth/refresh") ||
        path.contains("/auth/oidc") ||
        // issue #352 — Audiobookshelf's sign-in is plain `/login` (after any base path).
        path.endsWith("/login") ||
        // issue #352 — Audiobookshelf's single sign-on, also used to sign in again.
        path.contains("/auth/openid") ||
        // issue #328 — Kavita's sign-in: sent while its token is being obtained, so it must
        // not wait for that token itself.
        path.contains("/api/Account/login", ignoreCase = true) ||
        path.contains("/api/Account/refresh-token", ignoreCase = true) ||
        path.contains("/public-settings") ||
        path.contains("/.well-known/") ||
        path.endsWith("/oidc/providers/public")

private const val AUTH_HEADER = "Authorization"
private const val CHALLENGE_HEADER = "WWW-Authenticate"
