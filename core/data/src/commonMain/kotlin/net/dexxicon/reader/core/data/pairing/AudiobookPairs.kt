package net.dexxicon.reader.core.data.pairing

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.datastore.KnownPair
import net.dexxicon.reader.core.datastore.PairMatchBy
import net.dexxicon.reader.core.datastore.PairingSettings
import net.dexxicon.reader.core.datastore.PairingStore
import net.dexxicon.reader.core.model.AggregatedBook
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookSort
import net.dexxicon.reader.core.model.ContentFormat

/** issue #617 — one book or audiobook that could be the other half of a pair. */
data class PairedTitle(
    val serverId: String,
    val serverName: String,
    val bookId: String,
    val title: String,
    val authorLine: String,
    val coverUrl: String?,
    val format: ContentFormat,
    /** Why it was matched; null for one only found by searching (it can still be paired by hand). */
    val match: PairMatch?,
) {
    val key: String get() = pairKeyOf(serverId, bookId)
}

/** What [AudiobookPairs] found for one book: the other half in use, and everything it looked at. */
data class PairLookup(
    /** Paired by hand, else the best automatic match; null when there's none. */
    val paired: PairedTitle?,
    val byHand: Boolean,
    /** Every title found, matched ones first, for picking another by hand. */
    val found: List<PairedTitle>,
) {
    companion object {
        val None = PairLookup(null, byHand = false, found = emptyList())
    }
}

fun pairKeyOf(serverId: String, bookId: String): String = "$serverId::$bookId"

/**
 * issue #617 — finds a book's audiobook (or an audiobook's book) on any of your servers. Matched
 * by ISBN, then title and author ([pairMatch]); pairs made or undone by hand ([PairingStore])
 * come first. Answers are kept for the session, so book details, the player and Library don't
 * search the servers again for the same book.
 */
