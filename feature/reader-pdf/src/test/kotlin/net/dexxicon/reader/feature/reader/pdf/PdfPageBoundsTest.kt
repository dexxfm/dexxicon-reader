package net.dexxicon.reader.feature.reader.pdf

import androidx.compose.ui.geometry.Rect
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #813 — where a letterboxed PDF page lies in its view, for the curl to turn just the page. */
class PdfPageBoundsTest {
    @Test
    fun aPortraitPageOnALandscapeScreenHasGreyEitherSide() {
        assertThat(centredPage(2560f, 1600f, 1131f, 1600f)).isEqualTo(Rect(714.5f, 0f, 1845.5f, 1600f))
    }

    @Test
    fun aLandscapePageOnAPhoneHasGreyAboveAndBelow() {
        assertThat(centredPage(1080f, 2280f, 1080f, 764f)).isEqualTo(Rect(0f, 758f, 1080f, 1522f))
    }

    @Test
    fun nothingToPlaceWithoutSizes() {
        assertThat(centredPage(0f, 2280f, 1080f, 764f)).isNull()
        assertThat(centredPage(1080f, 2280f, 0f, 764f)).isNull()
    }
}
