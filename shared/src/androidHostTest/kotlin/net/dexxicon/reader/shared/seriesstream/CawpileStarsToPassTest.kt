package net.dexxicon.reader.shared.seriesstream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** issue #802 — CAWPILE stars saved from the page between issues reach Hardcover once it's passed. */
class CawpileStarsToPassTest {
    @Test
    fun cawpileStarsAreSentOn() {
        assertEquals(4, cawpileStarsToPass(rated = 4, cawpileStars = 4))
    }

    @Test
    fun starsPickedAfterwardsAreSentAsAnyPick() {
        // Picked after CAWPILE: the usual rating save sends them (to Hardcover too), not this.
        assertNull(cawpileStarsToPass(rated = 2, cawpileStars = 4))
    }

    @Test
    fun noCawpileNothingExtra() {
        assertNull(cawpileStarsToPass(rated = 3, cawpileStars = null))
        assertNull(cawpileStarsToPass(rated = null, cawpileStars = null))
    }
}
