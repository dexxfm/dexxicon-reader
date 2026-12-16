package net.dexxicon.reader.core.data.catalog

import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import net.dexxicon.reader.core.model.BookCollection
import net.dexxicon.reader.core.model.BookCollections
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.CollectionHolds
import net.dexxicon.reader.core.model.CollectionRights
import net.dexxicon.reader.core.model.CreatedCollection
import net.dexxicon.reader.core.model.NewCollectionRule
import net.dexxicon.reader.core.model.RenamedCollection
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.serverapi.browse.AbsCollection
import net.dexxicon.reader.core.serverapi.browse.AudiobookshelfBrowseApi
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.BookOrbitCollection
import net.dexxicon.reader.core.serverapi.browse.BookOrbitNewCollection
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBrowseApi
import net.dexxicon.reader.core.serverapi.browse.GrimmoryShelf
import net.dexxicon.reader.core.serverapi.browse.GrimmoryShelfUpdate
import net.dexxicon.reader.core.serverapi.browse.GrimmoryShelvesAssignment
import net.dexxicon.reader.core.serverapi.browse.KavitaBrowseApi
import net.dexxicon.reader.core.serverapi.browse.KavitaCollection
import net.dexxicon.reader.core.serverapi.browse.KavitaReadingList
import net.dexxicon.reader.core.serverapi.browse.KavitaUser
import net.dexxicon.reader.core.serverapi.browse.KomgaBrowseApi
import net.dexxicon.reader.core.serverapi.browse.KomgaCollection
import net.dexxicon.reader.core.serverapi.browse.KomgaReadList
import net.dexxicon.reader.core.serverapi.browse.StorytellerApi
import net.dexxicon.reader.core.serverapi.browse.StorytellerCollection

private fun collection(server: Server, id: String, name: String, count: Int?, cover: String? = null) = BookGroup(
    serverId = server.id,
    kind = BookGroupKind.COLLECTION,
    id = id,
    name = name,
    bookCount = count,
    coverUrl = cover,
    serverName = server.displayName,
)

private fun ResponseException.isStatus(code: Int) = response.status.value == code

/** BookOrbit: anyone makes collections, and changes their own. */
internal class BookOrbitCollections(private val api: BookOrbitBrowseApi) : CollectionEditor {

    override suspend fun forBook(server: Server, bookId: String): BookCollections = coroutineScope {
        val all = async { api.collections(server.resolve(PATH)) }
        // Asked with a book, the server lists the account's own collections and counts it in each.
        val holding = api.collections(server.resolve("$PATH?bookIds=${bookId.toLong()}"))
            .filter { (it.memberCount ?: 0) > 0 }.map { it.id }.toSet()
        BookCollections(
            collections = all.await().filter { it.isBooks }.map {
                BookCollection(it.toGroup(server), CollectionHolds.BOOKS, hasBook = it.id in holding, editable = it.isOwner != false)
            },
            canCreate = listOf(CollectionHolds.BOOKS),
        )
    }

    override suspend fun setMember(server: Server, collection: BookGroup, bookId: String, inIt: Boolean) {
        val url = server.resolve("$PATH/${collection.id}/books")
        if (inIt) api.addToCollection(url, bookId.toLong()) else api.removeFromCollection(url, bookId.toLong())
    }

    override suspend fun changeable(server: Server, collection: BookGroup): CollectionHolds? =
        CollectionHolds.BOOKS.takeIf { api.collections(server.resolve(PATH)).any { it.id.toString() == collection.id && it.isOwner != false } }

    override suspend fun newCollectionRule(server: Server) = NewCollectionRule.ALLOWED

    override suspend fun create(server: Server, name: String, holds: CollectionHolds, bookId: String?): CreatedCollection = try {
        val made = api.createCollection(server.resolve(PATH), BookOrbitNewCollection(name, ICON))
        CreatedCollection.Created(made.toGroup(server), hasBook = false)
    } catch (e: ResponseException) {
        if (e.isStatus(409)) CreatedCollection.NameTaken else throw e
    }

    private fun BookOrbitCollection.toGroup(server: Server) = collection(server, id.toString(), name, bookCount)

    override suspend fun rights(server: Server, collections: List<BookGroup>): Map<String, CollectionRights> {
        val all = api.collections(server.resolve(PATH)).associateBy { it.id.toString() }
        return collections.mapNotNull { group ->
            all[group.id]?.let { found ->
                val own = found.isOwner != false
                group.id to CollectionRights(own, own, sharedWithEveryone = found.isPublic == true, ownedByOther = !own)
            }
        }.toMap()
    }

    override suspend fun rename(server: Server, collection: BookGroup, name: String): RenamedCollection {
        // Names are the account's own: somebody else's shared one may be called the same.
        val taken = api.collections(server.resolve(PATH)).any { it.id.toString() != collection.id && it.isOwner != false && it.name.sameName(name) }
        if (taken) return RenamedCollection.NameTaken
        return try {
            api.renameCollection(server.resolve("$PATH/${collection.id}"), name)
            RenamedCollection.Renamed(collection.copy(name = name))
        } catch (e: ResponseException) {
            if (e.isStatus(409)) RenamedCollection.NameTaken else throw e
        }
    }

