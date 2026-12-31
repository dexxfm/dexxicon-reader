package net.dexxicon.reader.core.data.hardcover

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.datastore.HardcoverStore
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverSearchHit

/**
 * Which Hardcover book a server's book is. [bookId] null means none was found: the book
 * shows on Settings › Hardcover › Not found on Hardcover and doesn't sync.
 */
@Serializable
data class HardcoverMatch(
    val bookId: Int? = null,
    val editionId: Int? = null,
    val slug: String? = null,
    /** For turning a percentage into pages or seconds. */
    val pages: Int? = null,
    val audioSeconds: Int? = null,
    val audio: Boolean = false,
    /** The server book, for the Not found list. */
    val title: String = "",
    val author: String? = null,
    val serverName: String? = null,
    val hasIsbn: Boolean = false,
    /** Picked by hand from Find: never searched again. */
    val manual: Boolean = false,
    val checkedAt: Long = 0,
)

/** One row of Not found on Hardcover. */
data class HardcoverUnmatched(val serverId: String, val bookId: String, val match: HardcoverMatch)

/**
 * issue #568 — finds a server book on Hardcover: by ISBN first (exact), then by searching the
 * title and author and accepting only a result with the same title and a shared author
 * surname ([HardcoverRules.bestHit]). Results are kept, so a book costs a search once; a
 * miss is tried again after [retryMissAfterMillis].
 */
class HardcoverMatcher(
    private val api: HardcoverApi,
    private val account: HardcoverAccount,
    private val store: HardcoverStore,
    private val now: () -> Long,
    private val retryMissAfterMillis: Long = 7L * 24 * 60 * 60 * 1000,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val unmatched: Flow<List<HardcoverUnmatched>> = store.matches.map { all ->
        all.mapNotNull { (key, raw) ->
            val match = decode(raw) ?: return@mapNotNull null
            if (match.bookId != null) return@mapNotNull null
            val (serverId, bookId) = splitKey(key) ?: return@mapNotNull null
            HardcoverUnmatched(serverId, bookId, match)
        }.sortedWith(alphabetically { it.match.title })
    }

    suspend fun cached(serverId: String, bookId: String): HardcoverMatch? =
        store.match(key(serverId, bookId))?.let(::decode)

    /** The match for [detail], from the cache or found now. */
    suspend fun matchFor(serverId: String, serverName: String?, detail: BookDetail): HardcoverMatch {
        val bookId = detail.summary.id
        cached(serverId, bookId)?.let { saved ->
            if (saved.bookId != null || saved.manual || now() - saved.checkedAt < retryMissAfterMillis) return saved
        }
        val found = find(detail).copy(
            title = detail.summary.title,
            author = detail.summary.authors.firstOrNull(),
            serverName = serverName,
            hasIsbn = HardcoverRules.isbns(detail.isbn).isNotEmpty(),
            audio = detail.summary.format == ContentFormat.AUDIOBOOK,
            checkedAt = now(),
        )
        store.setMatch(key(serverId, bookId), encode(found))
        return found
    }

    private suspend fun find(detail: BookDetail): HardcoverMatch {
        val isbns = HardcoverRules.isbns(detail.isbn)
        if (isbns.isNotEmpty()) {
            val editions = account.call { api.editionsByIsbn(it, isbns) }
            editions.maxByOrNull { it.book?.usersCount ?: 0 }?.let { edition ->
                return HardcoverMatch(
                    bookId = edition.bookId,
                    editionId = edition.id,
                    slug = edition.book?.slug,
                    pages = edition.pages ?: detail.pageCount,
                    audioSeconds = edition.audioSeconds,
                )
            }
        }
        val title = detail.summary.title
        if (title.isBlank()) return HardcoverMatch()
        val hits = account.call { api.searchBooks(it, HardcoverRules.searchText(title, detail.summary.authors)) }
        val hit = HardcoverRules.bestHit(title, detail.summary.authors, hits) ?: return HardcoverMatch()
        return fromHit(hit).copy(pages = hit.pages ?: detail.pageCount)
    }

    /** Find on the Not found list: what Hardcover has for [text]. */
    suspend fun search(text: String): List<HardcoverSearchHit> = account.call { api.searchBooks(it, text) }

    /** "This one": the user's pick from Find. */
    suspend fun pick(serverId: String, bookId: String, hit: HardcoverSearchHit) {
        val previous = cached(serverId, bookId) ?: HardcoverMatch()
        val picked = fromHit(hit).copy(
            title = previous.title, author = previous.author, serverName = previous.serverName,
            hasIsbn = previous.hasIsbn, audio = previous.audio, manual = true, checkedAt = now(),
        )
        store.setMatch(key(serverId, bookId), encode(picked))
        store.setPushed(key(serverId, bookId), null)
    }

    /**
     * issue #576 — a server book found to be [hardcoverBookId] by searching the server for a
     * Hardcover book (the other way round from [matchFor]). Kept like any other match, so it
     * syncs and shows In your library; a match already kept is left alone.
     */
    suspend fun remember(serverId: String, serverName: String?, book: BookSummary, hardcoverBookId: Int, slug: String?, pages: Int?) {
        val key = key(serverId, book.id)
        if (book.opensGroup != null || cached(serverId, book.id)?.bookId != null) return
        val match = HardcoverMatch(
            bookId = hardcoverBookId, slug = slug, pages = pages,
            title = book.title, author = book.authors.firstOrNull(), serverName = serverName,
            audio = book.format == ContentFormat.AUDIOBOOK, checkedAt = now(),
        )
        store.setMatch(key, encode(match))
    }

    /** Fills in the audiobook length a match lacks (asked once, then kept). */
    suspend fun withAudioLength(serverId: String, bookId: String, match: HardcoverMatch): HardcoverMatch {
        if (!match.audio || match.audioSeconds != null || match.bookId == null) return match
        val seconds = account.call { api.book(it, match.bookId) }?.defaultAudioEdition?.audioSeconds ?: return match
        val updated = match.copy(audioSeconds = seconds)
        store.setMatch(key(serverId, bookId), encode(updated))
        return updated
    }

    /** issue #569 — Hardcover book id → the server book matched to it (serverId to bookId). */
    suspend fun libraryIndex(): Map<Int, Pair<String, String>> = buildMap {
        store.matches.first().forEach { (key, raw) ->
            val bookId = decode(raw)?.bookId ?: return@forEach
            val place = splitKey(key) ?: return@forEach
            if (bookId !in this) put(bookId, place)
        }
    }

    private fun fromHit(hit: HardcoverSearchHit) = HardcoverMatch(bookId = hit.bookId, slug = hit.slug, pages = hit.pages)

    private fun decode(raw: String): HardcoverMatch? = runCatching { json.decodeFromString<HardcoverMatch>(raw) }.getOrNull()

    private fun encode(match: HardcoverMatch): String = json.encodeToString(HardcoverMatch.serializer(), match)

    companion object {
        /** issue #932 — a book's formats are one book to Hardcover. */
        fun key(serverId: String, bookId: String) = "$serverId::${FormatCopy.wholeId(bookId)}"

        fun splitKey(key: String): Pair<String, String>? {
            val at = key.indexOf("::").takeIf { it > 0 } ?: return null
            return key.substring(0, at) to key.substring(at + 2)
        }
    }
}
