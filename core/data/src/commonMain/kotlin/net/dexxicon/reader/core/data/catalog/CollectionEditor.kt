package net.dexxicon.reader.core.data.catalog

import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.BookCollections
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.CollectionHolds
import net.dexxicon.reader.core.model.CollectionRights
import net.dexxicon.reader.core.model.CreatedCollection
import net.dexxicon.reader.core.model.NewCollectionRule
import net.dexxicon.reader.core.model.RenamedCollection
import net.dexxicon.reader.core.model.Server

/**
 * issues #731, #732 — changes one server family's collections. These throw when the server
 * refuses or can't be reached; [collectionCall] turns that into an [Outcome].
 */
interface CollectionEditor {

    /** What a collection made without a book holds. */
    val holds: CollectionHolds get() = CollectionHolds.BOOKS

    /** New collections here are seen by everyone who can open the library. */
    val sharedWithEveryone: Boolean get() = false

    /** Every collection the account sees, which of them hold [bookId], and which it may change. */
    suspend fun forBook(server: Server, bookId: String): BookCollections

    /** Puts [bookId] in [collection], or takes it out ([inIt] false). */
    suspend fun setMember(server: Server, collection: BookGroup, bookId: String, inIt: Boolean)

    /** What [collection] holds if the account may take things out of it; null if it may not. */
    suspend fun changeable(server: Server, collection: BookGroup): CollectionHolds?

    /** Whether the account can make a collection without a book to put in it. */
    suspend fun newCollectionRule(server: Server): NewCollectionRule

    /** Makes a collection called [name]. [bookId] goes straight in where the server takes a first book. */
    suspend fun create(server: Server, name: String, holds: CollectionHolds, bookId: String?): CreatedCollection

    /**
     * issue #743 — what the account may do to each of [collections] (this server's) as a whole,
     * by [BookGroup.id]. One it no longer finds is left out.
     */
    suspend fun rights(server: Server, collections: List<BookGroup>): Map<String, CollectionRights>

    /** Renames [collection]. [RenamedCollection.NameTaken] when another of the account's already has [name]. */
    suspend fun rename(server: Server, collection: BookGroup, name: String): RenamedCollection

    /** Deletes [collection]; the books in it stay. */
    suspend fun delete(server: Server, collection: BookGroup)
}

/** issue #743 — the same name to a person: case and the spaces around it don't count. */
internal fun String.sameName(other: String): Boolean = trim().equals(other.trim(), ignoreCase = true)

/** A server that keeps no empty lists was asked to take the last book out of one. */
internal class LastBookException : RuntimeException()

/** issue #743 — the collection asked about isn't on the server any more. */
internal class NotThereException : RuntimeException()

/** [block]'s answer, or what went wrong in the app's own terms. */
internal suspend fun <T> collectionCall(server: Server, block: suspend () -> T): Outcome<T> = try {
    Outcome.Success(block())
} catch (e: CancellationException) {
    throw e
} catch (_: LastBookException) {
    Outcome.Failure(DexxiconError.Unsupported("${server.displayName} doesn't keep empty lists, and this is the only one in it."))
} catch (_: NotThereException) {
    Outcome.Failure(DexxiconError.NotFound("That's no longer on the server"))
} catch (e: ResponseException) {
    when (val status = e.response.status.value) {
        401, 403 -> Outcome.Failure(DexxiconError.Unauthorized("${server.displayName} didn't allow it"))
        404 -> Outcome.Failure(DexxiconError.NotFound("That's no longer on the server"))
        else -> Outcome.Failure(DexxiconError.Network("Server returned HTTP $status"))
    }
} catch (e: IOException) {
    Outcome.Failure(DexxiconError.Network(e.message ?: "Network error", cause = e))
} catch (e: Exception) {
    Outcome.Failure(DexxiconError.Unknown(e.message, e))
}
