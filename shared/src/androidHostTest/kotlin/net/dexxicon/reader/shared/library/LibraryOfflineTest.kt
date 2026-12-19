package net.dexxicon.reader.shared.library

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookCopy
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.ContentFilter
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.Facet
import net.dexxicon.reader.core.model.FacetGroup
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import org.junit.Test

/** Issue #448 — the Library's Books tab lists downloaded books while no server answers. */
class LibraryOfflineTest {
    private val servers = listOf(Server("home", "Home Orbit", "https://example.test", ServerType.BOOKORBIT))
    private val downloads = listOf(
        Download("home", "z", "Zulu", listOf("Writer"), format = ContentFormat.EPUB, status = DownloadStatus.DONE),
        Download("home", "a", "Alpha", listOf("Other"), format = ContentFormat.PDF, status = DownloadStatus.DONE),
        Download("home", "q", "Queued", format = ContentFormat.EPUB, status = DownloadStatus.QUEUED),
        Download("home", "f", "Failed", format = ContentFormat.EPUB, status = DownloadStatus.FAILED),
    )
    private val serverBook = AggregatedBook(
        "From the server", emptyList(), null, null, null, ContentFormat.EPUB,
        copies = listOf(BookCopy("home", "Home Orbit", "s")),
    )
    private val unreachable = "Couldn't reach Home Orbit"

    private fun ids(state: LibraryUiState) = state.books.map { it.primary.bookId }

    @Test
    fun `only finished downloads are listed, newest first, on their server`() {
        val books = downloadedLibraryBooks(downloads, servers, LibraryUiState())
        assertThat(books.map { it.primary.bookId }).containsExactly("z", "a").inOrder()
        assertThat(books.first().primary.serverName).isEqualTo("Home Orbit")
    }

    @Test
    fun `the tab's search, type and sort apply to the downloads`() {
        fun books(state: LibraryUiState) = downloadedLibraryBooks(downloads, servers, state).map { it.primary.bookId }
        assertThat(books(LibraryUiState(sort = BookSort.TITLE))).containsExactly("a", "z").inOrder()
        assertThat(books(LibraryUiState(query = "writer"))).containsExactly("z")
        assertThat(books(LibraryUiState(filter = ContentFilter.PDFS))).containsExactly("a")
    }

    @Test
    fun `every server failing lists the downloads under the error`() {
        val facets = listOf(FacetGroup("Sort", listOf(Facet("New", "/new"))))
        val state = LibraryUiState(loading = true, facets = facets, appSortApplies = false)
            .failed(unreachable, firstPage = true, downloads, servers)
        assertThat(state.offline).isTrue()
        assertThat(state.showsDownloads).isTrue()
        assertThat(state.error).isEqualTo(unreachable)
        assertThat(ids(state)).containsExactly("z", "a").inOrder()
        assertThat(state.loading).isFalse()
        assertThat(state.endReached).isTrue()
        assertThat(state.facets).isEmpty()
        assertThat(state.appSortApplies).isTrue()
    }

    @Test
    fun `without downloads, or past the first page, the error pane stays`() {
        val noDownloads = LibraryUiState(loading = true)
            .failed(unreachable, firstPage = true, downloads.filter { it.status != DownloadStatus.DONE }, servers)
        assertThat(noDownloads.offline).isFalse()
        assertThat(noDownloads.books).isEmpty()
        assertThat(noDownloads.error).isEqualTo(unreachable)

        val laterPage = LibraryUiState(books = listOf(serverBook), loadingMore = true)
            .failed(unreachable, firstPage = false, downloads, servers)
        assertThat(laterPage.offline).isFalse()
        assertThat(ids(laterPage)).containsExactly("s")
    }

    @Test
    fun `a single library or series doesn't fall back to every download`() {
        val library = BookGroup("home", BookGroupKind.LIBRARY, "lib", "Fiction")
        val state = LibraryUiState(scope = LibraryScope.Groups("Fiction", listOf(library)), loading = true)
            .failed(unreachable, firstPage = true, downloads, servers)
        assertThat(state.offline).isFalse()
        assertThat(state.books).isEmpty()
    }

    @Test
    fun `offline, a new search keeps the downloads up and narrows them`() {
        val offline = LibraryUiState().failed(unreachable, firstPage = true, downloads, servers)
        val searching = offline.copy(query = "alpha").reloading()
        assertThat(searching.loading).isFalse()
        assertThat(searching.refreshing).isTrue()
        assertThat(searching.error).isEqualTo(unreachable)
        assertThat(ids(searching.withDownloads(downloads, servers))).containsExactly("a")
    }

    @Test
    fun `try again keeps the note up until a server answers`() {
        val offline = LibraryUiState().failed(unreachable, firstPage = true, downloads, servers)
        val retrying = offline.refreshing()
        assertThat(retrying.refreshing).isTrue()
        assertThat(retrying.error).isEqualTo(unreachable)
        assertThat(ids(retrying)).containsExactly("z", "a").inOrder()
    }

    @Test
    fun `online, a new search starts over and downloads are left alone`() {
        val online = LibraryUiState(books = listOf(serverBook), loading = false)
        val reloading = online.reloading()
        assertThat(reloading.loading).isTrue()
        assertThat(reloading.books).isEmpty()
        assertThat(reloading.withDownloads(downloads, servers)).isEqualTo(reloading)
        assertThat(online.refreshing().error).isNull()
    }

    @Test
    fun `picking a library while offline leaves the downloads behind`() {
        val offline = LibraryUiState().failed(unreachable, firstPage = true, downloads, servers)
        val library = BookGroup("home", BookGroupKind.LIBRARY, "lib", "Fiction")
        val picked = offline.copy(scope = LibraryScope.Groups("Fiction", listOf(library))).reloading()
        assertThat(picked.offline).isFalse()
        assertThat(picked.books).isEmpty()
        assertThat(picked.loading).isTrue()
    }

    @Test
    fun `offline with unread only the downloads read to the end here are left out`() {
        // issue #832 — no server is there to say what is finished, so this device's progress does.
        val state = LibraryUiState(unreadOnly = true)
        val offline = state.failed(unreachable, firstPage = true, downloads, servers, finishedHere = setOf("home::z"))
        assertThat(ids(offline)).containsExactly("a")
        assertThat(ids(offline.withDownloads(downloads, servers, setOf("home::a")))).containsExactly("z")
    }
}
