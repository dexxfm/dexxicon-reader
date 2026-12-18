package net.dexxicon.reader.shared.reader.comic

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #805 — what turns, what's on its back and what it uncovers, in a comic curl. */
class ComicCurlTest {
    private val viewport = Size(2000f, 1200f)
    private val left = Rect(200f, 100f, 1000f, 1100f)
    private val right = Rect(1000f, 100f, 1800f, 1100f)
    private val single = Rect(600f, 100f, 1400f, 1100f)

    private fun spread(a: String, b: String) = listOf(Placed(a, left), Placed(b, right))

    @Test
    fun forwardBetweenSpreadsTheRightPageTurnsOverTheSpine() {
        val layout = comicCurlLayout(true, false, viewport, from = spread("1", "2"), to = spread("3", "4"))
        assertEquals(right, layout.page)
        assertTrue(layout.freeEdgeRight)
        assertEquals(listOf("2"), layout.front.map { it.item })
        // Its back is the next spread's left page, where it lands: the mirror of the right page.
        assertEquals("3", layout.back?.item)
        assertEquals(left, layout.back?.rect)
        assertEquals(listOf("1", "4"), layout.under.map { it.item })
    }

    @Test
    fun backBetweenSpreadsTheSamePageIsLaidBackDown() {
        val layout = comicCurlLayout(false, false, viewport, from = spread("3", "4"), to = spread("1", "2"))
        assertEquals(right, layout.page)
        assertEquals(listOf("2"), layout.front.map { it.item })
        assertEquals("3", layout.back?.item)
        assertEquals(listOf("1", "4"), layout.under.map { it.item })
    }

    @Test
    fun mangaTurnsTheLeftPage() {
        // Drawn left to right: page 2 on the left, page 1 on the right.
        val layout = comicCurlLayout(true, true, viewport, from = spread("2", "1"), to = spread("4", "3"))
        assertEquals(left, layout.page)
        assertTrue(!layout.freeEdgeRight)
        assertEquals(listOf("2"), layout.front.map { it.item })
        assertEquals("3", layout.back?.item)
        assertEquals(right, layout.back?.rect)
        assertEquals(listOf("1", "4"), layout.under.map { it.item })
    }

    @Test
    fun aSinglePageTurnsWholeWithTheFrontShowingThrough() {
        val layout = comicCurlLayout(true, false, viewport, from = listOf(Placed("1", single)), to = listOf(Placed("2", single)))
        assertEquals(single, layout.page)
        assertEquals(listOf("1"), layout.front.map { it.item })
        assertNull(layout.back)
        assertEquals(listOf("2"), layout.under.map { it.item })
    }

    @Test
    fun aWidePageNextToASpreadTurnsTheWholeSpreadOnOneSheet() {
        val wide = Rect(200f, 300f, 1800f, 900f)
        val layout = comicCurlLayout(true, false, viewport, from = spread("1", "2"), to = listOf(Placed("3", wide)))
        assertEquals(Rect(200f, 100f, 1800f, 1100f), layout.page)
        assertEquals(listOf("1", "2"), layout.front.map { it.item })
        assertNull(layout.back)
    }

    @Test
    fun theSheetStaysOnScreen() {
        val zoomed = Rect(-500f, -300f, 2500f, 1500f)
        val layout = comicCurlLayout(true, false, viewport, from = listOf(Placed("1", zoomed)), to = listOf(Placed("2", single)))
        assertEquals(Rect(0f, 0f, 2000f, 1200f), layout.page)
    }
}
