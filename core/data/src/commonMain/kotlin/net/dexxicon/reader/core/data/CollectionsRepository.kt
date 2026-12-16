package net.dexxicon.reader.core.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.catalog.CollectionEditor
import net.dexxicon.reader.core.data.catalog.collectionCall
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.data.pairing.NarrationAudio
import net.dexxicon.reader.core.model.BookCollections
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.CollectionHolds
import net.dexxicon.reader.core.model.CollectionRights
import net.dexxicon.reader.core.model.CreatedCollection
import net.dexxicon.reader.core.model.HomeLayout
import net.dexxicon.reader.core.model.NewCollectionHome
import net.dexxicon.reader.core.model.RenamedCollection
import net.dexxicon.reader.core.model.Server

/** issue #743 — a collection renamed or deleted from the app, for the screens showing it to follow. */
sealed interface CollectionEdit {
    /** The collection as it was. */
    val group: BookGroup

    data class Renamed(override val group: BookGroup, val name: String) : CollectionEdit

    data class Deleted(override val group: BookGroup) : CollectionEdit
}

/**
 * issues #731, #732, #743 — your servers' collections as something to change: putting a book in
 * one, taking it out, making one, renaming and deleting one. [CatalogRepository] lists and opens them.
 */
class CollectionsRepository(
    private val servers: Flow<List<Server>>,
    /** What changes a server's collections; null for one the app can't change. */
    private val editorOf: (Server) -> CollectionEditor?,
    private val io: CoroutineDispatcher,
    /** issue #743 — changes Home's layout, so a pinned collection follows a rename or a delete. */
    private val updateHomeLayout: suspend ((HomeLayout) -> HomeLayout) -> Unit = {},
) {
    /** The servers whose collections can be changed from the app, by id. */
    val serverNames: Flow<Map<String, String>> =
        servers.map { list -> list.filter { editorOf(it) != null }.associate { it.id to it.displayName } }

    private val _changed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Each time a collection was made, renamed or deleted, or something was put in or taken out from the app. */
    val changed: SharedFlow<Unit> = _changed.asSharedFlow()

    private val _edits = MutableSharedFlow<CollectionEdit>(extraBufferCapacity = 8)

    /** issue #743 — each collection renamed or deleted from the app. */
    val edits: SharedFlow<CollectionEdit> = _edits.asSharedFlow()

    /** The collections of [bookId]'s server: which hold it, and which can be changed. */
    suspend fun ofBook(serverId: String, bookId: String): Outcome<BookCollections> =
        editing(serverId) { server, editor -> editor.forBook(server, wholeBookId(bookId)) }

    /** Puts [bookId] in [collection], or takes it out ([inIt] false). */
    suspend fun setMember(collection: BookGroup, bookId: String, inIt: Boolean): Outcome<Unit> =
        editing(collection.serverId) { server, editor ->
            editor.setMember(server, collection, wholeBookId(bookId), inIt)
        }.alsoTellOthers()

    /** What [collection] holds if this account may take things out of it; null if it may not. */
    suspend fun changeable(collection: BookGroup): Outcome<CollectionHolds?> =
        editing(collection.serverId) { server, editor -> editor.changeable(server, collection) }

    /** Every server a new collection could go on, each with whether it can right now. */
    suspend fun homes(): List<Pair<Server, Outcome<NewCollectionHome>>> = withContext(io) {
        val places = servers.first().mapNotNull { server -> editorOf(server)?.let { server to it } }
        coroutineScope {
            places.map { (server, editor) ->
                async {
                    server to inTime(server, places.size) {
                        collectionCall(server) {
                            NewCollectionHome(
                                serverId = server.id,
                                serverName = server.displayName,
                                rule = editor.newCollectionRule(server),
                                holds = editor.holds,
                                sharedWithEveryone = editor.sharedWithEveryone,
                            )
                        }
                    }
                }
            }.awaitAll()
        }
    }

    /**
     * Makes a collection called [name] and, with [bookId], puts the book in it. When only the
     * second part fails, the collection is still made: [CreatedCollection.Created.hasBook] is false.
     */
    suspend fun create(serverId: String, name: String, holds: CollectionHolds, bookId: String?): Outcome<CreatedCollection> =
        editing(serverId) { server, editor ->
            val book = bookId?.let(::wholeBookId)
            val made = editor.create(server, name.trim(), holds, book)
            if (made !is CreatedCollection.Created || made.hasBook || book == null) return@editing made
            val added = collectionCall(server) { editor.setMember(server, made.group, book, inIt = true) }
            made.copy(hasBook = added is Outcome.Success)
        }.alsoTellOthers()

    /**
     * issue #743 — what this account may do to each of [collections] as a whole, by
     * [BookGroup.key]. A server that can't say (or can't change its collections) is left out.
     */
    suspend fun rights(collections: List<BookGroup>): Map<String, CollectionRights> = withContext(io) {
        val known = servers.first().associateBy { it.id }
        coroutineScope {
            collections.groupBy { it.serverId }.mapNotNull { (serverId, groups) ->
                val server = known[serverId] ?: return@mapNotNull null
                val editor = editorOf(server) ?: return@mapNotNull null
                async {
                    val found = inTime(server, known.size) { collectionCall(server) { editor.rights(server, groups) } }
                    (found as? Outcome.Success)?.value.orEmpty().mapNotNull { (id, rights) ->
                        groups.firstOrNull { it.id == id }?.let { it.key to rights }
                    }
                }
            }.awaitAll().flatten().toMap()
        }
    }

    /** issue #743 — renames [collection] to [name] (trimmed); a pin on Home takes the new name. */
    suspend fun rename(collection: BookGroup, name: String): Outcome<RenamedCollection> {
        val clean = name.trim()
        val result = editing(collection.serverId) { server, editor -> editor.rename(server, collection, clean) }
        if (result is Outcome.Success && result.value is RenamedCollection.Renamed) {
            updateHomeLayout { it.renamedPin(collection, clean) }
            _edits.tryEmit(CollectionEdit.Renamed(collection, clean))
            _changed.tryEmit(Unit)
        }
        return result
    }

    /** issue #743 — deletes [collection] (its books stay); its pin on Home goes too. */
    suspend fun delete(collection: BookGroup): Outcome<Unit> {
        val result = editing(collection.serverId) { server, editor -> editor.delete(server, collection) }
        if (result is Outcome.Success) {
            updateHomeLayout { it.unpinned(collection) }
            _edits.tryEmit(CollectionEdit.Deleted(collection))
            _changed.tryEmit(Unit)
        }
        return result
    }

    private fun <T> Outcome<T>.alsoTellOthers(): Outcome<T> = also {
        if (it is Outcome.Success && it.value != CreatedCollection.NameTaken) _changed.tryEmit(Unit)
    }

    private suspend fun <T> editing(serverId: String, block: suspend (Server, CollectionEditor) -> T): Outcome<T> = withContext(io) {
        val server = servers.first().firstOrNull { it.id == serverId }
        val editor = server?.let(editorOf)
            ?: return@withContext Outcome.Failure(DexxiconError.Unsupported("This server's collections can't be changed from the app"))
        collectionCall(server) { block(server, editor) }
    }

    /** issue #617 — a book's narration, or its audiobook half, is the book itself to its server. */
    private fun wholeBookId(bookId: String): String =
        NarrationAudio.bookIdOf(bookId) ?: AudiobookHalf.bookIdOf(bookId) ?: bookId
}