    override suspend fun delete(server: Server, collection: BookGroup) = api.deleteCollection(server.resolve("$PATH/${collection.id}"))

    private companion object {
        const val PATH = "/api/v1/collections"

        /** What BookOrbit itself shows for a collection whose icon it doesn't know. */
        const val ICON = "FolderOpen"
    }
}

/** Grimmory: its collections are shelves. Anyone makes them, and changes their own. */
internal class GrimmoryCollections(private val api: GrimmoryBrowseApi) : CollectionEditor {

    override suspend fun forBook(server: Server, bookId: String): BookCollections = coroutineScope {
        val shelves = async { api.shelves(server.resolve(PATH)) }
        val account = async { api.me(server.resolve(ME)).id }
        val holding = api.book(server.resolve("/api/v1/books/${bookId.toLong()}")).shelves.map { it.id }.toSet()
        val me = account.await()
        BookCollections(
            collections = shelves.await().map {
                BookCollection(it.toGroup(server), CollectionHolds.BOOKS, hasBook = it.id in holding, editable = it.isOf(me))
            },
            canCreate = listOf(CollectionHolds.BOOKS),
        )
    }

    private fun GrimmoryShelf.isOf(account: Long?): Boolean =
        if (userId != null && account != null) userId == account else !publicShelf

    override suspend fun setMember(server: Server, collection: BookGroup, bookId: String, inIt: Boolean) {
        val shelf = listOf(collection.id.toLong())
        api.assignShelves(
            server.resolve("/api/v1/books/shelves"),
            GrimmoryShelvesAssignment(
                bookIds = listOf(bookId.toLong()),
                shelvesToAssign = shelf.takeIf { inIt }.orEmpty(),
                shelvesToUnassign = shelf.takeUnless { inIt }.orEmpty(),
            ),
        )
    }

    override suspend fun changeable(server: Server, collection: BookGroup): CollectionHolds? {
        val me = api.me(server.resolve(ME)).id
        return CollectionHolds.BOOKS.takeIf { api.shelves(server.resolve(PATH)).any { it.id.toString() == collection.id && it.isOf(me) } }
    }

    override suspend fun newCollectionRule(server: Server) = NewCollectionRule.ALLOWED

    override suspend fun create(server: Server, name: String, holds: CollectionHolds, bookId: String?): CreatedCollection = try {
        CreatedCollection.Created(api.createShelf(server.resolve(PATH), name).toGroup(server), hasBook = false)
    } catch (e: ResponseException) {
        if (e.isStatus(409)) CreatedCollection.NameTaken else throw e
    }

    private fun GrimmoryShelf.toGroup(server: Server) = collection(server, id.toString(), name, bookCount)

    override suspend fun rights(server: Server, collections: List<BookGroup>): Map<String, CollectionRights> = coroutineScope {
        val account = async { api.me(server.resolve(ME)).id }
        val all = api.shelves(server.resolve(PATH)).associateBy { it.id.toString() }
        val me = account.await()
        collections.mapNotNull { group ->
            all[group.id]?.let { shelf ->
                val own = shelf.isOf(me)
                group.id to CollectionRights(own, own, sharedWithEveryone = shelf.publicShelf, ownedByOther = !own)
            }
        }.toMap()
    }

    override suspend fun rename(server: Server, collection: BookGroup, name: String): RenamedCollection {
        val me = api.me(server.resolve(ME)).id
        val shelves = api.shelves(server.resolve(PATH))
        val shelf = shelves.firstOrNull { it.id.toString() == collection.id } ?: throw NotThereException()
        // The server checks a new shelf's name, but not a renamed one's.
        if (shelves.any { it.id != shelf.id && it.isOf(me) && it.name.sameName(name) }) return RenamedCollection.NameTaken
        return try {
            // It takes the icon and the public flag with the name; sent as they were, they stay.
            api.updateShelf(server.resolve("$PATH/${shelf.id}"), GrimmoryShelfUpdate(name, shelf.icon, shelf.iconType, shelf.publicShelf))
            RenamedCollection.Renamed(collection.copy(name = name))
        } catch (e: ResponseException) {
            if (e.isStatus(409)) RenamedCollection.NameTaken else throw e
        }
    }

    override suspend fun delete(server: Server, collection: BookGroup) = api.deleteShelf(server.resolve("$PATH/${collection.id}"))

    private companion object {
        const val PATH = "/api/v1/shelves"
        const val ME = "/api/v1/users/me"
    }
}

/**
 * Kavita: reading lists of chapters, which is what the app's books are, and collections of
 * series. You change your own; an administrator also changes other people's reading lists. A
 * read-only account changes nothing. The card of a whole series only goes into collections.
 */
internal class KavitaCollections(private val api: KavitaBrowseApi) : CollectionEditor {

    override val holds get() = CollectionHolds.ISSUES

