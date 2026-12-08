package net.dexxicon.reader.core.data.hardcover

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.sites.SiteItem
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.datastore.HardcoverStore
import net.dexxicon.reader.core.datastore.HardcoverSwitch
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverList
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverOAuth

/** issue #573 — one of your Hardcover lists, as Collections shows it. */
data class HardcoverListSummary(
    val id: Int,
    val name: String,
    val description: String?,
    val count: Int,
    val onServers: Int,
    val privacy: Int,
    val ranked: Boolean,
    /** The collection or smart shelf copied here; null for a list made on Hardcover. */
    val copy: HardcoverCopy? = null,
)

/** issue #573 — a book a copy put on a list, with the list book's own id to take it off again. */
@Serializable
data class HardcoverCopiedBook(val bookId: Int, val listBookId: Int)

/** issue #573 — a server collection or smart shelf copied to Hardcover as one of your lists. */
@Serializable
data class HardcoverCopy(
    val listId: Int,
    val listName: String,
    /** For the list's address on hardcover.app. */
    val slug: String? = null,
    val serverId: String,
    val groupId: String,
    val groupName: String,
    /** The group's [BookGroupKind] name, to read it again. */
    val groupKind: String = BookGroupKind.COLLECTION.name,
    val serverName: String? = null,
    val privacy: Int = HardcoverListRules.PRIVATE,
    val keepInStep: Boolean = true,
    /** The books this copy put on the list, in the collection's order. */
    val books: List<HardcoverCopiedBook> = emptyList(),
    /** Books of the group not found on Hardcover, so not on the list. */
    val notFound: Int = 0,
    val copiedAt: Long = 0,
    val updatedAt: Long = 0,
)

/** What copying a group found, before anything is sent: Hardcover book ids in order, and titles not found. */
data class HardcoverCopyPreview(val found: List<Int>, val notFound: List<String>)

/** issue #573 — the pure part of Hardcover lists: wording, what can be copied, what changed. */
object HardcoverListRules {
    const val PUBLIC = 1
    const val FOLLOWERS = 2
    const val PRIVATE = 3

    /** Who can see a list, as the app says it (Hardcover's privacy setting ids). */
    fun privacyLabel(privacy: Int?): String = when (privacy) {
        FOLLOWERS -> "Followers"
        PRIVATE -> "Private"
        else -> "Public"
    }

    fun books(n: Int) = if (n == 1) "1 book" else "$n books"

    /** A list's line in Collections: "12 books · 7 on your servers · Private", or "copied from BookOrbit". */
    fun rowLine(list: HardcoverListSummary): String = listOfNotNull(
        books(list.count),
        list.copy?.let { "copied from ${it.serverName ?: "your server"}" } ?: "${list.onServers} on your servers",
        list.privacy.takeIf { it != PUBLIC }?.let(::privacyLabel),
    ).joinToString(" · ")

    /** The list screen's line under its name. */
    fun listLine(privacy: Int): String = "Hardcover list · yours · ${privacyLabel(privacy)}"

    /** A copy in Settings › Hardcover › Lists: "From BookOrbit · Private · kept in step · 2 not on Hardcover". */
    fun settingsLine(copy: HardcoverCopy, copiedOn: String?): String = listOfNotNull(
        "From ${copy.serverName ?: "your server"}",
        privacyLabel(copy.privacy),
        if (copy.keepInStep) "kept in step" else copiedOn?.let { "copied once on $it" },
        copy.notFound.takeIf { it > 0 }?.let { "$it not on Hardcover" },
    ).joinToString(" · ")

    /** Under a copied collection's name: "Private · kept in step · updated 2m ago". */
    fun copiedLine(copy: HardcoverCopy, updated: String?): String = listOfNotNull(
        privacyLabel(copy.privacy),
        "kept in step".takeIf { copy.keepInStep },
        updated?.let { "updated $it" },
    ).joinToString(" · ")

    /** "2 books aren't on Hardcover, so they aren't on the list". */
    fun notFoundLine(n: Int): String? = when {
        n <= 0 -> null
        n == 1 -> "1 book isn't on Hardcover, so it isn't on the list"
        else -> "$n books aren't on Hardcover, so they aren't on the list"
    }

    /** The copy sheet's count: "18 of 20 books found on Hardcover. The other 2 are listed after copying, to find by hand." */
    fun previewLine(preview: HardcoverCopyPreview): String {
        val total = preview.found.size + preview.notFound.size
        val head = "${preview.found.size} of ${books(total)} found on Hardcover."
        return when (preview.notFound.size) {
            0 -> head
            1 -> "$head The other one is listed after copying, to find by hand."
            else -> "$head The other ${preview.notFound.size} are listed after copying, to find by hand."
        }
    }

