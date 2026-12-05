package net.dexxicon.reader.core.network

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response

/**
 * issue #507 — [HostHealth] for everything on Android's shared OkHttp client: covers, the
 * readers' streams and downloads as well as the API calls Ktor makes through it. A host that
 * just failed to answer is refused at once for a few seconds instead of costing each request
 * another timeout.
 */
class HostHealthInterceptor(private val health: HostHealth = HostHealth.shared) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        val host = HostHealth.endpointOf(url.scheme, url.host, url.port)
        health.refusal(host)?.let { throw it }
        val response = try {
            chain.proceed(chain.request())
        } catch (e: IOException) {
            // "Canceled" is the app giving up on the request, not the server failing to answer.
            if (e !is ServerUnreachableException && !chain.call().isCanceled()) {
                health.markDown(host, unreachableReason(e))
            }
            throw e
        }
        if (HostHealth.isGatewayFailure(response.code)) health.markDown(host, "HTTP ${response.code}") else health.markUp(host)
        return response
    }
}