    private suspend fun account(server: Server): KavitaUser = api.account(server.resolve("/api/Account/refresh-account"))
    private fun KavitaUser.has(role: String) = roles.any { it.equals(role, ignoreCase = true) }
    private val KavitaUser.readOnly get() = has("Read Only")
    private fun KavitaUser.owns(owner: String?, promoted: Boolean) =
        if (owner != null && username != null) owner.equals(username, ignoreCase = true) else !promoted

    private fun KavitaUser.mayChange(list: KavitaReadingList) = !readOnly && (has("Admin") || owns(list.ownerUserName, list.promoted))
    private fun KavitaUser.mayChange(collection: KavitaCollection) = !readOnly && owns(collection.owner, collection.promoted)

    private suspend fun lists(server: Server): List<KavitaReadingList> =
        api.readingLists(server.resolve("/api/ReadingList/lists?PageNumber=1&PageSize=$ALL&includePromoted=true"))

    private suspend fun collections(server: Server): List<KavitaCollection> =
        api.collections(server.resolve("/api/Collection?ownedOnly=false"))

    /** The series a series card stands for; null for a chapter's own id. */
    private fun seriesCard(bookId: String): Int? =
        bookId.removePrefix(KavitaCatalogSource.SERIES_PREFIX).takeIf { it != bookId }?.toInt()

    private suspend fun seriesIdOf(server: Server, bookId: String): Int =
        seriesCard(bookId) ?: api.seriesForChapter(server.resolve("/api/Search/series-for-chapter?chapterId=$bookId")).id

    /** The chapter's entries in a reading list: taking it out is taking these out. */
    private suspend fun itemIds(server: Server, listId: Int, chapterId: String): List<Int> =
        api.readingListItems(server.resolve("/api/ReadingList/items?readingListId=$listId"))
            .filter { it.chapterId.toString() == chapterId }.map { it.id }

    override suspend fun forBook(server: Server, bookId: String): BookCollections = coroutineScope {
        val account = async { account(server) }
        val collections = async { collections(server) }
        val single = seriesCard(bookId) == null
        val readingLists = async { if (single) lists(server) else emptyList() }
        val series = seriesIdOf(server, bookId)
        val ofSeries = async {
            api.collections(server.resolve("/api/Collection/all-series?seriesId=$series&ownedOnly=false")).map { it.id }.toSet()
        }
        val size = async {
            runCatching { api.volumes(server.resolve("/api/Series/volumes?seriesId=$series")).sumOf { it.chapters.size } }.getOrNull()
        }
        // The lists with anything of this series in them, then which of those hold this chapter.
        val holding = if (readingLists.await().isEmpty()) {
            emptySet()
        } else {
            api.readingListsOfSeries(server.resolve("/api/ReadingList/lists-for-series?seriesId=$series"))
                .map { list -> async { list.id.takeIf { itemIds(server, it, bookId).isNotEmpty() } } }
                .awaitAll().filterNotNull().toSet()
        }
        val me = account.await()
        val inCollections = ofSeries.await()
        BookCollections(
            collections = readingLists.await().map {
                BookCollection(
                    it.toGroup(server), CollectionHolds.ISSUES, hasBook = it.id in holding,
                    editable = me.mayChange(it),
                )
            } + collections.await().map {
                BookCollection(
                    it.toGroup(server), CollectionHolds.SERIES, hasBook = it.id in inCollections,
                    editable = me.mayChange(it),
                )
            },
            canCreate = when {
                me.readOnly -> emptyList()
                single -> listOf(CollectionHolds.ISSUES, CollectionHolds.SERIES)
                else -> listOf(CollectionHolds.SERIES)
            },
            seriesSize = size.await()?.takeIf { it > 0 },
        )
    }

    override suspend fun setMember(server: Server, collection: BookGroup, bookId: String, inIt: Boolean) {
        if (collection.id.startsWith(KavitaCatalogSource.READING_LIST_PREFIX)) {
            val list = collection.id.removePrefix(KavitaCatalogSource.READING_LIST_PREFIX).toInt()
            if (inIt) addToList(server, list, bookId) else removeFromList(server, list, bookId)
            return
        }
        val id = collection.id.removePrefix(KavitaCatalogSource.COLLECTION_PREFIX).toInt()
        val series = seriesIdOf(server, bookId)
        if (!inIt) return removeSeries(server, id, collection.name, series)
        try {
            addSeries(server, id, collection.name, series)
        } catch (e: ResponseException) {
            // Kavita deletes a collection with its last series, so putting that one back makes it again.
            if (!e.isStatus(400) || collections(server).any { it.id == id }) throw e
            addSeries(server, 0, collection.name, series)
        }
    }

    private suspend fun addToList(server: Server, list: Int, chapterId: String) {
        val series = seriesIdOf(server, chapterId)
        api.change(
            server.resolve("/api/ReadingList/update-by-chapter"),
            buildJsonObject {
                put("chapterId", chapterId.toInt())
                put("seriesId", series)
                put("readingListId", list)
            },
        )
    }

