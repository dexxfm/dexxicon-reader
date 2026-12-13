package net.dexxicon.reader.core.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** issue #707 — which fetched books are still good, and which make room. */
class RemoteBookCacheTest {

    @Test
    fun aCopyOfAnotherSizeIsFetchedAgain() {
        assertTrue(isCurrentCopy(copyBytes = 5_000, serverBytes = 5_000))
        assertTrue(isCurrentCopy(copyBytes = 5_000, serverBytes = null))
        assertFalse(isCurrentCopy(copyBytes = 5_000, serverBytes = 9_000))
        assertFalse(isCurrentCopy(copyBytes = 0, serverBytes = null))
        // Grimmory's size is in whole kilobytes.
        assertTrue(isCurrentCopy(copyBytes = 5_000, serverBytes = 4 * 1024))
    }

    @Test
    fun theBooksReadLongestAgoGoFirst() {
        val books = listOf(
            CachedBook("old", 40, usedAt = 1),
            CachedBook("newest", 50, usedAt = 3),
            CachedBook("middle", 40, usedAt = 2),
        )
        assertEquals(listOf("old"), cachedBooksToDrop(books, room = 100))
        assertEquals(emptyList<String>(), cachedBooksToDrop(books, room = 130))
        // One book bigger than the whole cache leaves room for nothing else.
        assertEquals(listOf("newest", "middle", "old"), cachedBooksToDrop(books, room = -5))
    }
}
