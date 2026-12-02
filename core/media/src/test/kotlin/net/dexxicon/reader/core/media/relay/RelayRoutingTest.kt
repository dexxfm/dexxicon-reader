package net.dexxicon.reader.core.media.relay

import com.google.common.truth.Truth.assertThat
import java.net.InetAddress
import org.junit.Test

class RelayRoutingTest {

    private fun ip(text: String): InetAddress = InetAddress.getByName(text)
    private fun link(text: String, prefix: Int = 24) = LocalLink(ip(text), prefix)

    @Test
    fun `the address on the device's subnet is used`() {
        val links = listOf(link("10.0.0.5"), link("192.168.1.7"))

        assertThat(pickRelayAddress(links, ip("192.168.1.40"))).isEqualTo(ip("192.168.1.7"))
    }

    @Test
    fun `the subnet's size decides what it holds`() {
        val links = listOf(link("10.0.0.5"), link("192.168.5.7", prefix = 22))

        assertThat(pickRelayAddress(links, ip("192.168.7.40"))).isEqualTo(ip("192.168.5.7"))
        assertThat(pickRelayAddress(links, ip("192.168.8.40"))).isEqualTo(ip("10.0.0.5"))
    }

    @Test
    fun `a device elsewhere gets the first address`() {
        assertThat(pickRelayAddress(listOf(link("192.168.1.7")), ip("192.168.2.40"))).isEqualTo(ip("192.168.1.7"))
        assertThat(pickRelayAddress(listOf(link("192.168.1.7")), null)).isEqualTo(ip("192.168.1.7"))
    }

    @Test
    fun `IPv6 and loopback addresses aren't served from`() {
        val links = listOf(link("fe80::1", 64), link("127.0.0.1", 8), link("192.168.1.7"))

        assertThat(pickRelayAddress(links, null)).isEqualTo(ip("192.168.1.7"))
        assertThat(pickRelayAddress(links.take(2), null)).isNull()
    }

    @Test
    fun `no network is no address`() {
        assertThat(pickRelayAddress(emptyList(), ip("192.168.1.40"))).isNull()
    }

    @Test
    fun `ranges as receivers write them`() {
        assertThat(parseRange("bytes=0-")).isEqualTo(HttpRange(0, null))
        assertThat(parseRange("bytes=10-20")).isEqualTo(HttpRange(10, 20))
        assertThat(parseRange(" Bytes=-500 ")).isEqualTo(HttpRange(null, null, suffix = 500))
    }

    @Test
    fun `what can't be read is ignored`() {
        listOf(null, "", "bytes=", "bytes=a-b", "bytes=5", "bytes=9-3", "bytes=0-1,4-5", "items=0-1")
            .forEach { assertThat(parseRange(it)).isNull() }
    }

    @Test
    fun `a range is cut to what there is`() {
        assertThat(answerRange(HttpRange(90, 500), 100)).isEqualTo(RangeAnswer.Part(90, 99))
        assertThat(answerRange(HttpRange(null, null, suffix = 500), 100)).isEqualTo(RangeAnswer.Part(0, 99))
        assertThat(RangeAnswer.Part(90, 99).length).isEqualTo(10)
    }

    @Test
    fun `nothing to give is unsatisfiable`() {
        assertThat(answerRange(HttpRange(100, null), 100)).isEqualTo(RangeAnswer.Unsatisfiable)
        assertThat(answerRange(HttpRange(null, null, suffix = 0), 100)).isEqualTo(RangeAnswer.Unsatisfiable)
    }

    @Test
    fun `no range, or no length, is the whole thing`() {
        assertThat(answerRange(null, 100)).isEqualTo(RangeAnswer.Whole)
        assertThat(answerRange(HttpRange(10, null), null)).isEqualTo(RangeAnswer.Whole)
    }
}
