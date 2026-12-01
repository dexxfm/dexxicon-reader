package net.dexxicon.reader.core.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs the work submitted for a key one piece at a time, in the order submitted. Work still
 * waiting when newer work arrives for its key is dropped. Keys don't wait for each other.
 */
internal class LatestPerKey(private val scope: CoroutineScope) {
    private class Lane {
        val running = Mutex()
        val latest = MutableStateFlow(0L)
    }

    private val lanes = mutableMapOf<String, Lane>()

    /** Not thread-safe: callers take turns (one thread, or under a lock). */
    fun submit(key: String, work: suspend () -> Unit): Job {
        val lane = lanes.getOrPut(key) { Lane() }
        val number = lane.latest.updateAndGet { it + 1 }
        // Undispatched, so that work queues for the lane in the order it was submitted.
        return scope.launch(start = CoroutineStart.UNDISPATCHED) {
            lane.running.withLock {
                if (lane.latest.value == number) work()
            }
        }
    }
}