    private suspend fun removeFromList(server: Server, list: Int, chapterId: String) =
        itemIds(server, list, chapterId).forEach { item ->
            api.change(
                server.resolve("/api/ReadingList/delete-item"),
                buildJsonObject {
                    put("readingListId", list)
                    put("readingListItemId", item)
                    put("fromPosition", 0)
                    put("toPosition", 0)
                },
            )
        }

    /** [id] 0 makes the collection. */
    private suspend fun addSeries(server: Server, id: Int, title: String, series: Int) = api.change(
        server.resolve("/api/Collection/update-for-series"),
        buildJsonObject {
            put("collectionTagId", id)
            put("collectionTagTitle", title)
            put("seriesIds", buildJsonArray { add(series) })
        },
    )

    private suspend fun removeSeries(server: Server, id: Int, title: String, series: Int) = api.change(
        server.resolve("/api/Collection/update-series"),
        buildJsonObject {
            putJsonObject("tag") {
                put("id", id)
                put("title", title)
            }
            put("seriesIdsToRemove", buildJsonArray { add(series) })
        },
    )

    override suspend fun changeable(server: Server, collection: BookGroup): CollectionHolds? {
        val me = account(server)
        return if (collection.id.startsWith(KavitaCatalogSource.READING_LIST_PREFIX)) {
            CollectionHolds.ISSUES.takeIf { lists(server).any { KavitaCatalogSource.READING_LIST_PREFIX + it.id == collection.id && me.mayChange(it) } }
        } else {
            CollectionHolds.SERIES.takeIf { collections(server).any { KavitaCatalogSource.COLLECTION_PREFIX + it.id == collection.id && me.mayChange(it) } }
        }
    }

    override suspend fun newCollectionRule(server: Server) =
        if (account(server).readOnly) NewCollectionRule.NOT_ALLOWED else NewCollectionRule.ALLOWED

    override suspend fun create(server: Server, name: String, holds: CollectionHolds, bookId: String?): CreatedCollection =
        if (holds == CollectionHolds.SERIES) createOfSeries(server, name, requireNotNull(bookId)) else createReadingList(server, name)

    private suspend fun createOfSeries(server: Server, name: String, bookId: String): CreatedCollection {
        val before = collections(server)
        val me = account(server)
        // Kavita makes a second one of a name without complaint, which nobody could tell apart here.
        if (before.any { it.title.equals(name, ignoreCase = true) && me.owns(it.owner, it.promoted) }) return CreatedCollection.NameTaken
        addSeries(server, 0, name, seriesIdOf(server, bookId))
        // The answer doesn't say which one it made.
        val known = before.map { it.id }.toSet()
        val made = collections(server).first { it.id !in known && it.title == name }
        return CreatedCollection.Created(made.toGroup(server), hasBook = true)
    }

    private suspend fun createReadingList(server: Server, name: String): CreatedCollection = try {
        val made = api.createReadingList(server.resolve("/api/ReadingList/create"), name)
        CreatedCollection.Created(made.toGroup(server), hasBook = false)
    } catch (e: ResponseException) {
        // A taken name is a plain 400, as other mistakes are.
        if (e.isStatus(400) && lists(server).any { it.title.equals(name, ignoreCase = true) }) CreatedCollection.NameTaken else throw e
    }

    override suspend fun rights(server: Server, collections: List<BookGroup>): Map<String, CollectionRights> = coroutineScope {
        val account = async { account(server) }
        val lists = async {
            if (collections.any { it.id.startsWith(KavitaCatalogSource.READING_LIST_PREFIX) }) lists(server) else emptyList()
        }
        val ofSeries = async {
            if (collections.any { it.id.startsWith(KavitaCatalogSource.COLLECTION_PREFIX) }) collections(server) else emptyList()
        }
        val me = account.await()
        val byId = lists.await().associate { KavitaCatalogSource.READING_LIST_PREFIX + it.id to me.rightsTo(it) } +
            ofSeries.await().associate { KavitaCatalogSource.COLLECTION_PREFIX + it.id to me.rightsTo(it) }
        collections.mapNotNull { group -> byId[group.id]?.let { group.id to it } }.toMap()
    }

    /** An administrator renames anybody's reading list, but deletes only its own: the server quietly does nothing otherwise. */
    private fun KavitaUser.rightsTo(list: KavitaReadingList): CollectionRights {
        val own = owns(list.ownerUserName, list.promoted)
        return CollectionRights(
            canRename = mayChange(list),
            canDelete = !readOnly && own,
            sharedWithEveryone = list.promoted,
            ownedByOther = !own,
            holds = CollectionHolds.ISSUES,
        )
    }

    /** One synced from another site (a MAL stack) keeps that site's name. */
    private fun KavitaUser.rightsTo(collection: KavitaCollection): CollectionRights = CollectionRights(
        canRename = mayChange(collection) && collection.isKavitas,
        canDelete = mayChange(collection),
        sharedWithEveryone = collection.promoted,
        ownedByOther = !owns(collection.owner, collection.promoted),
        holds = CollectionHolds.SERIES,
    )

