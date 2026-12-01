package net.dexxicon.reader.core.media.relay

import java.net.Inet4Address
import java.net.InetAddress

/** One of this phone's addresses on a Wi-Fi or wired network, with its subnet's size. */
internal data class LocalLink(val address: InetAddress, val prefixLength: Int)

/**
 * The address to serve a Cast device from: the one on its subnet, or else the first, since a
 * device on another subnet may still be able to route to it. IPv4 only, which every Cast device
 * speaks. Null with no usable address, as on mobile data.
 */
internal fun pickRelayAddress(links: List<LocalLink>, device: InetAddress?): InetAddress? {
    val usable = links.filter { it.address is Inet4Address && !it.address.isLoopbackAddress }
    val sameSubnet = device?.let { d -> usable.firstOrNull { it.reaches(d) } }
    return (sameSubnet ?: usable.firstOrNull())?.address
}

private fun LocalLink.reaches(other: InetAddress): Boolean {
    val mine = address.address
    val theirs = other.address
    if (mine.size != theirs.size) return false
    return (0 until prefixLength.coerceIn(0, mine.size * 8)).all { bit ->
        val mask = 0x80 ushr (bit % 8)
        (mine[bit / 8].toInt() and mask) == (theirs[bit / 8].toInt() and mask)
    }
}
