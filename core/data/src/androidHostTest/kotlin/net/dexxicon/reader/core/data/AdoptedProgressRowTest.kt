package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.data.sync.NativeProgress
import net.dexxicon.reader.core.database.entity.ReadingProgressEntity
import net.dexxicon.reader.core.model.ContentFormat
import org.junit.Test

/**
 * Issue #411 — a sync took the server's percentage for an audiobook but kept the old time, so the
 * player (and an offline open) still resumed there.
 */
class AdoptedProgressRowTest {

    private fun row(
        percent: Double? = 0.46,
        locator: String? = """{"position":27803}""",
    ) = ReadingProgressEntity(
        key = "s::b",
        serverId = "s",
        bookId = "b",
        percent = percent,
        locator = locator,
        updatedAt = 1_000L,
    )

    private fun adopted(row: ReadingProgressEntity, native: NativeProgress) =
        adoptedRow(row, ContentFormat.AUDIOBOOK, native)

    @Test
    fun `an audiobook takes the server's time with its percentage`() {
        val taken = adopted(row(), NativeProgress(0.75, positionMs = 45_000, updatedAtMillis = 2_000))!!

        assertThat(taken.percent).isEqualTo(0.75)
        assertThat(taken.locator).isEqualTo("""{"position":45000}""")
        assertThat(taken.updatedAt).isEqualTo(2_000)
        assertThat(taken.dirty).isFalse()
    }

    @Test
    fun `a time that moved counts even when the percentage hardly did`() {
        val taken = adopted(row(), NativeProgress(0.462, positionMs = 120_000))!!

        assertThat(taken.locator).isEqualTo("""{"position":120000}""")
    }

    @Test
    fun `a row that knows no time yet gets the server's`() {
        val taken = adopted(row(locator = null), NativeProgress(0.46, positionMs = 27_000))!!

        assertThat(taken.locator).isEqualTo("""{"position":27000}""")
    }

    @Test
    fun `a book put back to its start goes back to its start`() {
        val taken = adopted(row(), NativeProgress(0.0, positionMs = 0))!!

        assertThat(taken.locator).isEqualTo("""{"position":0}""")
    }

    @Test
    fun `the same spot, give or take rounding, changes nothing`() {
        assertThat(adopted(row(), NativeProgress(0.461, positionMs = 28_000))).isNull()
    }

    @Test
    fun `without a server time the saved one stays`() {
        val taken = adopted(row(), NativeProgress(0.75))!!

        assertThat(taken.percent).isEqualTo(0.75)
        assertThat(taken.locator).isEqualTo("""{"position":27803}""")
        assertThat(adopted(row(), NativeProgress(0.461))).isNull()
    }

    @Test
    fun `a PDF moves to the server's page, and an EPUB keeps its locator`() {
        val pdf = adoptedRow(row(locator = null), ContentFormat.PDF, NativeProgress(0.75, page = 9))!!
        assertThat(pdf.locator).contains(""""position":9""")

        val epub = adoptedRow(row(locator = "x"), ContentFormat.EPUB, NativeProgress(0.75, positionMs = 5))!!
        assertThat(epub.locator).isEqualTo("x")
    }
}
