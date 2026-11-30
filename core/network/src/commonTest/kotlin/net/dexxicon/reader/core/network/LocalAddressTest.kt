package net.dexxicon.reader.core.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalAddressTest {
    private val unresolvable: (String) -> List<String> = { error("no such host") }

    @Test
    fun readsTheHostFromAnAddressHoweverItIsTyped() {
        assertEquals("192.168.1.5", serverHost("http://192.168.1.5:6060/books"))
        assertEquals("nas.local", serverHost("  nas.local:8080 "))
        assertEquals("books.example.com", serverHost("https://reader:secret@books.example.com/opds?x=1"))
        assertEquals("fd00::5", serverHost("http://[fd00::5]:80/"))
        assertEquals("fe80::1", serverHost("fe80::1"))
    }

    @Test
    fun knowsThePrivateAndLinkLocalRanges() {
        listOf("10.0.2.2", "172.16.0.1", "172.31.255.254", "192.168.0.10", "169.254.3.4", "fe80::1%wlan0", "fd12::7", "::ffff:192.168.1.1")
            .forEach { assertTrue(isLocalNetworkIp(it), it) }
        listOf("8.8.8.8", "172.32.0.1", "172.15.0.1", "192.169.0.1", "127.0.0.1", "100.100.1.1", "::1", "2001:db8::1", "nas", "300.1.1.1")
            .forEach { assertFalse(isLocalNetworkIp(it), it) }
    }

    @Test
    fun aLocalNameOrNumberNeedsNoLookup() {
        assertTrue(isLocalNetworkAddress("http://nas.local:8080", unresolvable))
        assertTrue(isLocalNetworkAddress("192.168.1.5:6060", unresolvable))
        assertFalse(isLocalNetworkAddress("https://93.184.216.34", unresolvable))
    }

    @Test
    fun aNameIsLocalWhenItPointsAtALocalAddress() {
        assertTrue(isLocalNetworkAddress("https://books.example.com") { listOf("192.168.1.20") })
        assertFalse(isLocalNetworkAddress("https://books.example.com") { listOf("93.184.216.34") })
    }

    @Test
    fun anUnresolvedNameIsLocalOnlyIfItIsOneWord() {
        assertTrue(isLocalNetworkAddress("http://nas:8080", unresolvable))
        assertFalse(isLocalNetworkAddress("https://books.example.com", unresolvable))
        assertFalse(isLocalNetworkAddress("http://localhost:8080", unresolvable))
        assertFalse(isLocalNetworkAddress("", unresolvable))
    }
}
