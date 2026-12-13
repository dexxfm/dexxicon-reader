package net.dexxicon.reader.shared.collections

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CollectionsRepository
import net.dexxicon.reader.core.model.BookCollection
import net.dexxicon.reader.core.model.BookCollections
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.CollectionHolds

/** One server holding the book, with what's known of its collections. */
data class ServerCollections(
    val serverId: String,
    val serverName: String,
    val bookId: String,
    /** Null until they've loaded, or when they couldn't be: see [error]. */
    val found: BookCollections? = null,
    val error: DexxiconError? = null,
)

/** What's happening to one row: a change on its way, or why the last one didn't happen. */
data class RowNote(val saving: Boolean, val adding: Boolean, val problem: String? = null)

/**
 * issue #732 — "Add to collection" for one book: the collections of every server that has it, and
 * ticking them. A tick is saved at once. [copies] are the book's `(serverId, bookId)` pairs;
 * servers whose collections the app can't change are left out.
 */
class BookCollectionsState(
    private val repository: CollectionsRepository,
    val title: String,
    private val copies: List<Pair<String, String>>,
    private val scope: CoroutineScope,
) {
    var servers by mutableStateOf<List<ServerCollections>>(emptyList())
        private set

    private val _notes = mutableStateMapOf<String, RowNote>()
    val notes: Map<String, RowNote> get() = _notes

    private var loading = false

    /** How many collections the book is in, for the chip on book details. */
    val count: Int get() = servers.sumOf { server -> server.found?.collections.orEmpty().count { it.hasBook } }

    /** True once every server has answered, one way or the other. */
    val loaded: Boolean get() = servers.isNotEmpty() && servers.all { it.found != null || it.error != null }

    /** Loads, or loads again behind what's shown. */
    fun load() {
        if (loading) return
        loading = true
        scope.launch {
            val names = repository.serverNames.first()
            val shown = servers.associateBy { it.serverId }
            servers = copies.filter { it.first in names }.distinctBy { it.first }.map { (serverId, bookId) ->
                shown[serverId]?.copy(error = null) ?: ServerCollections(serverId, names.getValue(serverId), bookId)
            }
            coroutineScope { servers.map { async { loadServer(it) } }.awaitAll() }
            loading = false
        }
    }

    private suspend fun loadServer(server: ServerCollections) {
        val result = repository.ofBook(server.serverId, server.bookId)
        edit(server.serverId) { now ->
            when (result) {
                is Outcome.Success -> now.copy(found = result.value, error = null)
                // One that answered before stays as it was.
                is Outcome.Failure -> if (now.found != null) now else now.copy(error = result.error)
            }
        }
    }

    /** Puts the book in [row]'s collection, or takes it out when it's there. */
    fun toggle(row: BookCollection) {
        val key = row.group.key
        if (!row.editable || _notes[key]?.saving == true) return
        val server = servers.firstOrNull { it.serverId == row.group.serverId } ?: return
        val adding = !row.hasBook
        _notes[key] = RowNote(saving = true, adding = adding)
        scope.launch {
            when (val result = repository.setMember(row.group, server.bookId, adding)) {
                is Outcome.Success -> {
                    editRow(row.group) { it.with(adding) }
                    _notes.remove(key)
                    // Some servers drop a collection with the last thing in it.
                    if (!adding && row.group.bookCount == 1) loadServer(server)
                }
                is Outcome.Failure ->
                    _notes[key] = RowNote(saving = false, adding, CollectionTexts.notChanged(adding, result.error, server.serverName))
            }
        }
    }

    /** A collection just made here: first in its server's list, with the book in it or not. */
    fun created(group: BookGroup, holds: CollectionHolds, hasBook: Boolean) {
        edit(group.serverId) { now ->
            val found = now.found ?: return@edit now
            val row = BookCollection(group.copy(bookCount = if (hasBook) 1 else 0), holds, hasBook, editable = true)
            now.copy(found = found.copy(collections = listOf(row) + found.collections.filterNot { it.group.key == group.key }))
        }
        if (!hasBook) {
            _notes[group.key] = RowNote(saving = false, adding = true, "Created, but the book wasn't added. Tap to try again.")
        }
    }

    private fun BookCollection.with(added: Boolean) = copy(
        hasBook = added,
        group = group.copy(bookCount = group.bookCount?.let { (if (added) it + 1 else it - 1).coerceAtLeast(0) }),
    )

    private fun editRow(group: BookGroup, change: (BookCollection) -> BookCollection) = edit(group.serverId) { now ->
        now.copy(found = now.found?.let { found -> found.copy(collections = found.collections.map { if (it.group.key == group.key) change(it) else it }) })
    }

    private fun edit(serverId: String, change: (ServerCollections) -> ServerCollections) {
        servers = servers.map { if (it.serverId == serverId) change(it) else it }
    }
}
