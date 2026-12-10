package net.dexxicon.reader.core.media

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.Chapter
import org.junit.Test

class BookFilesTest {

    // 10 min, 5 min, 7.5 min: the files start at 0, 600 000 and 900 000 ms.
    private val files = BookFiles(listOf(600_000L, 300_000L, 450_000L))

    @Test
    fun `the book is as long as its files`() {
        assertThat(files.count).isEqualTo(3)
        assertThat(files.totalMs).isEqualTo(1_350_000L)
        assertThat(files.startOf(2)).isEqualTo(900_000L)
    }

    @Test
    fun `a place in the book is a place in one file`() {
        assertThat(files.locate(0L)).isEqualTo(FileSpot(0, 0L))
        assertThat(files.locate(599_999L)).isEqualTo(FileSpot(0, 599_999L))
        assertThat(files.locate(750_000L)).isEqualTo(FileSpot(1, 150_000L))
        assertThat(files.locate(1_000_000L)).isEqualTo(FileSpot(2, 100_000L))
    }

    @Test
    fun `where one file ends the next starts`() {
        assertThat(files.locate(600_000L)).isEqualTo(FileSpot(1, 0L))
        assertThat(files.locate(900_000L)).isEqualTo(FileSpot(2, 0L))
    }

    @Test
    fun `before the start and past the end stay in the book`() {
        assertThat(files.locate(-5_000L)).isEqualTo(FileSpot(0, 0L))
        assertThat(files.locate(1_350_000L)).isEqualTo(FileSpot(2, 450_000L))
        assertThat(files.locate(9_999_999L)).isEqualTo(FileSpot(2, 450_000L))
    }

    @Test
    fun `a place in a file is a place in the book`() {
        assertThat(files.bookPosition(0, 42_000L)).isEqualTo(42_000L)
        assertThat(files.bookPosition(1, 0L)).isEqualTo(600_000L)
        assertThat(files.bookPosition(2, 100_000L)).isEqualTo(1_000_000L)
    }

    @Test
    fun `the two conversions agree`() {
        listOf(0L, 1L, 599_999L, 600_000L, 777_777L, 900_000L, 1_349_999L, 1_350_000L).forEach { position ->
            val spot = files.locate(position)
            assertThat(files.bookPosition(spot.index, spot.offsetMs)).isEqualTo(position)
        }
    }

    @Test
    fun `a receiver running past a file's known length doesn't run into the next`() {
        assertThat(files.bookPosition(0, 603_000L)).isEqualTo(600_000L)
        assertThat(files.bookPosition(0, -1L)).isEqualTo(0L)
    }

    @Test
    fun `a file number the receiver gets wrong stays in the book`() {
        assertThat(files.bookPosition(7, 10L)).isEqualTo(900_010L)
        assertThat(files.bookPosition(-1, 10L)).isEqualTo(10L)
    }

    @Test
    fun `a file of no known length takes up no time`() {
        val gap = BookFiles(listOf(60_000L, 0L, 60_000L))

        assertThat(gap.totalMs).isEqualTo(120_000L)
        assertThat(gap.locate(60_000L)).isEqualTo(FileSpot(2, 0L))
        assertThat(gap.locate(59_000L)).isEqualTo(FileSpot(0, 59_000L))
    }

    @Test
    fun `no files is the start`() {
        val none = BookFiles(emptyList())

        assertThat(none.totalMs).isEqualTo(0L)
        assertThat(none.locate(5_000L)).isEqualTo(FileSpot(0, 0L))
    }

    @Test
    fun `a chapter is found in the file it starts in`() {
        // The server's chapters are places in the whole book, whichever file they start in.
        val chapters = listOf(
            Chapter("Opening", 0L),
            Chapter("Crossing", 550_000L),
            Chapter("Middle", 700_000L),
            Chapter("Last", 1_200_000L),
        )

        assertThat(chapters.map { files.locate(it.startMs) }).containsExactly(
            FileSpot(0, 0L),
            FileSpot(0, 550_000L),
            FileSpot(1, 100_000L),
            FileSpot(2, 300_000L),
        ).inOrder()
    }

    @Test
    fun `the chapter playing is found from the receiver's place`() {
        val chapters = listOf(Chapter("One", 0L), Chapter("Two", 550_000L), Chapter("Three", 700_000L))
        // 50 s into the second file is 650 s into the book: still chapter two, which began in the first.
        val position = files.bookPosition(1, 50_000L)

        assertThat(chapters.indexOfLast { it.startMs <= position }).isEqualTo(1)
    }

    @Test
    fun `the queue starts in the file the place is in`() {
        val plan = castQueuePlan(
            urls = listOf("http://phone/a", "http://phone/b", "http://phone/c"),
            durationsMs = listOf(600_000L, 300_000L, 450_000L),
            types = listOf("audio/mpeg", "audio/mp4"),
            fallbackType = "audio/aac",
            positionMs = 750_000L,
        )

        assertThat(plan.files).containsExactly(
            CastQueueFile("http://phone/a", "audio/mpeg", 600_000L),
            CastQueueFile("http://phone/b", "audio/mp4", 300_000L),
            CastQueueFile("http://phone/c", "audio/aac", 450_000L),
        ).inOrder()
        assertThat(plan.start).isEqualTo(FileSpot(1, 150_000L))
    }

    @Test
    fun `a queue from the start starts with the first file`() {
        val plan = castQueuePlan(
            urls = listOf("http://phone/a", "http://phone/b"),
            durationsMs = listOf(1_000L, 1_000L),
            types = emptyList(),
            fallbackType = "audio/mpeg",
            positionMs = 0L,
        )

        assertThat(plan.start).isEqualTo(FileSpot(0, 0L))
        assertThat(plan.files.map { it.mimeType }).containsExactly("audio/mpeg", "audio/mpeg")
    }
}