class AudiobookPairs(
    private val catalog: CatalogRepository,
    private val store: PairingStore,
) {
    private val cache = mutableMapOf<String, PairLookup>()
    private val lock = Mutex()

    /** The audiobook paired with [book] (an EPUB). */
    suspend fun audiobookFor(book: BookDetail): PairLookup =
        lookup(book, ContentFormat.AUDIOBOOK)

    /** The book (an EPUB) paired with [audiobook]. */
    suspend fun bookFor(audiobook: BookDetail): PairLookup =
        lookup(audiobook, ContentFormat.EPUB)

    /** Searches the servers for [query] in [format], for picking the other half by hand. */
    suspend fun search(query: String, format: ContentFormat, of: BookDetail): List<PairedTitle> {
        val settings = store.settings.first()
        val found = searchServers(query, format) ?: return emptyList()
        return ranked(of, found, settings.matchBy, details = emptyMap())
    }

    /** Pairs [book] with [audiobook] by hand; null takes its audiobook away. */
    suspend fun pairByHand(book: PairedTitleKey, audiobook: PairedTitle?) {
        store.pairByHand(book.key, audiobook?.key)
        forget()
    }

    /** Back to whatever automatic pairing finds for [book]. */
    suspend fun forgetByHand(book: PairedTitleKey) {
        store.forgetByHand(book.key)
        forget()
    }

    /** Drops what was found, so the next look asks the servers again. */
    suspend fun forget() = lock.withLock { cache.clear() }

    private suspend fun lookup(of: BookDetail, format: ContentFormat): PairLookup {
        val summary = of.summary
        val wantsAudio = format == ContentFormat.AUDIOBOOK
        if (summary.format != (if (wantsAudio) ContentFormat.EPUB else ContentFormat.AUDIOBOOK)) return PairLookup.None
        val ownKey = pairKeyOf(summary.serverId, summary.id)
        lock.withLock { cache[ownKey] }?.let { return it }
        val settings = store.settings.first()
        val found = searchServers(searchTitleOf(summary.title), format)
        val details = found?.let { isbnDetails(of, it, settings.matchBy) }.orEmpty()
        val ranked = found?.let { ranked(of, it, settings.matchBy, details) }.orEmpty()
        val result = choose(ownKey, wantsAudio, ranked, settings)
        // A search that failed isn't kept: the next look tries again.
        if (found != null) {
            lock.withLock { cache[ownKey] = result }
            keepForSettings(of, ownKey, wantsAudio, result.paired)
        }
        return result
    }

    /** Settings' Paired books: the pair found for [of] (its key [ownKey]), or none any more. */
    private suspend fun keepForSettings(of: BookDetail, ownKey: String, wantsAudio: Boolean, paired: PairedTitle?) {
        when {
            paired == null && wantsAudio -> store.forgetPair(bookKey = ownKey)
            paired == null -> store.forgetPair(audioKey = ownKey)
            wantsAudio -> store.rememberPair(KnownPair(ownKey, paired.key, of.summary.title, paired.title))
            else -> store.rememberPair(KnownPair(paired.key, ownKey, paired.title, of.summary.title))
        }
    }

    /** Unpairs a pair from Settings' list: kept apart by hand, as the pair sheet's Unpair does. */
    suspend fun unpair(pair: KnownPair) {
        store.pairByHand(pair.bookKey, null)
        store.forgetPair(bookKey = pair.bookKey)
        forget()
    }

    /** Pairs by hand first, then (when switched on) the best match; [found] is ranked. */
    private fun choose(ownKey: String, wantsAudio: Boolean, found: List<PairedTitle>, settings: PairingSettings): PairLookup {
        if (wantsAudio) {
            val byHand = settings.byHand[ownKey]
            if (byHand == PairingSettings.UNPAIRED) return PairLookup(null, byHand = true, found = found)
            if (byHand != null) {
                val paired = found.firstOrNull { it.key == byHand } ?: titleFromKey(byHand)
                return PairLookup(paired, byHand = true, found = found)
            }
        } else {
            // An audiobook paired by hand: the book that names it.
            settings.byHand.entries.firstOrNull { it.value == ownKey }?.let { (bookKey, _) ->
                val paired = found.firstOrNull { it.key == bookKey } ?: titleFromKey(bookKey)
                return PairLookup(paired, byHand = true, found = found)
            }
        }
        if (!settings.autoPair) return PairLookup(null, byHand = false, found = found)
        val auto = found.firstOrNull { candidate ->
            candidate.match != null && (wantsAudio || settings.byHand[candidate.key] == null)
        }
        return PairLookup(auto, byHand = false, found = found)
    }

    /** A title known only by its key (paired by hand, not in this search): enough to open it. */
    private fun titleFromKey(key: String): PairedTitle? {
        val serverId = key.substringBefore("::", "").takeIf { it.isNotEmpty() } ?: return null
        val bookId = key.substringAfter("::", "").takeIf { it.isNotEmpty() } ?: return null
        return PairedTitle(serverId, "", bookId, "", "", null, ContentFormat.UNKNOWN, match = null)
    }

    private suspend fun searchServers(query: String, format: ContentFormat): List<AggregatedBook>? {
        if (query.isBlank()) return emptyList()
        return when (val result = catalog.allBooks(query, BookSort.TITLE, page = 0, formats = setOf(format))) {
            is Outcome.Success -> result.value.books.filter { it.opensGroup == null && it.copies.isNotEmpty() }
            is Outcome.Failure -> null
        }
    }

    /**
     * The details (for their ISBN) of the few results whose title is close enough to matter:
     * a summary carries no ISBN. Asked together, and only when [of] has an ISBN to compare.
     */
    private suspend fun isbnDetails(of: BookDetail, found: List<AggregatedBook>, matchBy: PairMatchBy): Map<String, BookDetail> {
        if (isbnsOf(of.isbn).isEmpty()) return emptyMap()
        val ownTitle = mainTitleKey(of.summary.title, of.summary.authorLine)
        val close = found.filter { book ->
            matchBy == PairMatchBy.ISBN_ONLY || mainTitleKey(book.title, book.authorLine) == ownTitle
        }.take(MAX_DETAILS)
        return coroutineScope {
            close.map { book ->
                async {
                    val copy = book.primary
                    (catalog.detail(copy.serverId, copy.bookId) as? Outcome.Success)?.value?.let { pairKeyOf(copy.serverId, copy.bookId) to it }
                }
            }.awaitAll().filterNotNull().toMap()
        }
    }

    private fun ranked(
        of: BookDetail,
        found: List<AggregatedBook>,
        matchBy: PairMatchBy,
        details: Map<String, BookDetail>,
    ): List<PairedTitle> {
        val own = PairIdentity(of.summary.title, of.summary.authors.firstOrNull(), of.isbn)
        return found.map { book ->
            val copy = book.primary
            val key = pairKeyOf(copy.serverId, copy.bookId)
            val identity = PairIdentity(book.title, book.authors.firstOrNull(), details[key]?.isbn)
            PairedTitle(
                serverId = copy.serverId,
                serverName = copy.serverName,
                bookId = copy.bookId,
                title = book.title,
                authorLine = book.authorLine,
                coverUrl = book.coverUrl,
                format = book.format,
                match = pairMatch(own, identity, matchBy),
            )
        }.sortedBy { it.match?.ordinal ?: Int.MAX_VALUE }
    }

    private companion object {
        /** How many close results are opened for their ISBN. */
        const val MAX_DETAILS = 5
    }
}

/** issue #617 — a book as [AudiobookPairs] keys pairs made by hand. */
data class PairedTitleKey(val serverId: String, val bookId: String) {
    val key: String get() = pairKeyOf(serverId, bookId)
}
