package net.dexxicon.reader.core.media

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OutputFollowerTest {
    private val bluetooth = setOf(10, 11, 20)
    private val isBluetooth: (Int) -> Boolean = { it in bluetooth }

    @Test
    fun `outputs already connected at start aren't followed`() {
        val follower = OutputFollower(connectedAtStart = listOf(1, 10, 11))
        // What Android reports straight after registering.
        assertThat(follower.toFollow(listOf(1, 10, 11), isBluetooth)).isNull()
    }

    @Test
    fun `an output connected later is followed`() {
        val follower = OutputFollower(connectedAtStart = listOf(1, 10))
        assertThat(follower.toFollow(listOf(20), isBluetooth)).isEqualTo(20)
    }

    @Test
    fun `only a kind worth following is followed`() {
        val follower = OutputFollower(connectedAtStart = listOf(1))
        assertThat(follower.toFollow(listOf(5), isBluetooth)).isNull()
        assertThat(follower.toFollow(listOf(5, 20), isBluetooth)).isEqualTo(20)
    }

    @Test
    fun `one that left and came back is followed`() {
        val follower = OutputFollower(connectedAtStart = listOf(1, 10))
        follower.removed(listOf(10))
        assertThat(follower.toFollow(listOf(10), isBluetooth)).isEqualTo(10)
    }
}
