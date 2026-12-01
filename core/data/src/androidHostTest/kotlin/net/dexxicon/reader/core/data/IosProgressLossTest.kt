package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.database.entity.ReadingProgressEntity
import org.junit.Test

/**
 * Issues #414 and #415 — iOS stored listening as already synced, so a sync overwrote what the
 * server never received; and just opening a PDF or comic saved the opening page over the server's.
 */
class IosProgressLossTest {

    private val synced = ReadingProgressEntity(
        key = "s::b",
        serverId = "s",
        bookId = "b",
        percent = 0.15,
        locator = """{"position":27825}""",
        updatedAt = 1_000L,
        digestUrl = "https://orbit.test/files/1/serve",
        hiddenAtPercent = 0.15,
    )

    private fun listening(positionMs: Long, durationMs: Long = 184_000, digestUrl: String? = null) =
        listeningProgress("s", "b", positionMs, durationMs, null, null, null, digestUrl)

    @Test
    fun `listening is unsynced until the server has it`() {
        val merged = mergedRow(synced, listening(87_825), now = 2_000L)

        assertThat(merged.dirty).isTrue()
        assertThat(merged.locator).isEqualTo("""{"position":87825}""")
        assertThat(merged.percent).isWithin(0.001).of(0.477)
    }

    @Test
    fun `an unknown length keeps the saved percentage`() {
        val merged = mergedRow(synced, listening(87_825, durationMs = 0), now = 2_000L)

        assertThat(merged.percent).isEqualTo(0.15)
        assertThat(merged.locator).isEqualTo("""{"position":87825}""")
    }

    @Test
    fun `a downloaded copy's address doesn't replace the server's`() {
        val merged = mergedRow(synced, listening(1_000, digestUrl = "file:///book.m4b"), now = 2_000L)

        assertThat(merged.digestUrl).isEqualTo("https://orbit.test/files/1/serve")
    }

    @Test
    fun `a save keeps a book removed from Continue until it moves on`() {
        val merged = mergedRow(synced, listening(27_825), now = 2_000L)

        assertThat(merged.toDomain().isHiddenFromContinue).isTrue()
        assertThat(mergedRow(synced, listening(87_825), now = 2_000L).toDomain().isHiddenFromContinue).isFalse()
    }

    @Test
    fun `the page a reader opens at isn't saved, and the next one is`() {
        val holds = OpeningPageHolds()
        holds.opened("s", "b")

        assertThat(holds.shouldSave("s", "b", 1.0)).isFalse()
        assertThat(holds.shouldSave("s", "b", 1.0)).isFalse()
        assertThat(holds.shouldSave("s", "b", 2.0)).isTrue()
        // Back on the opening page after reading on is a real position.
        assertThat(holds.shouldSave("s", "b", 1.0)).isTrue()

        holds.opened("s", "b")
        assertThat(holds.shouldSave("s", "b", 1.0)).isFalse()
    }
}
