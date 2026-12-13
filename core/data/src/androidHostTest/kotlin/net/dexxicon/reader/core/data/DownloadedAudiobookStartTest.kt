package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.AudiobookInfo
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.ReadingProgress
import org.junit.Test

/** issue #738 — a downloaded audiobook plays without waiting for its server. */
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadedAudiobookStartTest {

    /** What happened and when, with a server that takes [takesMs] to say [place]. */
    private fun startWith(takesMs: Long, place: Long?): List<String> {
        val events = mutableListOf<String>()
        runTest {
            startDownloadedAudiobook(
                askServer = { delay(takesMs); place },
                inTime = { events += "in time $it at $currentTime" },
                start = { events += "started at $currentTime" },
                late = { events += "late $it at $currentTime" },
            )
        }
        return events
    }

    @Test
    fun `a server close by decides where the book starts`() {
        assertThat(startWith(takesMs = 150, place = 90_000)).containsExactly("in time 90000 at 150")
        assertThat(startWith(takesMs = 0, place = null)).containsExactly("in time null at 0")
    }

    @Test
    fun `a slow server doesn't hold the book up`() {
        assertThat(startWith(takesMs = 3_700, place = 90_000))
            .containsExactly("started at $SERVER_PLACE_GRACE_MS", "late 90000 at 3700").inOrder()
    }

    @Test
    fun `a late place that is the same one changes nothing`() {
        for (canAsk in listOf(true, false)) {
            assertThat(late(serverMs = null, canAsk = canAsk)).isEqualTo(LateServerPlace.CARRY_ON)
            assertThat(late(serverMs = 63_000, canAsk = canAsk)).isEqualTo(LateServerPlace.CARRY_ON)
        }
    }

    @Test
    fun `a late place that differs is asked about, either way`() {
        assertThat(late(serverMs = 600_000, canAsk = true)).isEqualTo(LateServerPlace.ASK)
        assertThat(late(serverMs = 0, canAsk = true)).isEqualTo(LateServerPlace.ASK)
    }

    @Test
    fun `with nobody to ask, it only moves forward`() {
        assertThat(late(serverMs = 600_000, canAsk = false)).isEqualTo(LateServerPlace.GO_THERE)
        assertThat(late(serverMs = 0, canAsk = false)).isEqualTo(LateServerPlace.CARRY_ON)
        // Finished elsewhere: going there would start the book over.
        assertThat(late(serverMs = 3_599_000, canAsk = false)).isEqualTo(LateServerPlace.CARRY_ON)
    }

    private fun late(serverMs: Long?, canAsk: Boolean) =
        lateServerPlace(serverMs, startedMs = 60_000, durationMs = 3_600_000, canAsk = canAsk)

    @Test
    fun `a place is kept back until the server has answered`() {
        val places = HeldPlaces()
        assertThat(places.keeps(place(10_000))).isFalse()

        places.hold("s::b")
        assertThat(places.keeps(place(20_000))).isTrue()
        assertThat(places.keeps(place(30_000))).isTrue()
        // Just the book's title, and another book: saved as usual.
        assertThat(places.keeps(ReadingProgress(serverId = "s", bookId = "b", title = "T"))).isFalse()
        assertThat(places.keeps(place(5_000, book = "other"))).isFalse()

        assertThat(places.release("s::b")).isEqualTo(place(30_000))
        assertThat(places.keeps(place(40_000))).isFalse()
        assertThat(places.release("s::b")).isNull()
    }

    private fun place(ms: Long, book: String = "b") =
        ReadingProgress(serverId = "s", bookId = book, percent = ms / 100_000.0, locator = "{\"position\":$ms}")

    private val download = Download(
        serverId = "s", bookId = "b", title = "Kept title", authors = listOf("Kept author"),
        format = ContentFormat.AUDIOBOOK, coverUrl = "kept.jpg", durationMs = 3_600_000,
    )
    private val detail = BookDetail(
        summary = BookSummary(
            id = "b", serverId = "s", title = "Title", authors = listOf("Author"),
            format = ContentFormat.AUDIOBOOK, coverUrl = "cover.jpg",
        ),
        audio = AudiobookInfo(durationMs = 3_601_000, chapters = listOf(Chapter("One", 0), Chapter("Two", 900_000))),
    )

    private fun book(download: Download? = this.download, tracks: List<AudioTrack> = emptyList(), detail: BookDetail? = null) =
        downloadedAudiobook("s", "b", download, "file:///b.m4b", tracks, detail)

    @Test
    fun `the book starts from what its download remembers`() {
        val book = book()
        assertThat(book.title).isEqualTo("Kept title")
        assertThat(book.author).isEqualTo("Kept author")
        assertThat(book.durationMs).isEqualTo(3_600_000)
        assertThat(book.streamUrl).isEqualTo("file:///b.m4b")
        assertThat(book.chapters).isEmpty()
        assertThat(book(download = null).title).isEqualTo("Audiobook")
    }

    @Test
    fun `the server's details are laid over it, and it still plays from this device`() {
        val book = book(detail = detail)
        assertThat(book.title).isEqualTo("Title")
        assertThat(book.chapters).hasSize(2)
        assertThat(book.durationMs).isEqualTo(3_601_000)
        assertThat(book.streamUrl).isEqualTo("file:///b.m4b")
    }

    @Test
    fun `a copy of several files keeps its own chapters`() {
        val tracks = listOf(AudioTrack("file:///1.mp3", 0, 40_000), AudioTrack("file:///2.mp3", 40_000, 20_000))
        val kept = download.copy(durationMs = null, chapters = listOf(Chapter("Saved", 0)))
        val book = book(download = kept, tracks = tracks, detail = detail)
        assertThat(book.chapters).containsExactly(Chapter("Saved", 0))
        assertThat(book.streamUrl).isEqualTo("file:///1.mp3")
        assertThat(book(download = kept, tracks = tracks).durationMs).isEqualTo(60_000)
    }
}
