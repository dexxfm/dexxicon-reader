package net.dexxicon.reader.core.data.auth

import io.ktor.http.Url
import net.dexxicon.reader.core.model.Server

/**
 * issue #578 — which saved server an address belongs to.
 *
 * Servers used to be told apart by host and port alone, so two servers on one host under
 * different paths (`/kavita` and `/komga` behind one reverse proxy) shared one sign-in: every
 * request went out with whichever was saved last. Now the server whose own address is the
 * longest match for a request wins, and only an address under none of them falls back to the
 * host (a server's link that leaves its own path).
 *
 * Two entries at the very same address can't be told apart this way, so Add server refuses a
 * second one ([takenBy]).
 */
object ServerAddresses {

    /** The saved server [url] belongs to, or null when it's on none of their hosts. */
    fun serverFor(servers: List<Server>, url: Url): Server? {
        val candidates = servers.mapNotNull { server -> parse(server.baseUrl)?.let { server to it } }
            .filter { (_, base) -> sameHost(base, url) }
        if (candidates.isEmpty()) return null
        val path = segments(url.encodedPath)
        return candidates
            .filter { (_, base) -> path.startsWith(segments(base.encodedPath)) }
            .maxByOrNull { (_, base) -> segments(base.encodedPath).size }
            ?.first
            // Off every server's path: the one at the host's root, else the shortest path
            // (the first in the app's order when two are as short).
            ?: candidates.minByOrNull { (_, base) -> segments(base.encodedPath).size }?.first
    }

    /**
     * The saved server (other than [exceptId], the one being edited) already at [address], or
     * null. Addresses match whatever the case of the host, a default port written out, or a
     * trailing slash.
     */
    fun takenBy(servers: List<Server>, address: String, exceptId: String? = null): Server? {
        val wanted = parse(address) ?: return null
        return servers.firstOrNull { server ->
            server.id != exceptId && parse(server.baseUrl)?.let { sameAddress(it, wanted) } == true
        }
    }

    /** What Add server says when [existing] already uses the address. */
    fun takenMessage(existing: Server): String =
        "${existing.displayName} already uses this address. The app signs in to a server with one account at a time: " +
            "to use another account, edit ${existing.displayName} in Settings › Servers."

    private fun parse(address: String): Url? =
        runCatching { Url(address.trim()) }.getOrNull()?.takeIf { it.host.isNotBlank() }

    private fun sameHost(a: Url, b: Url): Boolean = a.host.equals(b.host, ignoreCase = true) && a.port == b.port

    private fun sameAddress(a: Url, b: Url): Boolean =
        // Not the scheme: http and https on one host and port are one server to the lookup.
        sameHost(a, b) && segments(a.encodedPath) == segments(b.encodedPath)

    private fun segments(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }

    private fun List<String>.startsWith(prefix: List<String>): Boolean =
        size >= prefix.size && subList(0, prefix.size) == prefix
}
