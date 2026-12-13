package net.dexxicon.reader.shared.reader

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderScreenOnControllerTest {
    @Test
    fun `activity renews the ten minute timeout and can reenable after expiry`() = runTest {
        var screenOn = false
        val controller = ReaderScreenOnController(this, { testScheduler.currentTime }) { screenOn = it }
        controller.setEnabled(true)
        assertFalse(screenOn)
        controller.setForeground(true)
        assertTrue(screenOn)
        runCurrent()
        advanceTimeBy(599_999)
        runCurrent()
        assertTrue(screenOn)
        controller.activity()
        runCurrent()
        advanceTimeBy(599_999)
        runCurrent()
        assertTrue(screenOn)
        advanceTimeBy(1)
        runCurrent()
        assertFalse(screenOn)
        controller.activity()
        assertTrue(screenOn)
        controller.setForeground(false)
        assertFalse(screenOn)
    }

    @Test
    fun `disabling or backgrounding cancels timeout and resuming starts a new one`() = runTest {
        var screenOn = false
        val controller = ReaderScreenOnController(this, { testScheduler.currentTime }) { screenOn = it }
        controller.setForeground(true)
        controller.setEnabled(true)
        runCurrent()
        advanceTimeBy(300_000)
        controller.setForeground(false)
        assertFalse(screenOn)
        controller.activity()
        assertFalse(screenOn)
        controller.setForeground(true)
        runCurrent()
        advanceTimeBy(300_000)
        runCurrent()
        assertTrue(screenOn)
        controller.setEnabled(false)
        assertFalse(screenOn)
        controller.activity()
        assertFalse(screenOn)
        controller.setEnabled(true)
        assertTrue(screenOn)
        controller.setForeground(false)
    }

    @Test
    fun `many touches switch the screen on once and still move the timeout`() = runTest {
        val calls = mutableListOf<Boolean>()
        val controller = ReaderScreenOnController(this, { testScheduler.currentTime }) { calls += it }
        controller.setForeground(true)
        controller.setEnabled(true)
        repeat(500) {
            controller.activity()
            advanceTimeBy(1_000)
        }
        assertEquals(listOf(true), calls)
        // The last touch was a second ago, so 599 seconds are left.
        advanceTimeBy(598_999)
        runCurrent()
        assertEquals(listOf(true), calls)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(true, false), calls)
        controller.setForeground(false)
        assertEquals(listOf(true, false), calls)
    }
}
