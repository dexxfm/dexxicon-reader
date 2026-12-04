package net.dexxicon.reader.core.network

import android.util.Log
import io.ktor.http.Url
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.net.HttpURLConnection
import javax.inject.Inject
import javax.inject.Provider

/**
 * Attaches `Authorization` to every request that belongs to a known server, and retries
 * once with a refreshed token on a 401.
 *
 * Auth/discovery endpoints are skipped so obtaining a token can't recurse into itself.
 */
class AuthInterceptor @Inject constructor(
    private val provider: Provider<AuthHeaderProvider>,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()

        // issue #329 — the request for a server's sign-in challenge: send it bare.
        if (original.header(NO_AUTH_HEADER) != null) {
            return chain.send(original.newBuilder().removeHeader(NO_AUTH_HEADER).build())
        }
        if (original.header(HEADER) != null || isAuthEndpoint(original.url.encodedPath)) {
            return chain.send(original)
        }

        val headerProvider = provider.get()
        // AuthHeaderProvider is now KMP (io.ktor.http.Url), so the OkHttp-typed request URL
        // this interceptor operates on needs converting at this one boundary.
        val ktorUrl = Url(original.url.toString())
        val header = headerProvider.authHeader(ktorUrl, original.method)

        val response = chain.send(
            header?.let { original.newBuilder().header(HEADER, it).build() } ?: original,
        )

        if (!headerProvider.isAuthRejection(ktorUrl, response.code)) {
            return response
        }

        // issue #329 — a challenge to answer comes first; else a refreshed token, as before.
        val next = response.header(CHALLENGE)
            ?.let { headerProvider.answerChallenge(ktorUrl, original.method, it) }
            ?: header?.let { headerProvider.refreshAuthHeader(ktorUrl, it) }
        if (next == null || next == header) {
            if (header != null) Log.i(TAG, "${response.code} on ${original.url.encodedPath} and no refreshed token")
            return response
        }
        response.close()
        return chain.send(original.newBuilder().header(HEADER, next).build())
    }

    /** issue #329 — see [STALE_CONNECTION_RETRIES]. */
    private fun Interceptor.Chain.send(request: Request): Response {
        var response = proceed(request)
        var retries = 0
        while (response.code == HttpURLConnection.HTTP_CLIENT_TIMEOUT && request.method in READS &&
            retries++ < STALE_CONNECTION_RETRIES
        ) {
            response.close()
            response = proceed(request)
        }
        return response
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

    private companion object {
        const val HEADER = "Authorization"
        const val CHALLENGE = "WWW-Authenticate"
        const val TAG = "DexxiconAuth"
        val READS = setOf("GET", "HEAD")
    }
}
