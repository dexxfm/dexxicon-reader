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
import net.dexxicon.reader.core.model.CreatedCollection
import net.dexxicon.reader.core.model.NewCollectionHome
import net.dexxicon.reader.core.model.Server

/**
 * issues #731, #732 — your servers' collections as something to change: putting a book in one,
 * taking it out, and making one. [CatalogRepository] lists and opens them.
 */
class CollectionsRepository(
    private val servers: Flow<List<Server>>,
    /** What changes a server's collections; null for one the app can't change. */
    private val editorOf: (Server) -> CollectionEditor?,
    private val io: CoroutineDispatcher,
) {
    /** The servers whose collections can be changed from the app, by id. */
    val serverNames: Flow<Map<String, String>> =
        servers.map { list -> list.filter { editorOf(it) != null }.associate { it.id to it.displayName } }

    private val _changed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Each time a collection was made or something was put in or taken out from the app. */
    val changed: SharedFlow<Unit> = _changed.asSharedFlow()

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
