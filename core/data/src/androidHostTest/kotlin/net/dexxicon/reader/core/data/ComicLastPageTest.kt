package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.data.sites.SiteListener
import net.dexxicon.reader.core.database.entity.ReadingProgressEntity
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.MagazineIssue
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import org.junit.Test

/** issue #656 — reaching a comic's last page finishes it; old 100% places are corrected once. */
class ComicLastPageTest {

    private fun pageLocator(page: Int, percent: Double) =
        """{"href":"sync","type":"image/jpeg","locations":{"position":$page,"totalProgression":$percent}}"""

    @Test
    fun `the last page counts once the reader has moved there`() {
        assertThat(reachesLastPage(lastShown = 3, pageCount = 3, moved = true)).isTrue()
        // In a two-page spread the last page shows beside the one before.
        assertThat(reachesLastPage(lastShown = 24, pageCount = 24, moved = true)).isTrue()
        assertThat(reachesLastPage(lastShown = 2, pageCount = 3, moved = true)).isFalse()
    }

    @Test
    fun `opening a comic at its last page doesn't finish it`() {
        assertThat(reachesLastPage(lastShown = 3, pageCount = 3, moved = false)).isFalse()
        assertThat(reachesLastPage(lastShown = 1, pageCount = 0, moved = true)).isFalse()
    }

    @Test
    fun `an old 100 percent comic goes back to the start of its last page`() {
        // iPhone saved page 3 of 3 as 100% before the change.
        assertThat(correctedComicEnd(ContentFormat.COMIC, 1.0, pageLocator(3, 1.0), null)).isEqualTo(2.0 / 3)
        // The book's own page count wins over the saved page.
        assertThat(correctedComicEnd(ContentFormat.COMIC, 1.0, pageLocator(3, 1.0), 24)).isEqualTo(23.0 / 24)
        assertThat(correctedComicEnd(ContentFormat.COMIC, 1.0, null, 24)).isEqualTo(23.0 / 24)
    }

    @Test
    fun `other places and other books are left alone`() {
        assertThat(correctedComicEnd(ContentFormat.COMIC, 2.0 / 3, pageLocator(3, 2.0 / 3), 3)).isNull()
        assertThat(correctedComicEnd(ContentFormat.COMIC, null, null, 3)).isNull()
        assertThat(correctedComicEnd(ContentFormat.EPUB, 1.0, null, 300)).isNull()
        assertThat(correctedComicEnd(ContentFormat.PDF, 1.0, pageLocator(10, 1.0), 10)).isNull()
        assertThat(correctedComicEnd(null, 1.0, pageLocator(3, 1.0), 3)).isNull()
        // Nothing to count pages by.
        assertThat(correctedComicEnd(ContentFormat.COMIC, 1.0, null, null)).isNull()
    }

    @Test
    fun `the last page mark is handed over once`() = runTest {
        val finishes = LastPageFinishes(backgroundScope)
        finishes.start("s::b") { FinishedBefore(ReadingStatus.READING, 2.0 / 3) }

        assertThat(finishes.take("s::b")).isEqualTo(FinishedBefore(ReadingStatus.READING, 2.0 / 3))
        assertThat(finishes.take("s::b")).isNull()
        assertThat(finishes.take("s::other")).isNull()
    }

    @Test
    fun `a page that follows at once waits for the mark`() = runTest {
        val finishes = LastPageFinishes(backgroundScope)
        val pushed = CompletableDeferred<Unit>()
        finishes.start("s::b") {
            pushed.await()
            FinishedBefore(null, 0.5)
        }
        pushed.complete(Unit)
        assertThat(finishes.take("s::b")).isEqualTo(FinishedBefore(null, 0.5))
    }

    @Test
    fun `a comic Read already leaves nothing to take, and can be finished again later`() = runTest {
        val finishes = LastPageFinishes(backgroundScope)
        finishes.start("s::b") { null }
        assertThat(finishes.take("s::b")).isNull()
        finishes.start("s::b") { FinishedBefore(ReadingStatus.UNREAD, 0.75) }
        assertThat(finishes.take("s::b")).isEqualTo(FinishedBefore(ReadingStatus.UNREAD, 0.75))
    }

    // ---- Closing the reader on the last page tells the reading sites (owner decision, round two) ----

    private class FakeSite : SiteListener {
        val ends = mutableListOf<Triple<String, String, Int?>>()
        val statuses = mutableListOf<ReadingStatus>()
        override fun onStatus(copies: List<Pair<String, String>>, status: ReadingStatus) { statuses += status }
        override fun onRating(copies: List<Pair<String, String>>, rating: Int) {}
        override fun onEnd(serverId: String, detail: BookDetail, rating: Int?) { ends += Triple(serverId, detail.summary.id, rating) }
    }

    private fun comic(id: String = "b", status: ReadingStatus? = ReadingStatus.READING, pages: Int? = 3) = BookDetail(
        summary = BookSummary(id = id, serverId = "s", title = "Invented Comic #1", format = ContentFormat.COMIC),
        pageCount = pages,
        readingStatus = status,
    )

