package net.dexxicon.reader.core.data.sites

import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * issues #585, #586, #587 — every request to a reading site goes through [call], the way
 * Hardcover's do through HardcoverAccount.call:
 *  - keeps under the site's request limit over any rolling minute (and second, for Jikan's
 *    3 a second), so a screen's few calls go at once but a long sync never trips the limit;
 *    background work ([SiteBackground]) keeps to a smaller share so screens never wait;
 *  - gives each request [callTimeoutMillis];
 *  - after the site fails to answer, fails the next [downMillis] of calls at once instead of
 *    making each wait again ([retryNow] clears that for a Retry the user asked for).
 */
class SiteCaller(
    val site: String,
    private val now: () -> Long,
    private val perMinute: Int,
    private val backgroundPerMinute: Int = perMinute * 2 / 3,
    private val perSecond: Int? = null,
    private val callTimeoutMillis: Long = 15_000,
    private val downMillis: Long = 20_000,
) {
    private val paceLock = Mutex()
    private val sent = ArrayDeque<Long>()

    @Volatile private var downUntil = 0L
    @Volatile private var downError: Throwable? = null

    suspend fun <T> call(block: suspend () -> T): T {
        downError?.takeIf { now() < downUntil }?.let { throw SiteDownException(site, it) }
        return try {
            timed { pace(); block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (SiteErrors.isUnreachable(e) && e !is SiteDownException) {
                downError = e
                downUntil = now() + downMillis
            }
            throw e
        }
    }

    fun retryNow() {
        downUntil = 0
        downError = null
    }

    private suspend fun <T> timed(block: suspend () -> T): T = try {
        withTimeout(callTimeoutMillis) { block() }
    } catch (e: TimeoutCancellationException) {
        throw SiteTimeoutException(site, (callTimeoutMillis / 1000).toInt())
    }

    private suspend fun pace() {
        val limit = if (currentCoroutineContext()[SiteBackground.Key] != null) backgroundPerMinute else perMinute
        while (true) {
            val wait = paceLock.withLock {
                val t = now()
                while (sent.isNotEmpty() && t - sent.first() >= MINUTE) sent.removeFirst()
                val inLastSecond = perSecond?.let { sent.count { t - it < SECOND } } ?: 0
                when {
                    sent.size >= limit -> sent.first() + MINUTE - t
                    perSecond != null && inLastSecond >= perSecond -> sent.first { t - it < SECOND }.let { SECOND - (t - it) }
                    else -> {
                        sent.addLast(t)
                        0L
                    }
                }
            }
            if (wait <= 0) return
            delay(wait)
        }
    }

    private companion object {
        const val MINUTE = 60_000L
        const val SECOND = 1_000L
    }
}

/** Marks site calls made by background work (sync), which keep to a smaller share. */
object SiteBackground : CoroutineContext.Element {
    object Key : CoroutineContext.Key<SiteBackground>

    override val key: CoroutineContext.Key<*> get() = Key
}

/** A site call that ran past [SiteCaller]'s per-call limit. */
class SiteTimeoutException(val site: String, seconds: Int) : Exception("$site didn't answer within $seconds seconds")

/** [site] failed to answer a moment ago, so this call didn't try again; [cause] is why. */
class SiteDownException(val site: String, cause: Throwable) : Exception(cause.message, cause)

/** Not signed in to [site] (or its key or token was removed). */
class SiteSignedOutException(val site: String) : Exception("Not connected to $site")
