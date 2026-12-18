package net.dexxicon.reader.shared.reader

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #809 */
class SpreadLayoutAnchorTest {

    @Test
    fun twoPagesToOneKeepsTheFurthest() {
        // Reading order: in a right-to-left book 6 is the page drawn on the left.
        val anchor = SpreadLayoutAnchor<Int>()
        anchor.arrived(listOf(5, 6), byLayout = false)
        assertEquals(6, anchor.toKeep(listOf(5, 6), twoPage = false))
    }

    @Test
    fun onePageToTwoKeepsThatPage() {
        val anchor = SpreadLayoutAnchor<Int>()
        anchor.arrived(listOf(7), byLayout = false)
        assertEquals(7, anchor.toKeep(listOf(7), twoPage = true))
    }

    @Test
    fun twoPagesStayingTwoKeepTheLeadingPage() {
        val anchor = SpreadLayoutAnchor<Int>()
        anchor.arrived(listOf(5, 6), byLayout = false)
        assertEquals(5, anchor.toKeep(listOf(5, 6), twoPage = true))
    }

    @Test
    fun aPageMadeIntoASpreadByTheLayoutComesBack() {
        val anchor = SpreadLayoutAnchor<Int>()
        anchor.arrived(listOf(5), byLayout = false)
        anchor.arrived(listOf(5, 6), byLayout = true)
        assertEquals(5, anchor.toKeep(listOf(5, 6), twoPage = false))
    }

    @Test
    fun aTurnForgetsThePageThatShowedAlone() {
        val anchor = SpreadLayoutAnchor<Int>()
        anchor.arrived(listOf(5), byLayout = false)
        anchor.arrived(listOf(5, 6), byLayout = true)
        anchor.arrived(listOf(7, 8), byLayout = false)
        assertEquals(8, anchor.toKeep(listOf(7, 8), twoPage = false))
    }

    @Test
    fun worksForPlacesInFlowingTextToo() {
        val anchor = SpreadLayoutAnchor<String>()
        anchor.arrived(listOf("top of the page"), byLayout = false)
        anchor.arrived(listOf("top of the left column", "top of the right column"), byLayout = true)
        assertEquals("top of the page", anchor.toKeep(listOf("top of the left column", "top of the right column"), twoPage = false))
        anchor.arrived(listOf("next left", "next right"), byLayout = false)
        assertEquals("next right", anchor.toKeep(listOf("next left", "next right"), twoPage = false))
    }
}