    @Test
    fun `a plain close on the last page tells every reading site once`() = runTest {
        val finishes = LastPageFinishes(backgroundScope)
        val mal = FakeSite()
        val metron = FakeSite()
        finishes.start("s::b") { FinishedBefore(ReadingStatus.READING, 2.0 / 3, comic()) }

        finishes.tellSitesOnClose("s", "b", listOf(mal, metron))
        finishes.tellSitesOnClose("s", "b", listOf(mal, metron))

        // Read, the way the end pages send it on leaving: the rating kept (null).
        assertThat(mal.ends).containsExactly(Triple("s", "b", null))
        assertThat(metron.ends).containsExactly(Triple("s", "b", null))
        assertThat(mal.statuses).isEmpty()
        // Nothing left for a page that opens late.
        assertThat(finishes.take("s::b")).isNull()
    }

    @Test
    fun `swiped past, the end page tells the sites and the close sends nothing`() = runTest {
        val finishes = LastPageFinishes(backgroundScope)
        val site = FakeSite()
        finishes.start("s::b") { FinishedBefore(ReadingStatus.READING, 2.0 / 3, comic()) }
        finishes.handOver("s::b")

        // Android closes the reader before the page between issues has taken the mark.
        finishes.tellSitesOnClose("s", "b", listOf(site))
        assertThat(site.ends).isEmpty()
        assertThat(finishes.take("s::b")?.place).isEqualTo(2.0 / 3)

        // ...or after it.
        finishes.start("s::b") { FinishedBefore(ReadingStatus.READING, 2.0 / 3, comic()) }
        finishes.handOver("s::b")
        assertThat(finishes.take("s::b")).isNotNull()
        finishes.tellSitesOnClose("s", "b", listOf(site))
        assertThat(site.ends).isEmpty()
    }

    @Test
    fun `no mark, no sites - a comic Read already, or never at its last page`() = runTest {
        val finishes = LastPageFinishes(backgroundScope)
        val site = FakeSite()
        finishes.tellSitesOnClose("s", "b", listOf(site))
        finishes.start("s::b") { null }
        finishes.tellSitesOnClose("s", "b", listOf(site))
        assertThat(site.ends).isEmpty()
    }

    @Test
    fun `reading it again after a hand-over lets a plain close tell the sites`() = runTest {
        val finishes = LastPageFinishes(backgroundScope)
        val site = FakeSite()
        // Opened at the last page and swiped past: nothing marked, the end page found nothing.
        finishes.handOver("s::b")
        finishes.start("s::b") { FinishedBefore(ReadingStatus.UNREAD, 2.0 / 3, comic()) }
        finishes.tellSitesOnClose("s", "b", listOf(site))
        assertThat(site.ends).hasSize(1)
    }

    // ---- The one-time correction also sends the corrected place (owner decision, round two) ----

    private fun row(server: String, book: String, percent: Double = 1.0, format: ContentFormat = ContentFormat.COMIC) =
        ReadingProgress(serverId = server, bookId = book, percent = percent, locator = pageLocator(3, percent), format = format)

    private fun server(id: String, type: ServerType) = Server(id = id, displayName = "Invented $id", baseUrl = "https://$id.invalid", type = type)

    private data class Fix(val key: String, val place: Double, val lastPage: Int, val send: Boolean)

    @Test
    fun `servers that keep a percent are sent the corrected place, page servers aren't`() = runTest {
        val servers = mapOf(
            "orbit" to server("orbit", ServerType.BOOKORBIT),
            "grim" to server("grim", ServerType.GRIMMORY),
            "abs" to server("abs", ServerType.AUDIOBOOKSHELF),
            "dav" to server("dav", ServerType.WEBDAV),
            "komga" to server("komga", ServerType.KOMGA),
            "kavita" to server("kavita", ServerType.KAVITA),
            "codex" to server("codex", ServerType.CODEX),
            "stump" to server("stump", ServerType.STUMP),
        )
        val fixes = mutableListOf<Fix>()
        val settled = correctComicEnds(
            rows = servers.keys.map { row(it, "b") },
            serverOf = { servers[it] },
            detailOf = { _, _ -> comic() },
        ) { r, place, lastPage, send -> fixes += Fix(r.key, place, lastPage, send) }

        assertThat(settled).isTrue()
        assertThat(fixes.filter { it.send }.map { it.key })
            .containsExactly("orbit::b", "grim::b", "abs::b", "dav::b")
        // Komga, Kavita, Codex and Stump: the last page itself would mark them Read there.
        assertThat(fixes.filterNot { it.send }.map { it.key })
            .containsExactly("komga::b", "kavita::b", "codex::b", "stump::b")
        assertThat(fixes.map { it.place }.distinct()).containsExactly(2.0 / 3)
        assertThat(fixes.map { it.lastPage }.distinct()).containsExactly(3)
    }

