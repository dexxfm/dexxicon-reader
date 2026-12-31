package net.dexxicon.reader.shared.home

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #930 — Home asks the servers again when they change. */
@OptIn(ExperimentalCoroutinesApi::class)
class RefreshOnServerChangeTest {
    private val servers = MutableStateFlow(emptySet<String>())
    private val refreshing = MutableStateFlow(false)
    private var refreshes = 0

    @Test
    fun aServerAddedInTheWelcomeRefreshesHomeOnceItIsSaved() = runTest {
        backgroundScope.launch { refreshOnServerChange(servers, refreshing) { refreshes++ } }
        runCurrent()
        advanceTimeBy(SERVER_SETTLE_MS * 2)
        assertEquals(0, refreshes, "the servers there at the start are already asked")

        servers.value = setOf("a")
        runCurrent()
        assertEquals(0, refreshes, "its password is saved just after it")
        advanceTimeBy(SERVER_SETTLE_MS + 1)
        assertEquals(1, refreshes)
    }

    @Test
    fun aPassAlreadyRunningIsWaitedFor() = runTest {
        backgroundScope.launch { refreshOnServerChange(servers, refreshing) { refreshes++ } }
        runCurrent()
        refreshing.value = true
        servers.value = setOf("a")
        advanceTimeBy(SERVER_SETTLE_MS * 3)
        assertEquals(0, refreshes)
        refreshing.value = false
        runCurrent()
        assertEquals(1, refreshes)
    }
}
