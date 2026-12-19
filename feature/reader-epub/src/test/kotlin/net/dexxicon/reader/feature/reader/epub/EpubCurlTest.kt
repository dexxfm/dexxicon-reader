package net.dexxicon.reader.feature.reader.epub

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #805 — the rules for curl page turns in an EPUB. */
class EpubCurlTest {
    private val slop = 16f
    private val longPress = 400L

    private fun drag(x: Float, y: Float, held: Long = 60L, selected: Boolean = false) =
        curlDrag(x, y, slop, held, longPress, selected)

    @Test
    fun `curl only on paginated pages with sideways text`() {
        assertThat(epubCurls(curlSetting = true, scroll = false, verticalText = false)).isTrue()
        assertThat(epubCurls(curlSetting = false, scroll = false, verticalText = false)).isFalse()
        assertThat(epubCurls(curlSetting = true, scroll = true, verticalText = false)).isFalse()
        assertThat(epubCurls(curlSetting = true, scroll = false, verticalText = true)).isFalse()
    }

    @Test
    fun `a clear sideways drag past the slop is taken`() {
        assertThat(drag(20f, 2f)).isEqualTo(CurlDrag.CLAIM)
        assertThat(drag(-40f, 20f)).isEqualTo(CurlDrag.CLAIM)
    }

    @Test
    fun `a slanting drag is taken too, both ways (issue 854)`() {
        // A corner pulled up and to the left, about 45 degrees: forward.
        assertThat(drag(-20f, -18f)).isEqualTo(CurlDrag.CLAIM)
        // Pulled back down and to the right, about 56 degrees: back.
        assertThat(drag(20f, 30f)).isEqualTo(CurlDrag.CLAIM)
        // Right at 60 degrees from level.
        assertThat(drag(-20f, 34.6f)).isEqualTo(CurlDrag.CLAIM)
    }

    @Test
    fun `a small move waits`() {
        assertThat(drag(10f, 3f)).isEqualTo(CurlDrag.UNDECIDED)
        // Within the slop in any direction: still not decided.
        assertThat(drag(10f, 10f)).isEqualTo(CurlDrag.UNDECIDED)
        assertThat(drag(0f, 15f)).isEqualTo(CurlDrag.UNDECIDED)
    }

    @Test
    fun `scrolling up or down is left to the page`() {
        assertThat(drag(4f, 30f)).isEqualTo(CurlDrag.LEAVE)
        // Steeper than 60 degrees from level.
        assertThat(drag(-12f, 25f)).isEqualTo(CurlDrag.LEAVE)
        assertThat(drag(0f, -20f)).isEqualTo(CurlDrag.LEAVE)
    }

    @Test
    fun `a long press and text selection are left to the page`() {
        // Held still past the long-press time: it's selecting text.
        assertThat(drag(2f, 1f, held = 450L)).isEqualTo(CurlDrag.LEAVE)
        // Moving sideways only after the long press: extending the selection.
        assertThat(drag(40f, 1f, held = 600L)).isEqualTo(CurlDrag.LEAVE)
        // Text selected already: drags belong to it.
        assertThat(drag(40f, 1f, selected = true)).isEqualTo(CurlDrag.LEAVE)
    }

    @Test
    fun `direction follows the book's reading order`() {
        assertThat(curlForward(dx = -30f, rightToLeft = false)).isTrue()
        assertThat(curlForward(dx = 30f, rightToLeft = false)).isFalse()
        // A book read right to left turns from the left edge: a drag to the right goes on.
        assertThat(curlForward(dx = 30f, rightToLeft = true)).isTrue()
        assertThat(curlForward(dx = -30f, rightToLeft = true)).isFalse()
    }

    @Test
    fun `narration page changes curl forward unless they went back`() {
        assertThat(followedForward(0.2, 0.25)).isTrue()
        assertThat(followedForward(0.25, 0.2)).isFalse()
        assertThat(followedForward(null, 0.2)).isTrue()
        assertThat(followedForward(0.2, null)).isTrue()
    }

    private val page = Rect(0f, 0f, 1000f, 800f)

    @Test
    fun `one page forward - the still curls away over the reader`() {
        val sheet = epubCurlSheet(forward = true, rightToLeft = false, page = page, spread = false)
        assertThat(sheet.page).isEqualTo(page)
        assertThat(sheet.freeEdgeRight).isTrue()
        assertThat(sheet.front).isEqualTo(CurlSource.STILL)
        assertThat(sheet.back).isNull()
        assertThat(sheet.under).isEmpty()
        assertThat(sheet.turnedInView).isFalse()
    }

    @Test
    fun `one page back - the page before curls in over the still`() {
        val sheet = epubCurlSheet(forward = false, rightToLeft = false, page = page, spread = false)
        assertThat(sheet.front).isEqualTo(CurlSource.LIVE)
        assertThat(sheet.under).containsExactly(CurlPiece(CurlSource.STILL, page))
        assertThat(sheet.back).isNull()
    }

    @Test
    fun `right to left - the page turns from its left edge`() {
        val sheet = epubCurlSheet(forward = true, rightToLeft = true, page = page, spread = false)
        assertThat(sheet.freeEdgeRight).isFalse()
        assertThat(sheet.page).isEqualTo(page)
    }

