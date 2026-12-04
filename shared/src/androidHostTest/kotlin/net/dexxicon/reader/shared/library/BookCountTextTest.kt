package net.dexxicon.reader.shared.library

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #525 — a card holding one book says "1 book", not "1 books". */
class BookCountTextTest {
    @Test
    fun oneBookIsSingular() = assertEquals("1 book", bookCountText(1))

    @Test
    fun otherCountsArePlural() {
        assertEquals("0 books", bookCountText(0))
        assertEquals("2 books", bookCountText(2))
        assertEquals("12 books", bookCountText(12))
    }
}
