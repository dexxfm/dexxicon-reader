package net.dexxicon.reader.core.network

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalNetworkPermissionTest {
    @Test
    fun android17WithoutThePermissionHasToAsk() {
        assertTrue(mustAskForLocalNetwork(sdkInt = 37, granted = false))
    }

    @Test
    fun onceAllowedThereIsNothingToAsk() {
        assertFalse(mustAskForLocalNetwork(sdkInt = 37, granted = true))
    }

    @Test
    fun earlierVersionsHaveNothingToAskFor() {
        assertFalse(mustAskForLocalNetwork(sdkInt = 36, granted = false))
    }
}
