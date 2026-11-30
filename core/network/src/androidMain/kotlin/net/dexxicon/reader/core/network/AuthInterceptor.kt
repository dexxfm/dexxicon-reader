package net.dexxicon.reader.core.network

import android.util.Log
import io.ktor.http.Url
import okhttp3.Interceptor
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

        if (original.header(HEADER) != null || isAuthEndpoint(original.url.encodedPath)) {
            return chain.proceed(original)
        }

        val headerProvider = provider.get()
        // AuthHeaderProvider is now KMP (io.ktor.http.Url), so the OkHttp-typed request URL
        // this interceptor operates on needs converting at this one boundary.
        val ktorUrl = Url(original.url.toString())
        val header = headerProvider.authHeader(ktorUrl)
            ?: return chain.proceed(original)

        val response = chain.proceed(original.newBuilder().header(HEADER, header).build())

        if (response.code != HttpURLConnection.HTTP_UNAUTHORIZED) {
            return response
        }

        val refreshed = headerProvider.refreshAuthHeader(ktorUrl, header)
        if (refreshed == null || refreshed == header) {
            Log.i(TAG, "401 on ${original.url.encodedPath} and no refreshed token")
            return response
        }
        response.close()
        return chain.proceed(original.newBuilder().header(HEADER, refreshed).build())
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
        const val TAG = "DexxiconAuth"
    }
}