    override suspend fun rename(server: Server, collection: BookGroup, name: String): RenamedCollection =
        if (collection.id.startsWith(KavitaCatalogSource.READING_LIST_PREFIX)) {
            renameList(server, collection, name)
        } else {
            renameCollection(server, collection, name)
        }

    private suspend fun renameList(server: Server, collection: BookGroup, name: String): RenamedCollection {
        val id = collection.id.removePrefix(KavitaCatalogSource.READING_LIST_PREFIX).toInt()
        fun List<KavitaReadingList>.taken() = any { it.id != id && it.title.sameName(name) }
        if (lists(server).taken()) return RenamedCollection.NameTaken
        // It sets everything it's sent, so what isn't changing goes back as it was.
        val now = api.detail(server.resolve("/api/ReadingList?readingListId=$id"))
        val body = buildJsonObject {
            put("readingListId", id)
            put("title", name)
            put("summary", now["summary"]?.jsonPrimitive?.contentOrNull ?: "")
            listOf("promoted", "coverImageLocked", "startingMonth", "startingYear", "endingMonth", "endingYear").forEach { key ->
                now[key]?.let { put(key, it) }
            }
            put(
                "tags",
                buildJsonArray {
                    (now["tags"] as? JsonArray)?.forEach { tag -> tag.jsonObject["title"]?.jsonPrimitive?.contentOrNull?.let { add(it) } }
                },
            )
        }
        return try {
            api.change(server.resolve("/api/ReadingList/update"), body)
            RenamedCollection.Renamed(collection.copy(name = name))
        } catch (e: ResponseException) {
            // A taken name is a plain 400, as other mistakes are.
            if (e.isStatus(400) && lists(server).taken()) RenamedCollection.NameTaken else throw e
        }
    }

    private suspend fun renameCollection(server: Server, collection: BookGroup, name: String): RenamedCollection {
        val id = collection.id.removePrefix(KavitaCatalogSource.COLLECTION_PREFIX).toInt()
        val me = account(server)
        suspend fun taken() = collections(server).any { it.id != id && me.owns(it.owner, it.promoted) && it.title.sameName(name) }
        if (taken()) return RenamedCollection.NameTaken
        // The whole collection goes back with the new title, so its summary and cover stay.
        val now = api.detail(server.resolve("/api/Collection/single?collectionId=$id"))
        return try {
            api.change(server.resolve("/api/Collection/update"), JsonObject(now + ("title" to JsonPrimitive(name))))
            RenamedCollection.Renamed(collection.copy(name = name))
        } catch (e: ResponseException) {
            if (e.isStatus(400) && taken()) RenamedCollection.NameTaken else throw e
        }
    }

    override suspend fun delete(server: Server, collection: BookGroup) {
        if (collection.id.startsWith(KavitaCatalogSource.READING_LIST_PREFIX)) {
            api.remove(server.resolve("/api/ReadingList?readingListId=${collection.id.removePrefix(KavitaCatalogSource.READING_LIST_PREFIX)}"))
        } else {
            api.remove(server.resolve("/api/Collection?tagId=${collection.id.removePrefix(KavitaCatalogSource.COLLECTION_PREFIX)}"))
        }
    }

    private fun KavitaReadingList.toGroup(server: Server) = collection(
        server, KavitaCatalogSource.READING_LIST_PREFIX + id, title, itemCount,
        server.resolve("/api/Image/readinglist-cover?readingListId=$id"),
    )

    private fun KavitaCollection.toGroup(server: Server) = collection(
        server, KavitaCatalogSource.COLLECTION_PREFIX + id, title, itemCount,
        server.resolve("/api/Image/collection-cover?collectionTagId=$id"),
    )

    private companion object {
        const val ALL = 1000
    }
}

/**
 * Komga: read lists of books and collections of series, which everyone on the server sees and only
 * administrators change. It keeps no empty ones, and takes the whole list on every change.
 */
internal class KomgaCollections(private val api: KomgaBrowseApi) : CollectionEditor {

    override val holds get() = CollectionHolds.ISSUES
    override val sharedWithEveryone get() = true

    private suspend fun isAdmin(server: Server): Boolean =
        api.me(server.resolve("/api/v2/users/me")).roles.any { it.equals("ADMIN", ignoreCase = true) }

    private suspend fun readLists(server: Server): List<KomgaReadList> =
        api.readLists(server.resolve("$READ_LISTS?unpaged=true")).content

    private suspend fun collections(server: Server): List<KomgaCollection> =
        api.collections(server.resolve("$COLLECTIONS?unpaged=true")).content

    private suspend fun seriesIdOf(server: Server, bookId: String): String? =
        api.book(server.resolve("/api/v1/books/$bookId")).seriesId

