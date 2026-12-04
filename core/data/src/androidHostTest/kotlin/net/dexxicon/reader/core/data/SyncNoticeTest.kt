package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.ReadingProgress
import org.junit.Test

/** Issue #462 — the "Jumping from" notice the EPUB reader shows after a synced jump. */
class SyncNoticeTest {

    private fun progress(from: Double?, to: Double?) =
        ReadingProgress("s", "b", percent = to, syncFromPercent = from)

    @Test
    fun `says where the book was and where it opens`() {
        assertThat(syncNoticeText(progress(0.123, 0.456)))
            .isEqualTo("Jumping from 12.3% to 45.6% due to position sync.")
        assertThat(syncNoticeText(progress(0.9, 0.05)))
            .isEqualTo("Jumping from 90.0% to 5.0% due to position sync.")
    }

    @Test
    fun `nothing to say without a jump`() {
        assertThat(syncNoticeText(null)).isNull()
        assertThat(syncNoticeText(progress(null, 0.4))).isNull()
        assertThat(syncNoticeText(progress(0.4, null))).isNull()
        // A move inside a tenth of a percent would read "from 46.0% to 46.0%".
        assertThat(syncNoticeText(progress(0.46, 0.4603))).isNull()
    }

    @Test
    fun `percent labels round to one decimal`() {
        assertThat(percentLabel(0.0)).isEqualTo("0.0%")
        assertThat(percentLabel(0.99999)).isEqualTo("100.0%")
        assertThat(percentLabel(0.0456)).isEqualTo("4.6%")
        assertThat(percentLabel(1.5)).isEqualTo("100.0%")
    }
}
