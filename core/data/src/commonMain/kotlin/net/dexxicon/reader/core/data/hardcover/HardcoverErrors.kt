package net.dexxicon.reader.core.data.hardcover

import kotlinx.io.IOException
import net.dexxicon.reader.core.network.ServerUnreachableException
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApiException
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverAuthException

/** A Hardcover call that ran past [HardcoverAccount]'s per-call limit. */
class HardcoverTimeoutException(seconds: Int) : Exception("Hardcover didn't answer within $seconds seconds")

/**
 * issue #568 — what went wrong with Hardcover, said so a reader knows what to do: offline,
 * Hardcover slow or down, its request limit, a sign-in that ran out, or what Hardcover itself
 * said. Every Hardcover screen shows its failures through here.
 */
object HardcoverErrors {

    fun describe(e: Throwable): String = when (e) {
        is HardcoverTimeoutException, is HardcoverDownException -> e.cause?.let(::describe) ?: timeout()
        is HardcoverAuthException -> "Your Hardcover sign-in has run out. Sign in again in Settings › Hardcover."
        is HardcoverApiException -> when (val status = e.status) {
            429 -> "Hardcover's limit of 60 requests a minute was reached. Try again in a minute."
            null -> "Hardcover turned the request down: ${e.message.orEmpty().trimEnd('.')}."
            in 500..599 -> "Hardcover is having trouble right now (HTTP $status). Try again later."
            else -> "Hardcover answered with an error (HTTP $status)."
        }
        is ServerUnreachableException -> "Hardcover isn't answering right now. Check your connection, or try again in a minute."
        is IOException -> when {
            looksLikeTimeout(e) -> timeout()
            looksOffline(e) -> OFFLINE
            else -> "Couldn't reach Hardcover: ${firstLine(e)}."
        }
        else -> if (looksLikeTimeout(e)) timeout() else "Something went wrong with Hardcover: ${firstLine(e)}."
    }

    /** Whether [e] says Hardcover can't be reached at all (so asking again soon is pointless). */
    fun isUnreachable(e: Throwable): Boolean = when (e) {
        is HardcoverTimeoutException, is HardcoverDownException, is ServerUnreachableException -> true
        is HardcoverApiException -> e.status == 429 || (e.status ?: 0) >= 500
        is HardcoverAuthException -> false
        is IOException -> true
        else -> looksLikeTimeout(e)
    }

    private fun timeout() = "Hardcover took too long to answer. Check your connection, or try again in a moment."

    private const val OFFLINE = "You're offline, so Hardcover can't be reached. Connect to the internet and try again."

    internal fun looksOffline(e: Throwable): Boolean {
        val text = "${e::class.simpleName} ${e.message}".lowercase()
        return listOf("unknownhost", "unable to resolve host", "no address associated", "offline", "-1009", "network is unreachable")
            .any { it in text }
    }

    internal fun looksLikeTimeout(e: Throwable) = e::class.simpleName.orEmpty().contains("Timeout")

    internal fun firstLine(e: Throwable): String =
        e.message?.lineSequence()?.first()?.take(120)?.trimEnd('.')?.takeIf { it.isNotBlank() } ?: (e::class.simpleName ?: "unknown error")
}

/** Hardcover failed to answer a moment ago, so this call didn't try again; [cause] is why. */
class HardcoverDownException(cause: Throwable) : Exception(cause.message, cause)