    @Test
    fun `comics their server says are Read are neither changed nor sent`() = runTest {
        val fixes = mutableListOf<Fix>()
        correctComicEnds(
            rows = listOf(row("orbit", "read"), row("orbit", "reading"), row("orbit", "none")),
            serverOf = { server(it, ServerType.BOOKORBIT) },
            detailOf = { _, book ->
                when (book) {
                    "read" -> comic(book, ReadingStatus.READ)
                    "reading" -> comic(book, ReadingStatus.READING)
                    else -> comic(book, null)
                }
            },
        ) { r, place, lastPage, send -> fixes += Fix(r.key, place, lastPage, send) }
        assertThat(fixes.map { it.key }).containsExactly("orbit::reading", "orbit::none")
    }

    @Test
    fun `other books, other places and servers with no Read status aren't looked up`() = runTest {
        val looked = mutableListOf<String>()
        val fixes = mutableListOf<Fix>()
        correctComicEnds(
            rows = listOf(
                row("orbit", "epub", format = ContentFormat.EPUB),
                row("orbit", "mid", percent = 0.5),
                row("calibre", "b"),
                row("gone", "b"),
            ),
            serverOf = { if (it == "gone") null else server(it, if (it == "calibre") ServerType.CALIBRE else ServerType.BOOKORBIT) },
            detailOf = { s, b -> looked += "$s::$b"; comic() },
        ) { r, place, lastPage, send -> fixes += Fix(r.key, place, lastPage, send) }
        assertThat(looked).isEmpty()
        assertThat(fixes).isEmpty()
    }

    @Test
    fun `a server that can't be asked is tried again next launch, and a corrected comic isn't sent twice`() = runTest {
        var online = false
        val fixes = mutableListOf<Fix>()
        val rows = mutableMapOf("orbit::a" to row("orbit", "a"), "orbit::b" to row("orbit", "b"))
        suspend fun launch() = correctComicEnds(
            rows = rows.values.toList(),
            serverOf = { server(it, ServerType.BOOKORBIT) },
            detailOf = { _, book -> if (book == "b" && !online) null else comic(book) },
        ) { r, place, lastPage, send ->
            fixes += Fix(r.key, place, lastPage, send)
            rows[r.key] = r.copy(percent = place)
        }

        assertThat(launch()).isFalse()
        assertThat(fixes.map { it.key }).containsExactly("orbit::a")

        online = true
        assertThat(launch()).isTrue()
        assertThat(fixes.map { it.key }).containsExactly("orbit::a", "orbit::b").inOrder()

        // Every comic settled: a further run (the flag aside) finds nothing more to send.
        assertThat(launch()).isTrue()
        assertThat(fixes).hasSize(2)
    }

    @Test
    fun `the corrected row keeps its time, is marked to send when sent, and points at the last page`() {
        val before = ReadingProgressEntity(
            key = "orbit::b", serverId = "orbit", bookId = "b", percent = 1.0,
            locator = pageLocator(3, 1.0), updatedAt = 1_000L, format = "COMIC", dirty = false,
        )
        val sent = correctedComicRow(before, 23.0 / 24, 24, send = true)
        assertThat(sent.percent).isEqualTo(23.0 / 24)
        assertThat(sent.updatedAt).isEqualTo(1_000L)
        assertThat(sent.dirty).isTrue()
        assertThat(sent.locator).contains("\"position\":24")

        val local = correctedComicRow(before, 2.0 / 3, 3, send = false)
        assertThat(local.dirty).isFalse()
        // A row still waiting to send stays that way.
        assertThat(correctedComicRow(before.copy(dirty = true), 2.0 / 3, 3, send = false).dirty).isTrue()
    }

    // ---- issue #792: a magazine issue finished on its last page stays on its own server ----

    private fun issue() = comic().let {
        it.copy(summary = it.summary.copy(issue = MagazineIssue(magazineId = "7", magazineName = "Field & Lantern")))
    }

    @Test
    fun `a book's last-page Read reaches Hardcover and the sites, an issue's doesn't`() {
        assertThat(tellsOthersOfFinish(comic())).isTrue()
        assertThat(tellsOthersOfFinish(issue())).isFalse()
        // Known as an issue from its opening, even before its details say so.
        assertThat(tellsOthersOfFinish(comic(), openedAsIssue = true)).isFalse()
        assertThat(tellsOthersOfFinish(null)).isTrue()
    }

    @Test
    fun `an issue goes to its own What's next, a book to the page between issues when the stream has the end`() {
        assertThat(endsBetweenIssues(streamHandlesEnd = true, isMagazineIssue = false)).isTrue()
        assertThat(endsBetweenIssues(streamHandlesEnd = true, isMagazineIssue = true)).isFalse()
        assertThat(endsBetweenIssues(streamHandlesEnd = false, isMagazineIssue = false)).isFalse()
        assertThat(endsBetweenIssues(streamHandlesEnd = false, isMagazineIssue = true)).isFalse()
    }

    @Test
    fun `closing on an issue's last page tells no reading site`() = runTest {
        val finishes = LastPageFinishes(backgroundScope)
        val mal = FakeSite()
        finishes.start("s::b") { FinishedBefore(ReadingStatus.READING, 2.0 / 3, issue()) }

        finishes.tellSitesOnClose("s", "b", listOf(mal))

        assertThat(mal.ends).isEmpty()
        assertThat(mal.statuses).isEmpty()
    }
}
