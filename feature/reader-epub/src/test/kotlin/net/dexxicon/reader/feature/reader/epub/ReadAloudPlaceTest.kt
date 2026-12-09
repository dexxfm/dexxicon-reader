package net.dexxicon.reader.feature.reader.epub

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType

/** issue #611 — the place saved while the car has a book read aloud, with no page to save it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReadAloudPlaceTest {

    private fun locator(href: String, progression: Double? = null, total: Double? = null) = Locator(
        href = Url(href)!!,
        mediaType = MediaType.XHTML,
        locations = Locator.Locations(progression = progression, totalProgression = total),
    )

    // a.xhtml is 2 positions, b.xhtml 6, c.xhtml 2.
    private val positions = List(2) { locator("a.xhtml") } + List(6) { locator("b.xhtml") } + List(2) { locator("c.xhtml") }

    @Test
    fun aSentenceIsPlacedThroughTheWholeBookByItsFile() {
        val placed = withTotalProgression(locator("b.xhtml#p2", progression = 0.5), positions)
        // 2 positions before b, and half of b's 6: 5 of 10.
        assertThat(placed.locations.totalProgression).isWithin(1e-9).of(0.5)
        assertThat(placed.locations.progression).isEqualTo(0.5)
    }

    @Test
    fun aPlaceAlreadyKnownIsKept() {
        val given = locator("c.xhtml", progression = 0.0, total = 0.9)
        assertThat(withTotalProgression(given, positions)).isSameInstanceAs(given)
    }

    @Test
    fun aFileNotInTheBookIsLeftAlone() {
        val stray = locator("z.xhtml", progression = 0.5)
        assertThat(withTotalProgression(stray, positions).locations.totalProgression).isNull()
        assertThat(withTotalProgression(stray, emptyList()).locations.totalProgression).isNull()
    }
}
