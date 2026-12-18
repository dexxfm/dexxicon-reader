package net.dexxicon.reader.core.designsystem.component

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #813 — the curl turns the page itself, not the grey the PDF view letterboxes it in. */
class CurlSheetTest {
    private val box = IntSize(2560, 1600)

    @Test
    fun aLetterboxedPageTurnsFromItsOwnEdges() {
        // A portrait page on a landscape tablet: grey either side of it.
        val page = Rect(768f, 0f, 1792f, 1600f)
        assertThat(curlSheet(box, page)).isEqualTo(page)
    }

    @Test
    fun noPageTurnsTheWholeBox() {
        assertThat(curlSheet(box, null)).isEqualTo(Rect(0f, 0f, 2560f, 1600f))
        // An empty or off-screen page is no use.
        assertThat(curlSheet(box, Rect(100f, 100f, 100f, 900f))).isEqualTo(Rect(0f, 0f, 2560f, 1600f))
        assertThat(curlSheet(box, Rect(3000f, 0f, 3500f, 900f))).isEqualTo(Rect(0f, 0f, 2560f, 1600f))
    }

    @Test
    fun aPageReachingPastTheBoxIsKeptInsideIt() {
        assertThat(curlSheet(box, Rect(-20f, -10f, 1300f, 1700f))).isEqualTo(Rect(0f, 0f, 1300f, 1600f))
    }
}
