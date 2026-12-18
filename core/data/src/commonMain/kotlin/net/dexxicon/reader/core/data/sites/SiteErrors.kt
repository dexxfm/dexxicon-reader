package net.dexxicon.reader.core.data.sites

import kotlinx.io.IOException
import net.dexxicon.reader.core.data.hardcover.HardcoverErrors
import net.dexxicon.reader.core.network.ServerUnreachableException
import net.dexxicon.reader.core.serverapi.anilist.AniListApiException
import net.dexxicon.reader.core.serverapi.anilist.AniListAuthException
import net.dexxicon.reader.core.serverapi.comicvine.ComicVineApiException
import net.dexxicon.reader.core.serverapi.comicvine.ComicVineKeyException
import net.dexxicon.reader.core.serverapi.mal.MalApiException
import net.dexxicon.reader.core.serverapi.mal.MalAuthException
import net.dexxicon.reader.core.serverapi.metron.MetronApiException
import net.dexxicon.reader.core.serverapi.metron.MetronAuthException
import net.dexxicon.reader.core.serverapi.readwise.ReadwiseApiException
import net.dexxicon.reader.core.serverapi.readwise.ReadwiseAuthException

/**
 * issues #585, #586, #587 — what went wrong with a reading site, said so a reader knows what
 * to do, like [HardcoverErrors]: offline, the site slow or down, its request limit, a sign-in,
 * key or token that stopped working, or what the site itself said.
 */
object SiteErrors {

    fun describe(e: Throwable): String = when (e) {
        is SiteDownException -> e.cause?.let(::describe) ?: timeout(e.site)
        is SiteTimeoutException -> timeout(e.site)
        is SiteSignedOutException -> "You're not connected to ${e.site}. Connect in Settings › Reading sites."
        is MalAuthException -> "Your MyAnimeList sign-in has run out. Sign in again in Settings › Reading sites › MyAnimeList."
        is AniListAuthException -> "Your AniList sign-in has run out. Sign in again in Settings › Reading sites › AniList."
        is ComicVineKeyException -> "Comic Vine turned your key down. Check it in Settings › Reading sites › Comic Vine."
        is MetronAuthException -> "Metron turned your token down. Check it in Settings › Reading sites › Metron."
        // issue #796
        is ReadwiseAuthException -> "Readwise turned the token down. Check that it's copied in full, or get a new one on readwise.io."
        is MalApiException -> http("MyAnimeList", e.status, e.message, "MyAnimeList's request limit was reached. Try again in a few minutes.")
        is AniListApiException -> http(
            "AniList", e.status, e.message,
            "AniList is busy. Try again in a minute.",
        )
        is ComicVineApiException -> http("Comic Vine", e.status, e.message, "Comic Vine's limit of 200 requests an hour was reached. Try again later.")
        is MetronApiException -> http(
            "Metron", e.status, e.message,
            e.retryAfterSeconds?.let { "Metron's request limit was reached. Try again in ${waitText(it)}." }
                ?: "Metron's request limit was reached. Try again in a minute.",
        )
        is ReadwiseApiException -> http(
            "Readwise", e.status, e.message,
            e.retryAfterSeconds?.let { "Readwise asked the app to slow down. It tries again in ${waitText(it)}." }
                ?: "Readwise asked the app to slow down. It tries again in a minute.",
        )
        is ServerUnreachableException -> "The site isn't answering right now. Check your connection, or try again in a minute."
        is IOException -> when {
            HardcoverErrors.looksLikeTimeout(e) -> "The site took too long to answer. Check your connection, or try again in a moment."
            HardcoverErrors.looksOffline(e) -> "You're offline. Connect to the internet and try again."
            // issue #597 — the raw cause names hosts and IP addresses; keep it plain.
            else -> "Couldn't reach the site. Check your connection, or try again in a minute."
        }
        else -> "Something went wrong: ${HardcoverErrors.firstLine(e)}."
    }

    /** Whether [e] says the site can't be reached at all (so asking again soon is pointless). */
    fun isUnreachable(e: Throwable): Boolean = when (e) {
        is SiteTimeoutException, is SiteDownException, is ServerUnreachableException -> true
        is MalApiException -> busy(e.status)
        is AniListApiException -> busy(e.status)
        is ComicVineApiException -> busy(e.status)
        is MetronApiException -> busy(e.status)
        is ReadwiseApiException -> busy(e.status)
        is MalAuthException, is AniListAuthException, is ComicVineKeyException, is MetronAuthException, is ReadwiseAuthException, is SiteSignedOutException -> false
        is IOException -> true
        else -> HardcoverErrors.looksLikeTimeout(e)
    }

    /** Whether [e] means the saved sign-in, key or token no longer works. */
    fun isSignedOut(e: Throwable): Boolean =
        e is MalAuthException || e is AniListAuthException || e is ComicVineKeyException || e is MetronAuthException || e is ReadwiseAuthException || e is SiteSignedOutException

    private fun busy(status: Int?) = status == 429 || (status ?: 0) >= 500

    private fun http(site: String, status: Int?, message: String?, limit: String): String = when (status) {
        429 -> limit
        404 -> "$site doesn't have that any more."
        null -> "$site turned the request down: ${message.orEmpty().trimEnd('.')}."
        in 500..599 -> "$site is having trouble right now (HTTP $status). Try again later."
        else -> "$site answered with an error (HTTP $status)."
    }

    private fun timeout(site: String) = "$site took too long to answer. Check your connection, or try again in a moment."

    private fun waitText(seconds: Int): String = when {
        seconds < 90 -> "a minute"
        seconds < 3600 -> "${(seconds + 59) / 60} minutes"
        else -> "${(seconds + 3599) / 3600} hours"
    }
}
