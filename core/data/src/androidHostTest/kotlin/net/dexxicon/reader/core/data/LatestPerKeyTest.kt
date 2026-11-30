package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** issue #398 — progress pushes must not overtake each other. */
class LatestPerKeyTest {

    @Test
    fun `work overtaken while waiting is dropped, and the newest runs last`() = runBlocking {
        val queue = LatestPerKey(this)
        val ran = mutableListOf<Int>()
        val firstMayFinish = CompletableDeferred<Unit>()

        val jobs = listOf(
            queue.submit("book") {
                firstMayFinish.await()
                ran += 1
            },
            queue.submit("book") { ran += 2 },
            queue.submit("book") { ran += 3 },
        )
        firstMayFinish.complete(Unit)
        jobs.joinAll()

        assertThat(ran).containsExactly(1, 3).inOrder()
    }

    @Test
    fun `one key does not wait for or drop another's work`() = runBlocking {
        val queue = LatestPerKey(this)
        val ran = mutableListOf<String>()
        val slowMayFinish = CompletableDeferred<Unit>()

        val slow = queue.submit("slow") {
            slowMayFinish.await()
            ran += "slow"
        }
        queue.submit("other") { ran += "other" }.join()
        slowMayFinish.complete(Unit)
        slow.join()

        assertThat(ran).containsExactly("other", "slow").inOrder()
    }

    @Test
    fun `later work runs after earlier work has finished`() = runBlocking {
        val queue = LatestPerKey(this)
        val ran = mutableListOf<Int>()

        queue.submit("book") { ran += 1 }.join()
        queue.submit("book") { ran += 2 }.join()

        assertThat(ran).containsExactly(1, 2).inOrder()
    }
}
