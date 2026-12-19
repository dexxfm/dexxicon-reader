package net.dexxicon.reader.shared.library

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.ContentFilter
import org.junit.Test

/** issue #832 — the Type pill and the empty list with "Unread only". */
class LibraryTypePillTest {

    @Test
    fun `the pill names the type and adds Unread when it is on`() {
        assertThat(typePillLabel(ContentFilter.BOOKS, unreadOnly = false)).isEqualTo("Books")
        assertThat(typePillLabel(ContentFilter.BOOKS, unreadOnly = true)).isEqualTo("Books · Unread")
        assertThat(typePillLabel(ContentFilter.COMICS, unreadOnly = true)).isEqualTo("Comics · Unread")
    }

    @Test
    fun `with every type the pill just says Unread`() {
        assertThat(typePillLabel(ContentFilter.ALL, unreadOnly = false)).isEqualTo("All")
        assertThat(typePillLabel(ContentFilter.ALL, unreadOnly = true)).isEqualTo("Unread")
    }

    @Test
    fun `an empty unread list says what is missing and offers the rest`() {
        val comics = LibraryUiState(filter = ContentFilter.COMICS, unreadOnly = true)
        assertThat(emptyLibraryText(comics)).isEqualTo("No unread comics here.")
        assertThat(showAllText(comics)).isEqualTo("Show all comics")

        val all = LibraryUiState(unreadOnly = true)
        assertThat(emptyLibraryText(all)).isEqualTo("No unread books here.")
        assertThat(showAllText(all)).isEqualTo("Show all books")

        assertThat(emptyLibraryText(LibraryUiState(filter = ContentFilter.PDFS, unreadOnly = true))).isEqualTo("No unread PDFs here.")
    }

    @Test
    fun `offline the unread list speaks of downloads`() {
        val state = LibraryUiState(filter = ContentFilter.AUDIOBOOKS, unreadOnly = true, offline = true)
        assertThat(emptyLibraryText(state)).isEqualTo("No unread audiobooks downloaded.")
    }

    @Test
    fun `a search with no match says so and offers nothing`() {
        val state = LibraryUiState(query = "dune", unreadOnly = true)
        assertThat(emptyLibraryText(state)).isEqualTo("No books match “dune”.")
        assertThat(showAllText(state)).isNull()
    }

    @Test
    fun `without unread only the empty texts are as before`() {
        assertThat(emptyLibraryText(LibraryUiState(filter = ContentFilter.COMICS))).isEqualTo("No comics here.")
        assertThat(emptyLibraryText(LibraryUiState())).isEqualTo("Add a server in Settings to start browsing.")
        assertThat(showAllText(LibraryUiState(filter = ContentFilter.COMICS))).isNull()
    }
}
