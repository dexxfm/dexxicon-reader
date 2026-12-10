package net.dexxicon.reader.core.data.webdav

import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.CancellationException
import net.dexxicon.reader.core.serverapi.webdav.NotWebDavException
import kotlin.io.encoding.Base64

/**
 * issue #616 — Add server's (and Turn on's) check of a WebDAV address: its top folder must list.
 * An address typed without `http://` or `https://` tries HTTPS, then HTTP (issue #267's rule).
 */
object WebDavConnection {

    sealed interface Result {
        /** It listed; [url] is the address that answered, scheme included. */
        data class Connected(val url: String) : Result
        data class Failed(val message: String) : Result
    }

    /** The addresses to try for what was typed, in order. */
    fun candidates(typed: String): List<String> {
        val t = typed.trim().trimEnd('/')
        return if (t.startsWith("http://", true) || t.startsWith("https://", true)) listOf(t)
        else listOf("https://$t", "http://$t")
    }

    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    fun basicAuthorization(username: String, password: String): String? =
        username.takeIf { it.isNotBlank() }?.let { "Basic " + Base64.Default.encode("$it:$password".encodeToByteArray()) }

    /** Lists the top folder of each candidate until one answers; [list] takes the address and the sign-in. */
    suspend fun test(
        typed: String,
        authorization: String?,
        list: suspend (baseUrl: String, authorization: String?) -> Unit,
    ): Result {
        var unreachable: Throwable? = null
        for (url in candidates(typed)) {
            try {
                list(url, authorization)
                return Result.Connected(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ResponseException) {
                return Result.Failed(failure(e))
            } catch (e: NotWebDavException) {
                return Result.Failed(failure(e))
            } catch (e: Exception) {
                unreachable = e
            }
        }
        return Result.Failed(failure(unreachable))
    }

    /** Why a WebDAV address couldn't be used, in the form's words. */
    fun failure(e: Throwable?): String = when (e) {
        is ResponseException -> when (val status = e.response.status.value) {
            401, 403 -> "The server didn't accept that username and password."
            404, 405, 501 -> NOT_WEBDAV
            else -> "The server returned HTTP $status. Check the address."
        }
        is NotWebDavException -> NOT_WEBDAV
        else -> "Couldn't reach the server" + (e?.message?.let { " ($it)" } ?: "") + "."
    }

    const val NOT_WEBDAV = "That address isn't a WebDAV folder. Enter the WebDAV address shown in your file server's settings."
}
