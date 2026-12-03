package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.database.entity.ReadingProgressEntity
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingProgress
import org.junit.Test

/**
 * Issue #404 — opening a book saves its title, cover and so on, with no position. That marked the
 * row as an unsynced local change, so the next sync pushed this device's old position over newer
 * progress on the server.
 */
class MergedProgressRowTest {

    private fun row(dirty: Boolean) = ReadingProgressEntity(
        key = "s::b",
        serverId = "s",
        bookId = "b",
        percent = 0.6,
        locator = """{"position":60380}""",
        updatedAt = 1_000L,
        format = ContentFormat.AUDIOBOOK.name,
        dirty = dirty,
    )

    private val opened = ReadingProgress(
        serverId = "s",
        bookId = "b",
        title = "Title",
        format = ContentFormat.AUDIOBOOK,
        digestUrl = "https://orbit.test/api/v1/books/b/files/1/serve",
    )

    @Test
    fun `opening a book leaves a synced row synced and its position alone`() {
        val merged = mergedRow(row(dirty = false), opened, now = 2_000L)

        assertThat(merged.dirty).isFalse()
        assertThat(merged.percent).isEqualTo(0.6)
        assertThat(merged.locator).isEqualTo("""{"position":60380}""")
        assertThat(merged.title).isEqualTo("Title")
        // Still the most recently touched book on the Continue shelves.
        assertThat(merged.updatedAt).isEqualTo(2_000L)
    }

    @Test
    fun `opening a book keeps an unsynced position unsynced`() {
        assertThat(mergedRow(row(dirty = true), opened, now = 2_000L).dirty).isTrue()
    }

    @Test
    fun `a book opened for the first time has nothing to sync`() {
        assertThat(mergedRow(null, opened, now = 2_000L).dirty).isFalse()
    }

    @Test
    fun `a save with a position needs syncing`() {
        val positions = listOf(
            ReadingProgress("s", "b", percent = 0.7, locator = """{"position":70000}"""),
            ReadingProgress("s", "b", percent = 0.0), // mark as unread
            ReadingProgress("s", "b", locator = """{"position":70000}"""), // length not known yet
            // The same position again still counts: "keep this device's" has to reach the server.
            ReadingProgress("s", "b", percent = 0.6, locator = """{"position":60380}"""),
        )

        positions.forEach { assertThat(mergedRow(row(dirty = false), it, now = 2_000L).dirty).isTrue() }
    }

    @Test
    fun `opening keeps a synced EPUB notice but a new position clears the old CFI`() {
        val existing = row(false).copy(epubCfi = "epubcfi(/6/2!/4/2)", syncFromPercent = 0.3)
        val metadata = mergedRow(existing, opened.copy(digestUrl = null), now = 2_000L)
        assertThat(metadata.epubCfi).isEqualTo(existing.epubCfi)
        assertThat(metadata.syncFromPercent).isEqualTo(0.3)

        val moved = mergedRow(existing, ReadingProgress("s", "b", percent = 0.7), now = 2_000L)
        assertThat(moved.epubCfi).isNull()
        assertThat(moved.syncFromPercent).isNull()
    }

    @Test
    fun `a different source file invalidates its old CFI and notification`() {
        val existing = row(false).copy(
            digestUrl = "https://orbit.test/api/v1/books/files/1/serve",
            epubCfi = "epubcfi(/6/2!/4/2)",
            syncFromPercent = 0.3,
        )
        val merged = mergedRow(existing, opened.copy(digestUrl = "https://orbit.test/api/v1/books/files/2/serve"), 2_000L)
        assertThat(merged.epubCfi).isNull()
        assertThat(merged.syncFromPercent).isNull()
    }
}
