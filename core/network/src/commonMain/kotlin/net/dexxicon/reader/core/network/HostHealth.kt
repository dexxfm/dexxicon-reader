package net.dexxicon.reader.core.network

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Clock
import kotlinx.io.IOException

/**
 * issue #507 — hosts that just failed to answer. A server that's down behind a reverse proxy
 * can take a timeout per request, and a screen asks it many things in a row, so one dead
 * server kept a list spinning for minutes. Once a request to a host fails before an answer
 * (refused, timed out, no route) or a proxy says the server behind it is down (502–504), the
 * next requests to that host fail at once, with the first failure's reason, for a cooldown
 * that starts at [cooldownMillis] and doubles while the host keeps failing, up to
 * [maxCooldownMillis]. Any answer from the host clears it, and so does [clear] (pull to refresh).
 *
 * issue #659 — a request that only asks the phone's own cache ([isCacheOnly]: Coil asks for a
 * cover that way while the phone is offline) never reaches the host, so neither its miss
 * (OkHttp answers it with 504 itself) nor its hit says anything about the host.
 *
 * Hosts are `scheme://host:port` ([endpointOf]): issue #563 — an address typed without a scheme
 * is tried over HTTPS and then HTTP on the same port, and the HTTPS attempt's TLS failure mustn't
 * turn the HTTP one away before it's sent.
 */
@OptIn(ExperimentalAtomicApi::class)
class HostHealth(
    private val cooldownMillis: Long = DEFAULT_COOLDOWN_MILLIS,
    private val maxCooldownMillis: Long = MAX_COOLDOWN_MILLIS,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private class Down(val until: Long, val reason: String, val failures: Int)

    private val down = AtomicReference<Map<String, Down>>(emptyMap())

    /** The failure to throw instead of asking [host], or null when it may be asked. */
    fun refusal(host: String): ServerUnreachableException? {
        val entry = down.load()[key(host)] ?: return null
        // Past its cooldown the host is asked again; the entry stays, so another failure backs off longer.
        if (now() >= entry.until) return null
        return ServerUnreachableException(host.substringAfter("://"), entry.reason)
    }

    /** [host] didn't answer, for [reason]. */
    fun markDown(host: String, reason: String) {
        val at = now()
        update { map ->
            val previous = map[key(host)]
            // Requests already on their way when the host went down fail too; they don't count again.
            if (previous != null && at < previous.until) return@update map
            val failures = (previous?.failures ?: 0) + 1
            val cooldown = (cooldownMillis shl (failures - 1).coerceAtMost(MAX_DOUBLINGS)).coerceAtMost(maxCooldownMillis)
            map + (key(host) to Down(at + cooldown, reason, failures))
        }
    }

    /** [host] answered. */
    fun markUp(host: String) {
        if (key(host) in down.load()) update { it - key(host) }
    }

    /** Forget every failure: the user asked to try again. */
    fun clear() = down.store(emptyMap())

    private inline fun update(change: (Map<String, Down>) -> Map<String, Down>) {
        while (true) {
            val before = down.load()
            if (down.compareAndSet(before, change(before))) return
        }
    }

    private fun key(host: String) = host.lowercase()

    companion object {
        /**
         * issue #659 — the first wait matches the 10 s connection timeout, so a server that isn't
         * answering costs at most one timeout per wait, and the longest wait (10, 20, then 30 s)
         * is twice the 15 s a combined list waits for one server. A server that comes back is
         * asked again within 30 s at most; it used to be up to 2 minutes.
         */
        const val DEFAULT_COOLDOWN_MILLIS = 10_000L
        const val MAX_COOLDOWN_MILLIS = 30_000L
        private const val MAX_DOUBLINGS = 10

        /** One for the whole app, so every client (API, covers, reader) shares what it learns. */
        val shared = HostHealth()

        /**
         * issue #659 — a request whose `Cache-Control` says `only-if-cached` is answered from the
         * phone's cache or not at all: it never goes to the host.
         */
        fun isCacheOnly(cacheControl: String?): Boolean =
            cacheControl?.split(',')?.any { it.trim().equals("only-if-cached", ignoreCase = true) } == true

        /** A proxy answering for a server that's down behind it. */
        fun isGatewayFailure(status: Int): Boolean = status == 502 || status == 503 || status == 504

        /** `scheme://host:port` of [url], the way [HostHealth] keys hosts; null when it can't be read. */
        fun hostOf(url: String): String? = if (url.isBlank() || "://" !in url) {
            null
        } else {
            runCatching { io.ktor.http.Url(url).let { endpointOf(it.protocol.name, it.host, it.port) } }.getOrNull()
        }

        /** The key for a request to [host] on [port] over [scheme]. */
        fun endpointOf(scheme: String, host: String, port: Int): String = "${scheme.lowercase()}://$host:$port"
    }
}

/** issue #507 — [host] failed to answer a moment ago, so it isn't asked again yet. */
class ServerUnreachableException(val host: String, reason: String) :
    IOException("$host isn't answering ($reason)")