    override suspend fun forBook(server: Server, bookId: String): BookCollections = coroutineScope {
        val admin = async { isAdmin(server) }
        val readLists = async { readLists(server) }
        val collections = async { collections(server) }
        val series = seriesIdOf(server, bookId)
        val size = series?.let { runCatching { api.series(server.resolve("/api/v1/series/$it")).booksCount }.getOrNull() }
        val mayChange = admin.await()
        BookCollections(
            // One with books hidden from this account can't be sent back whole, so it isn't offered.
            collections = readLists.await().map {
                BookCollection(it.toGroup(server), CollectionHolds.ISSUES, hasBook = bookId in it.bookIds, editable = mayChange && !it.filtered)
            } + collections.await().map {
                BookCollection(it.toGroup(server), CollectionHolds.SERIES, hasBook = series in it.seriesIds, editable = mayChange && !it.filtered)
            },
            canCreate = if (mayChange) listOf(CollectionHolds.ISSUES, CollectionHolds.SERIES) else emptyList(),
            seriesSize = size,
            sharedWithEveryone = true,
        )
    }

    override suspend fun setMember(server: Server, collection: BookGroup, bookId: String, inIt: Boolean) {
        if (collection.id.startsWith(KomgaCatalogSource.READ_LIST_PREFIX)) {
            val url = server.resolve("$READ_LISTS/${collection.id.removePrefix(KomgaCatalogSource.READ_LIST_PREFIX)}")
            change(url, "bookIds", api.readList(url).bookIds, bookId, inIt)
        } else {
            val url = server.resolve("$COLLECTIONS/${collection.id.removePrefix(KomgaCatalogSource.COLLECTION_PREFIX)}")
            change(url, "seriesIds", api.collection(url).seriesIds, requireNotNull(seriesIdOf(server, bookId)), inIt)
        }
    }

    private suspend fun change(url: String, field: String, now: List<String>, item: String, inIt: Boolean) {
        if (inIt == (item in now)) return
        val next = if (inIt) now + item else now - item
        if (next.isEmpty()) throw LastBookException()
        api.updateList(url, buildJsonObject { ids(field, next) })
    }

    private fun JsonObjectBuilder.ids(field: String, ids: List<String>) {
        put(field, buildJsonArray { ids.forEach { add(it) } })
    }

    override suspend fun changeable(server: Server, collection: BookGroup): CollectionHolds? {
        if (!isAdmin(server)) return null
        return if (collection.id.startsWith(KomgaCatalogSource.READ_LIST_PREFIX)) {
            CollectionHolds.ISSUES.takeIf { readLists(server).any { KomgaCatalogSource.READ_LIST_PREFIX + it.id == collection.id && !it.filtered } }
        } else {
            CollectionHolds.SERIES.takeIf { collections(server).any { KomgaCatalogSource.COLLECTION_PREFIX + it.id == collection.id && !it.filtered } }
        }
    }

    override suspend fun newCollectionRule(server: Server) =
        if (isAdmin(server)) NewCollectionRule.NEEDS_BOOK else NewCollectionRule.NOT_ALLOWED

    override suspend fun create(server: Server, name: String, holds: CollectionHolds, bookId: String?): CreatedCollection {
        val first = requireNotNull(bookId)
        return try {
            val made = if (holds == CollectionHolds.SERIES) {
                api.createCollection(server.resolve(COLLECTIONS), newList(name, ordered = false, "seriesIds", requireNotNull(seriesIdOf(server, first))))
                    .toGroup(server)
            } else {
                api.createReadList(server.resolve(READ_LISTS), newList(name, ordered = true, "bookIds", first)).toGroup(server)
            }
            CreatedCollection.Created(made, hasBook = true)
        } catch (e: ResponseException) {
            // A taken name is a plain 400, as other mistakes are.
            if (e.isStatus(400) && isTaken(server, name, holds)) CreatedCollection.NameTaken else throw e
        }
    }

    private fun newList(name: String, ordered: Boolean, field: String, first: String): JsonObject = buildJsonObject {
        put("name", name)
        put("ordered", ordered)
        ids(field, listOf(first))
    }

    private suspend fun isTaken(server: Server, name: String, holds: CollectionHolds): Boolean {
        val names = if (holds == CollectionHolds.SERIES) collections(server).map { it.name } else readLists(server).map { it.name }
        return names.any { it.equals(name, ignoreCase = true) }
    }

    override suspend fun rights(server: Server, collections: List<BookGroup>): Map<String, CollectionRights> {
        val admin = isAdmin(server)
        return collections.associate { group ->
            group.id to CollectionRights(
                canRename = admin,
                canDelete = admin,
                sharedWithEveryone = true,
                holds = if (group.id.startsWith(KomgaCatalogSource.READ_LIST_PREFIX)) CollectionHolds.ISSUES else CollectionHolds.SERIES,
            )
        }
    }

    private fun Server.urlOf(collection: BookGroup): String = if (collection.id.startsWith(KomgaCatalogSource.READ_LIST_PREFIX)) {
        resolve("$READ_LISTS/${collection.id.removePrefix(KomgaCatalogSource.READ_LIST_PREFIX)}")
    } else {
        resolve("$COLLECTIONS/${collection.id.removePrefix(KomgaCatalogSource.COLLECTION_PREFIX)}")
    }