    /**
     * Collections and smart shelves can be copied; a group of series (Kavita's and Komga's
     * collections) can't, nor can libraries or series themselves.
     */
    fun canCopy(kind: BookGroupKind, books: List<BookSummary>): Boolean =
        (kind == BookGroupKind.COLLECTION || kind == BookGroupKind.SMART) && books.none { it.opensGroup != null }

    /**
     * What Keep it in step does: books [now] in the group that aren't on the list yet go on,
     * in the group's order, and books this copy put there ([had]) that have left come off.
     * Books added on Hardcover itself aren't in [had], so they stay.
     */
    fun step(had: List<HardcoverCopiedBook>, now: List<Int>): Pair<List<Int>, List<HardcoverCopiedBook>> {
        val hadIds = had.map { it.bookId }.toSet()
        val nowIds = now.toSet()
        return now.distinct().filter { it !in hadIds } to had.filter { it.bookId !in nowIds }
    }
}

/**
 * issue #573 — Hardcover lists: yours under Library › Collections (read-only), and a server
 * collection or smart shelf copied to Hardcover as a new list, kept in step from then on if
 * asked. Matching is #568's (ISBN, then title and author), so a book not found shows on Not
 * found on Hardcover, and once found there it joins the list at the next Sync now.
 */
class HardcoverLists(
    private val api: HardcoverApi,
    private val account: HardcoverAccount,
    private val matcher: HardcoverMatcher,
    private val store: HardcoverStore,
    private val serverRepository: ServerRepository,
    private val catalogRepository: CatalogRepository,
    private val now: () -> Long,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var cached: Pair<Long, List<HardcoverList>>? = null

    /** Copies made, by "serverId::groupId". */
    val copies: Flow<Map<String, HardcoverCopy>> = store.copies.map { all ->
        all.mapNotNull { (k, v) -> runCatching { json.decodeFromString<HardcoverCopy>(v) }.getOrNull()?.let { k to it } }.toMap()
    }

    /** Signed in, but the sign-in is from before lists were asked for. */
    suspend fun needsAllow(): Boolean = account.isConnected() && !account.listsAllowed()

    /** Whether to show the card asking to allow lists (not after Not now, nor with the switch off). */
    suspend fun askToAllow(): Boolean = needsAllow() && store.switch(HardcoverSwitch.ASK_FOR_LISTS).first() &&
        store.switch(HardcoverSwitch.LISTS_IN_COLLECTIONS).first()

    suspend fun notNow() = store.setSwitch(HardcoverSwitch.ASK_FOR_LISTS, false)

    /** Your lists for Collections; empty when not signed in, not allowed, or switched off. */
    suspend fun summaries(): HardcoverLoad<List<HardcoverListSummary>> {
        if (!account.isConnected() || !account.listsAllowed() || !store.switch(HardcoverSwitch.LISTS_IN_COLLECTIONS).first()) {
            return HardcoverLoad.Ready(emptyList())
        }
        return attempt {
            val mine = matcher.libraryIndex()
            val byList = copies.first().values.associateBy { it.listId }
            lists().map { l ->
                HardcoverListSummary(
                    id = l.id, name = l.name, description = l.description?.takeIf { it.isNotBlank() },
                    count = l.booksCount, onServers = l.books.count { it.bookId in mine },
                    privacy = l.privacy ?: HardcoverListRules.PUBLIC, ranked = l.ranked, copy = byList[l.id],
                )
            }
        }
    }

    /** One list's books in its order, with its description; books on your servers open there. */
    suspend fun items(listId: Int): HardcoverLoad<Pair<String?, List<SiteItem>>> = attempt {
        val list = lists().firstOrNull { it.id == listId } ?: lists(fresh = true).first { it.id == listId }
        val index = matcher.libraryIndex()
        val names = serverRepository.servers.first().associate { it.id to it.displayName }
        list.description?.takeIf { it.isNotBlank() } to list.books.map { lb ->
            val book = lb.book
            val place = index[lb.bookId]?.takeIf { it.first in names }
            SiteItem(
                id = lb.bookId,
                title = book?.title.orEmpty(),
                coverUrl = book?.image?.url,
                library = place?.let { (serverId, bookId) -> SocialLibraryLink(serverId, names[serverId], bookId = bookId) },
                webUrl = book?.slug?.let { "${HardcoverOAuth.WEB_URL}/books/$it" } ?: HardcoverOAuth.WEB_URL,
            )
        }
    }

    /** What copying [books] (a group's, in its order) would put on a list. */
    suspend fun previewCopy(serverId: String, books: List<BookSummary>): HardcoverLoad<HardcoverCopyPreview> = attempt {
        val serverName = serverRepository.get(serverId)?.displayName
        val found = mutableListOf<Int>()
        val notFound = mutableListOf<String>()
        books.filter { it.opensGroup == null }.forEach { book ->
            val id = bookIdFor(serverId, serverName, book)
            if (id != null) found += id else notFound += book.title
        }
        HardcoverCopyPreview(found.distinct(), notFound)
    }

    /**
     * Makes list [listName] on your profile, ranked in the group's order, with every found
     * book on it, and remembers it so Keep it in step and Settings can find it.
     */
    suspend fun copy(
        serverId: String,
        groupId: String,
        groupName: String,
        groupKind: String,
        listName: String,
        privacy: Int,
        keepInStep: Boolean,
        preview: HardcoverCopyPreview,
    ): Result<HardcoverCopy> = runCatching {
        val name = listName.trim().ifEmpty { groupName }
        val (listId, slug) = account.call { api.insertList(it, name, null, privacy, ranked = true) }
        val put = preview.found.mapIndexed { i, bookId ->
            HardcoverCopiedBook(bookId, account.call { api.insertListBook(it, listId, bookId, i + 1) })
        }
        val record = HardcoverCopy(
            listId = listId, listName = name, slug = slug, serverId = serverId, groupId = groupId, groupName = groupName,
            groupKind = groupKind, serverName = serverRepository.get(serverId)?.displayName, privacy = privacy,
            keepInStep = keepInStep, books = put, notFound = preview.notFound.size, copiedAt = now(), updatedAt = now(),
        )
        save(record)
        cached = null
        record
    }

    /** Keeps [copy]'s list in step with the books its group holds now ([books], in order). */
    suspend fun keepInStep(copy: HardcoverCopy, books: List<BookSummary>) {
        if (!copy.keepInStep) return
        val preview = previewCopy(copy.serverId, books).let { it as? HardcoverLoad.Ready }?.value ?: return
        val (added, gone) = HardcoverListRules.step(copy.books, preview.found)
        gone.forEach { b -> account.call { api.deleteListBook(it, b.listBookId) } }
        var position = copy.books.size - gone.size
        val put = added.map { bookId -> HardcoverCopiedBook(bookId, account.call { api.insertListBook(it, copy.listId, bookId, ++position) }) }
        val kept = copy.books.filter { b -> gone.none { it.bookId == b.bookId } } + put
        save(copy.copy(books = kept, notFound = preview.notFound.size, updatedAt = now()))
        if (added.isNotEmpty() || gone.isNotEmpty()) cached = null
    }

    /**
     * Sync now's last step: each group copied with Keep it in step is read again ([books]; null
     * when its server can't be read) and the list follows. One that fails waits for the next.
     */
    suspend fun keepCopiesInStep(books: suspend (serverId: String, groupId: String, groupName: String, groupKind: String) -> List<BookSummary>?) {
        if (!account.isConnected() || !account.listsAllowed()) return
        copies.first().values.filter { it.keepInStep }.forEach { copy ->
            try {
                val held = books(copy.serverId, copy.groupId, copy.groupName, copy.groupKind) ?: return@forEach
                keepInStep(copy, held)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /** Stops keeping a copy in step and forgets it; the list stays on Hardcover. */
    suspend fun stopCopy(serverId: String, groupId: String) = store.setCopy(key(serverId, groupId), null)

    fun retryNow() = account.retryNow()

    /** A copied list on hardcover.app: the list itself when its address is known, else your lists. */
    fun webUrl(copy: HardcoverCopy): String {
        val profile = account.profile.value?.username?.let(HardcoverOAuth::profileUrl) ?: return HardcoverOAuth.WEB_URL
        return copy.slug?.let { "$profile/lists/$it" } ?: "$profile/lists"
    }

    private suspend fun save(copy: HardcoverCopy) =
        store.setCopy(key(copy.serverId, copy.groupId), json.encodeToString(HardcoverCopy.serializer(), copy))

    /** The Hardcover book a server book is: a saved match, else found now from its full details. */
    private suspend fun bookIdFor(serverId: String, serverName: String?, book: BookSummary): Int? {
        matcher.cached(serverId, book.id)?.let { saved -> if (saved.bookId != null || saved.manual) return saved.bookId }
        // The full details carry the ISBN, which a summary doesn't.
        val detail = when (val d = catalogRepository.detail(serverId, book.id)) {
            is Outcome.Success -> d.value
            is Outcome.Failure -> BookDetail(summary = book)
        }
        return matcher.matchFor(serverId, serverName, detail).bookId
    }

    private suspend fun lists(fresh: Boolean = false): List<HardcoverList> {
        cached?.let { (at, lists) -> if (!fresh && now() - at < KEEP_MILLIS) return lists }
        return account.call { api.myLists(it) }.also { cached = now() to it }
    }

    private suspend fun <T> attempt(block: suspend () -> T): HardcoverLoad<T> = try {
        HardcoverLoad.Ready(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        HardcoverLoad.Failed(HardcoverErrors.describe(e))
    }

    companion object {
        fun key(serverId: String, groupId: String) = "$serverId::$groupId"
        private const val KEEP_MILLIS = 5 * 60 * 1000L
    }
}
