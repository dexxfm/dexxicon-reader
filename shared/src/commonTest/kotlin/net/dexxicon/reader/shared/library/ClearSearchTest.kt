package net.dexxicon.reader.shared.library

import net.dexxicon.reader.core.designsystem.component.clearSearchIcon
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ClearSearchTest {
    @Test
    fun theXShowsOnlyWhenThereIsSomethingToClear() {
        assertNull(clearSearchIcon("") {})
        assertNotNull(clearSearchIcon("dune") {})
        // A space filters nothing, but it's in the field, so it can be cleared.
        assertNotNull(clearSearchIcon(" ") {})
    }
}