    override suspend fun rename(server: Server, collection: BookGroup, name: String): RenamedCollection {
        val readList = collection.id.startsWith(KomgaCatalogSource.READ_LIST_PREFIX)
        suspend fun taken(): Boolean {
            val others = if (readList) {
                readLists(server).filter { KomgaCatalogSource.READ_LIST_PREFIX + it.id != collection.id }.map { it.name }
            } else {
                collections(server).filter { KomgaCatalogSource.COLLECTION_PREFIX + it.id != collection.id }.map { it.name }
            }
            return others.any { it.sameName(name) }
        }
        if (taken()) return RenamedCollection.NameTaken
        return try {
            // Only the name is sent: what's in it stays, books hidden from this account included.
            api.updateList(server.urlOf(collection), buildJsonObject { put("name", name) })
            RenamedCollection.Renamed(collection.copy(name = name))
        } catch (e: ResponseException) {
            if (e.isStatus(400) && taken()) RenamedCollection.NameTaken else throw e
        }
    }

    override suspend fun delete(server: Server, collection: BookGroup) = api.deleteList(server.urlOf(collection))

    private fun KomgaReadList.toGroup(server: Server) = collection(
        server, KomgaCatalogSource.READ_LIST_PREFIX + id, name, bookIds.size, server.resolve("$READ_LISTS/$id/thumbnail"),
    )

    private fun KomgaCollection.toGroup(server: Server) =
        collection(server, KomgaCatalogSource.COLLECTION_PREFIX + id, name, seriesIds.size)

    private companion object {
        const val READ_LISTS = "/api/v1/readlists"
        const val COLLECTIONS = "/api/v1/collections"
    }
}

/**
 * Audiobookshelf: a library's collections are everybody's who can open it, and an account with the
 * "update" permission changes them. A new one needs a first book.
 */
internal class AudiobookshelfCollections(private val api: AudiobookshelfBrowseApi) : CollectionEditor {

    override val sharedWithEveryone get() = true

    private suspend fun mayChange(server: Server): Boolean = api.me(server.resolve("/api/me")).permissions.update

    private suspend fun libraryOf(server: Server, bookId: String): String =
        requireNotNull(api.item(server.resolve("/api/items/$bookId")).libraryId)

    private suspend fun collections(server: Server, library: String): List<AbsCollection> =
        api.collections(server.resolve("/api/libraries/$library/collections")).results

    override suspend fun forBook(server: Server, bookId: String): BookCollections = coroutineScope {
        val permission = async { mayChange(server) }
        // A collection holds one library's books, so only this book's library has any to offer.
        val library = libraryOf(server, bookId)
        val found = collections(server, library)
        val mayChange = permission.await()
        BookCollections(
            collections = found.map { one ->
                BookCollection(one.toGroup(server, library), CollectionHolds.BOOKS, hasBook = one.books.any { it.id == bookId }, editable = mayChange)
            },
            canCreate = if (mayChange) listOf(CollectionHolds.BOOKS) else emptyList(),
            sharedWithEveryone = true,
        )
    }

    override suspend fun setMember(server: Server, collection: BookGroup, bookId: String, inIt: Boolean) {
        val url = server.resolve("/api/collections/${AudiobookshelfCatalogSource.splitGroupId(collection.id).second}/book")
        if (inIt) api.addToCollection(url, bookId) else api.removeFromCollection("$url/$bookId")
    }

    override suspend fun changeable(server: Server, collection: BookGroup): CollectionHolds? =
        CollectionHolds.BOOKS.takeIf { mayChange(server) }

    override suspend fun newCollectionRule(server: Server) =
        if (mayChange(server)) NewCollectionRule.NEEDS_BOOK else NewCollectionRule.NOT_ALLOWED

    override suspend fun create(server: Server, name: String, holds: CollectionHolds, bookId: String?): CreatedCollection {
        val first = requireNotNull(bookId)
        val library = libraryOf(server, first)
        // Audiobookshelf makes a second one of a name without complaint, which nobody could tell apart here.
        if (collections(server, library).any { it.name.equals(name, ignoreCase = true) }) return CreatedCollection.NameTaken
        val made = api.createCollection(server.resolve("/api/collections"), name, library, first)
        return CreatedCollection.Created(made.toGroup(server, library), hasBook = true)
    }

    override suspend fun rights(server: Server, collections: List<BookGroup>): Map<String, CollectionRights> {
        val may = api.me(server.resolve("/api/me")).permissions
        return collections.associate { it.id to CollectionRights(canRename = may.update, canDelete = may.delete, sharedWithEveryone = true) }
    }

    override suspend fun rename(server: Server, collection: BookGroup, name: String): RenamedCollection {
        val (library, id) = AudiobookshelfCatalogSource.splitGroupId(collection.id)
        // It takes a second one of a name without complaint.
        if (collections(server, library).any { it.id != id && it.name.sameName(name) }) return RenamedCollection.NameTaken
        api.renameCollection(server.resolve("/api/collections/$id"), name)
        return RenamedCollection.Renamed(collection.copy(name = name))
    }

