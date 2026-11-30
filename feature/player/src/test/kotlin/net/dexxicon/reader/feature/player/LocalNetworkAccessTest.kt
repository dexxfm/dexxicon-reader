package net.dexxicon.reader.feature.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LocalNetworkAccessTest {

    @Test
    fun `Android 17 without the permission has to ask`() {
        assertThat(mustAskForLocalNetwork(sdkInt = 37, granted = false)).isTrue()
    }

    @Test
    fun `once allowed there's nothing to ask`() {
        assertThat(mustAskForLocalNetwork(sdkInt = 37, granted = true)).isFalse()
    }

    @Test
    fun `earlier versions have nothing to ask for`() {
        assertThat(mustAskForLocalNetwork(sdkInt = 36, granted = false)).isFalse()
    }
}
