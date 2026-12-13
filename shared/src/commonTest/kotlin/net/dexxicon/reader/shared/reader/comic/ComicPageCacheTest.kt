package net.dexxicon.reader.shared.reader.comic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** issue #723 — the page on screen is read before the ones around it. */
@OptIn(ExperimentalCoroutinesApi::class)
class ComicPageCacheTest {
    /** Pages in the order their reads began; each one finishes when the test says so. */
    private val began = mutableListOf<Int>()
    private val reads = HashMap<Int, CompletableDeferred<ByteArray?>>()

    private fun TestScope.cache() = ComicPageCache(
        scope = backgroundScope,
        loadBytes = { page ->
            began += page
            CompletableDeferred<ByteArray?>().also { reads[page] = it }.await()
        },
        decode = { null },
    )

    private fun TestScope.finish(page: Int) {
        reads.getValue(page).complete(null)
        runCurrent()
    }

    @Test
    fun nearbyPagesWaitForThePageOnScreenAndFollowInOrder() = runTest {
        cache().request(onScreen = listOf(7), nearby = listOf(8, 6, 9))
        runCurrent()
        assertEquals(listOf(7), began)

        finish(7)
        assertEquals(listOf(7, 8), began)
        finish(8)
        finish(6)
        assertEquals(listOf(7, 8, 6, 9), began)
    }

    @Test
    fun bothPagesOfASpreadAreReadAtOnce() = runTest {
        cache().request(onScreen = listOf(6, 7), nearby = listOf(8, 9))
        runCurrent()
        assertEquals(listOf(6, 7), began)

        finish(6)
        assertEquals(listOf(6, 7), began)
        finish(7)
        assertEquals(listOf(6, 7, 8), began)
    }

    @Test
    fun jumpingReadsTheNewPageNextAndForgetsTheOldNeighbours() = runTest {
        val cache = cache()
        cache.request(onScreen = listOf(7), nearby = listOf(8, 6, 9))
        runCurrent()
        finish(7)

        cache.request(onScreen = listOf(40), nearby = listOf(41, 39, 42))
        runCurrent()
        assertEquals(listOf(7, 8, 40), began)
        finish(8)
        finish(40)
        finish(41)
        assertEquals(listOf(7, 8, 40, 41, 39), began)
        assertTrue(6 !in began && 9 !in began)
    }

    @Test
    fun turningToAPageAlreadyBeingReadDoesNotReadItAgain() = runTest {
        val cache = cache()
        cache.request(onScreen = listOf(7), nearby = listOf(8, 6, 9))
        runCurrent()
        finish(7)
        cache.request(onScreen = listOf(8), nearby = listOf(9, 7, 10))
        runCurrent()
        assertEquals(listOf(7, 8), began)

        finish(8)
        assertEquals(listOf(7, 8, 9), began)
    }
}
