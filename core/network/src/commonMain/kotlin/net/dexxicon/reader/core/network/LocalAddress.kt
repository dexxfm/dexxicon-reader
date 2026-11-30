package net.dexxicon.reader.core.network

/*
 * issue #430 — which server addresses are on the local network. Android 17 only lets an app reach
 * those once the user allows it, so the app has to know when to ask.
 */

/** The host in a server address as typed or saved: no scheme, account, port, path or brackets. */
fun serverHost(address: String): String {
    val authority = address.trim()
        .substringAfter("://")
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .substringAfterLast('@')
    return when {
        authority.startsWith("[") -> authority.substringAfter('[').substringBefore(']')
        // Two or more colons without brackets is a bare IPv6 address, with no port to drop.
        authority.count { it == ':' } > 1 -> authority
        else -> authority.substringBefore(':')
    }
}

/**
 * Whether [ip], an address written in numbers, belongs to a local network: the private and
 * link-local ranges. Loopback isn't one.
 */
fun isLocalNetworkIp(ip: String): Boolean {
    val bare = ip.substringBefore('%').lowercase()
    if (':' in bare) {
        if (bare.startsWith("::ffff:") && '.' in bare) return isLocalNetworkIp(bare.removePrefix("::ffff:"))
        // Link-local fe80::/10 and unique local fc00::/7.
        val first = bare.substringBefore(':').toIntOrNull(16) ?: return false
        return first in 0xfe80..0xfebf || first in 0xfc00..0xfdff
    }
    val parts = bare.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4 || parts.any { it !in 0..255 }) return false
    val (a, b) = parts
    return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
}

/**
 * Whether the server at [address] is on the local network. A name is looked up with [resolve],
 * since a public-looking name can point at a home server.
 */
fun isLocalNetworkAddress(address: String, resolve: (String) -> List<String>): Boolean {
    val host = serverHost(address)
    return when {
        host.isEmpty() -> false
        host.endsWith(".local", ignoreCase = true) -> true
        ':' in host || host.all { it.isDigit() || it == '.' } -> isLocalNetworkIp(host)
        else -> {
            val found = runCatching { resolve(host) }.getOrDefault(emptyList())
            // A one-word name nothing resolves is most likely a machine on the home network.
            if (found.isEmpty()) '.' !in host && host != "localhost" else found.any(::isLocalNetworkIp)
        }
    }
}

/** The Android version (17) from which the local network needs the user's permission. */
private const val LOCAL_NETWORK_PERMISSION_SDK = 37

/** Whether an Android of [sdkInt] still has to ask for local network access. */
fun mustAskForLocalNetwork(sdkInt: Int, granted: Boolean): Boolean =
    sdkInt >= LOCAL_NETWORK_PERMISSION_SDK && !granted