    override suspend fun delete(server: Server, collection: BookGroup) =
        api.deleteCollection(server.resolve("/api/collections/${AudiobookshelfCatalogSource.splitGroupId(collection.id).second}"))

    private fun AbsCollection.toGroup(server: Server, library: String) = collection(
        server, AudiobookshelfCatalogSource.groupId(library, id), name, books.size,
        books.firstOrNull()?.let { AudiobookshelfCatalogSource.coverUrl(server, it.id) },
    )
}

/**
 * Storyteller: an account that may update books puts them in any collection it sees, and one that
 * may create collections makes them.
 */
internal class StorytellerCollections(
    private val api: StorytellerApi,
    /** The book list carries each book's collections, so a kept copy of it goes out of date. */
    private val onChanged: suspend (Server) -> Unit,
) : CollectionEditor {

    override suspend fun forBook(server: Server, bookId: String): BookCollections = coroutineScope {
        val account = async { api.user(server.resolve(StorytellerApi.USER_PATH)) }
        // The collections don't say how many books they hold; the book list does.
        val books = async { api.books(server.resolve(StorytellerApi.BOOKS_PATH)) }
        val collections = api.collections(server.resolve(StorytellerApi.COLLECTIONS_PATH))
        val counts = books.await().flatMap { it.collections }.groupingBy { it.uuid }.eachCount()
        val holding = books.await().firstOrNull { it.uuid == bookId }?.collections.orEmpty().map { it.uuid }.toSet()
        val mayChange = account.await().may("bookUpdate")
        BookCollections(
            collections = collections.map {
                BookCollection(
                    it.toGroup(server, counts[it.uuid] ?: 0), CollectionHolds.BOOKS,
                    hasBook = it.uuid in holding, editable = mayChange,
                )
            },
            // Making one is no use here to an account that can't put the book in it.
            canCreate = if (mayChange && account.await().may("collectionCreate")) listOf(CollectionHolds.BOOKS) else emptyList(),
        )
    }

    override suspend fun setMember(server: Server, collection: BookGroup, bookId: String, inIt: Boolean) {
        val url = server.resolve(StorytellerApi.COLLECTION_BOOKS_PATH)
        if (inIt) api.addToCollection(url, collection.id, bookId) else api.removeFromCollection(url, collection.id, bookId)
        onChanged(server)
    }

    override suspend fun changeable(server: Server, collection: BookGroup): CollectionHolds? =
        CollectionHolds.BOOKS.takeIf { api.user(server.resolve(StorytellerApi.USER_PATH)).may("bookUpdate") }

    override suspend fun newCollectionRule(server: Server) =
        if (api.user(server.resolve(StorytellerApi.USER_PATH)).may("collectionCreate")) NewCollectionRule.ALLOWED else NewCollectionRule.NOT_ALLOWED

    override suspend fun create(server: Server, name: String, holds: CollectionHolds, bookId: String?): CreatedCollection = try {
        val made = api.createCollection(server.resolve(StorytellerApi.COLLECTIONS_PATH), name)
        CreatedCollection.Created(made.toGroup(server, count = 0), hasBook = false)
    } catch (e: ResponseException) {
        if (e.isStatus(409)) CreatedCollection.NameTaken else throw e
    }

    private fun StorytellerCollection.toGroup(server: Server, count: Int) = collection(server, uuid, name, count)

    override suspend fun rights(server: Server, collections: List<BookGroup>): Map<String, CollectionRights> = coroutineScope {
        val account = async { api.user(server.resolve(StorytellerApi.USER_PATH)) }
        val all = api.collections(server.resolve(StorytellerApi.COLLECTIONS_PATH)).associateBy { it.uuid }
        val may = account.await().may("bookUpdate")
        collections.mapNotNull { group ->
            all[group.id]?.let { group.id to CollectionRights(may, may, sharedWithEveryone = it.isPublic) }
        }.toMap()
    }

    override suspend fun rename(server: Server, collection: BookGroup, name: String): RenamedCollection {
        if (api.collections(server.resolve(StorytellerApi.COLLECTIONS_PATH)).any { it.uuid != collection.id && it.name.sameName(name) }) {
            return RenamedCollection.NameTaken
        }
        val url = server.resolve("${StorytellerApi.COLLECTIONS_PATH}/${collection.id}")
        val now = api.collection(url)
        // A private one is shared with exactly the accounts sent (and this one), so they go back as they were.
        val users = if (now.isPublic) {
            null
        } else {
            val me = api.user(server.resolve(StorytellerApi.USER_PATH)).id
            now.users.map { it.id }.filter { it != me }.distinct()
        }
        return try {
            api.renameCollection(url, name, users)
            onChanged(server)
            RenamedCollection.Renamed(collection.copy(name = name))
        } catch (e: ResponseException) {
            if (e.isStatus(409)) RenamedCollection.NameTaken else throw e
        }
    }

    override suspend fun delete(server: Server, collection: BookGroup) {
        api.deleteCollection(server.resolve("${StorytellerApi.COLLECTIONS_PATH}/${collection.id}"))
        onChanged(server)
    }
}