    private val left = Rect(0f, 0f, 500f, 800f)
    private val right = Rect(500f, 0f, 1000f, 800f)

    @Test
    fun `two pages forward - the right page turns over the spine with the next left page on its back`() {
        val sheet = epubCurlSheet(forward = true, rightToLeft = false, page = page, spread = true)
        assertThat(sheet.page).isEqualTo(right)
        assertThat(sheet.front).isEqualTo(CurlSource.STILL)
        assertThat(sheet.back).isEqualTo(CurlPiece(CurlSource.LIVE, left))
        // The left page being read stays until the turning page covers it.
        assertThat(sheet.under).containsExactly(CurlPiece(CurlSource.STILL, left))
        assertThat(sheet.turnedInView).isTrue()
    }

    @Test
    fun `two pages back - the page before is laid back over the spine`() {
        val sheet = epubCurlSheet(forward = false, rightToLeft = false, page = page, spread = true)
        assertThat(sheet.page).isEqualTo(right)
        assertThat(sheet.front).isEqualTo(CurlSource.LIVE)
        // Lying turned over, its back is the left page being read.
        assertThat(sheet.back).isEqualTo(CurlPiece(CurlSource.STILL, left))
        // The right page being read stays until the page before covers it.
        assertThat(sheet.under).containsExactly(CurlPiece(CurlSource.STILL, right))
    }

    @Test
    fun `two pages right to left - the left page turns`() {
        val forward = epubCurlSheet(forward = true, rightToLeft = true, page = page, spread = true)
        assertThat(forward.page).isEqualTo(left)
        assertThat(forward.freeEdgeRight).isFalse()
        assertThat(forward.back).isEqualTo(CurlPiece(CurlSource.LIVE, right))
        assertThat(forward.under).containsExactly(CurlPiece(CurlSource.STILL, right))
        val back = epubCurlSheet(forward = false, rightToLeft = true, page = page, spread = true)
        assertThat(back.page).isEqualTo(left)
        assertThat(back.back).isEqualTo(CurlPiece(CurlSource.STILL, right))
        assertThat(back.under).containsExactly(CurlPiece(CurlSource.STILL, left))
    }

    @Test
    fun `a still stands for the page only if taken since it last changed, and lately`() {
        assertThat(stillUsable(ageMillis = 80, changedSinceMillis = null)).isTrue()
        assertThat(stillUsable(ageMillis = 80, changedSinceMillis = 2_000)).isTrue()
        // The page changed after the still was taken.
        assertThat(stillUsable(ageMillis = 80, changedSinceMillis = 30)).isFalse()
        // Too old.
        assertThat(stillUsable(ageMillis = 3_000, changedSinceMillis = null)).isFalse()
    }

    @Test
    fun `the read aloud check quotes what it looks for`() {
        val script = readAloudOnScreenScript("#p3", "He said \"no\". ", "Then 'yes'.")
        assertThat(script).contains("\"#p3\"")
        assertThat(script).contains("\"He said \\\"no\\\". \"")
        assertThat(script).contains("\"Then 'yes'.\"")
    }

    @Test
    fun `a sentence in another chapter is never on the page showing`() {
        assertThat(sameResource("OEBPS/c1.xhtml", "OEBPS/c1.xhtml#p3")).isTrue()
        assertThat(sameResource("OEBPS/c1.xhtml?x=1", "OEBPS/c1.xhtml")).isTrue()
        assertThat(sameResource("OEBPS/c1.xhtml", "OEBPS/c2.xhtml")).isFalse()
    }

    @Test
    fun `the whole screen's paper turns unless the page is zoomed`() {
        val view = Rect(200f, 78f, 2360f, 1522f)
        // Drawn smaller for the controls: just the page view.
        assertThat(curlPaperRect(view, zoomed = true, windowWidth = 2560f, windowHeight = 1600f)).isEqualTo(view)
        // Otherwise the paper round it too, so its edges are the screen's.
        assertThat(curlPaperRect(view, zoomed = false, windowWidth = 2560f, windowHeight = 1600f))
            .isEqualTo(Rect(0f, 0f, 2560f, 1600f))
        // No window size yet: the page view.
        assertThat(curlPaperRect(view, zoomed = false, windowWidth = 0f, windowHeight = 0f)).isEqualTo(view)
    }

    @Test
    fun `while the controls show the curl stays on the page, full screen it draws anywhere`() {
        // issue #861 — the page drawn smaller between the toolbar and the bottom bar.
        val view = Rect(120f, 190f, 2440f, 1260f)
        val shown = curlPaperRect(view, zoomed = true, windowWidth = 2560f, windowHeight = 1600f)
        val clip = curlClip(shown, zoomed = true)
        assertThat(clip).isEqualTo(view)
        // A corner lifted above the page's top (into the status-bar strip) is outside it.
        assertThat(clip!!.contains(Offset(1500f, 20f))).isFalse()
        assertThat(clip.contains(Offset(1500f, 140f))).isFalse()
        assertThat(clip.contains(Offset(1500f, 600f))).isTrue()
        // Full screen: no clip, the screen's edges cut the curl, as before.
        val hidden = curlPaperRect(view, zoomed = false, windowWidth = 2560f, windowHeight = 1600f)
        assertThat(curlClip(hidden, zoomed = false)).isNull()
    }
}
