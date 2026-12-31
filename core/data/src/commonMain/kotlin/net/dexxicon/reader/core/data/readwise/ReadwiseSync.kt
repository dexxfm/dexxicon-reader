package net.dexxicon.reader.core.data.readwise

import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.data.HighlightChange
import net.dexxicon.reader.core.data.sites.SiteBackground
import net.dexxicon.reader.core.data.sites.SiteCaller
import net.dexxicon.reader.core.data.sites.SiteErrors
import net.dexxicon.reader.core.model.Highlight
import net.dexxicon.reader.core.serverapi.readwise.Readwise
import net.dexxicon.reader.core.serverapi.readwise.ReadwiseApi
import net.dexxicon.reader.core.serverapi.readwise.ReadwiseApiException
import net.dexxicon.reader.core.serverapi.readwise.ReadwiseAuthException
import net.dexxicon.reader.core.serverapi.readwise.RwHighlightPatch

/** A book with highlights here: how many, and how many have notes. */
data class HighlightedBook(val serverId: String, val bookId: String, val highlights: Int, val notes: Int)

/** A cover picture, for Readwise's book. */
class ReadwiseCover(val bytes: ByteArray, val mimeType: String)

/** What Readwise needs from the rest of the app. */
interface ReadwiseLibrary {
    suspend fun highlights(serverId: String, bookId: String): List<Highlight>
    suspend fun highlightedBooks(): List<HighlightedBook>

    /** The book's title, author and cover; null when it can't be found now (offline). */
    suspend fun book(serverId: String, bookId: String): ReadwiseBookInfo?
    suspend fun serverExists(serverId: String): Boolean

    /** The cover at [url], or null. */
    suspend fun cover(url: String): ReadwiseCover?
}

/** What Settings › Readwise shows. */
data class ReadwiseStatus(
    val connected: Boolean = false,
    /** The token's last four characters. */
    val tokenHint: String? = null,
    /** When Readwise turned the token down; null while it's good. */
    val rejectedAt: Long? = null,
    val books: Int = 0,
    val highlights: Int = 0,
    val lastSentAt: Long? = null,
    /** When the last send didn't work, if it hasn't worked since. */
    val failedAt: Long? = null,
    /** Books with highlights waiting to go. */
    val waiting: Int = 0,
    val sending: Boolean = false,
)

/** A line for the app's snackbar; [url] opens with its Open action. */
data class ReadwiseNotice(val text: String, val url: String?)

/** What sending one book did. */
data class ReadwiseBookSent(val title: String, val sent: Int, val total: Int, val readwiseId: Long?)

/**
 * issue #796 — sends each book's highlights and notes to Readwise.
 *
 * A book goes when the reader sends it (Export › Readwise, Send all books now, connecting), or by
 * itself with "Keep Readwise up to date" on: highlights made or changed here mark their book as
 * waiting, and it goes when a reader closes (or the app next starts). With "Send edits and
 * deletions" on, an edit or deletion of a highlight Readwise has goes a few seconds later.
 *
 * Sending runs in the background, one book at a time, in Readwise's request limit. Offline (or
 * with Readwise down) the waiting books wait and are tried again later; a 429's `Retry-After` is
 * honoured. If Readwise turns the token down, nothing more goes until a new token is pasted, and
 * the waiting books stay waiting. Nothing comes back from Readwise.
 */
class ReadwiseSync(
    private val api: ReadwiseApi,
    private val store: ReadwiseStore,
    private val library: ReadwiseLibrary,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val caller: SiteCaller = SiteCaller("Readwise", now, perMinute = 200),
    /** Readwise allows 20 list calls a minute. */
    private val listCaller: SiteCaller = SiteCaller("Readwise", now, perMinute = 18),
    private val backoff: List<Long> = ReadwiseRetry.BACKOFF,
    private val editDelayMillis: Long = 3_000,
    /** Off in tests, which drive the queue themselves. */
    startAtOnce: Boolean = true,
    /**
     * issue #822 — a book on Peek ("serverId::bookId"): its highlights wait, and go once it's back
     * on Track. A book sent by hand (Export, Send all books now) still goes.
     */
    private val peeking: suspend (key: String) -> Boolean = { false },
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val runLock = Mutex()
    private val tokenHint = MutableStateFlow<String?>(null)
    private val sending = MutableStateFlow(false)
    private val _notices = MutableSharedFlow<ReadwiseNotice>(extraBufferCapacity = 4)
    private var retryJob: Job? = null
    private var editJob: Job? = null
    private var failures = 0

    /** Lines for the app's snackbar, after a send the reader asked for. */
    val notices: SharedFlow<ReadwiseNotice> = _notices.asSharedFlow()

    val status: StateFlow<ReadwiseStatus> = combine(
        tokenHint,
        store.records(BOOK),
        store.records(PENDING),
        store.records(STATE),
        sending,
    ) { hint, books, pending, state, busy ->
        val records = books.values.mapNotNull { decode(it) }.filter { it.highlights.isNotEmpty() }
        ReadwiseStatus(
            connected = hint != null,
            tokenHint = hint,
            rejectedAt = state[REJECTED_AT]?.toLongOrNull(),
            books = records.size,
            highlights = records.sumOf { it.highlights.size },
            lastSentAt = state[SENT_AT]?.toLongOrNull(),
            failedAt = state[FAILED_AT]?.toLongOrNull(),
            waiting = pending.size,
            sending = busy,
        )
    }.stateIn(scope, SharingStarted.Eagerly, ReadwiseStatus())

    init {
        if (startAtOnce) {
            scope.launch {
                refreshHint()
                run(includeNew = true)
            }
        }
    }

    // ---- token ------------------------------------------------------------------------------

    /** Checks [token] with Readwise and keeps it when it works; waiting books then go. */
    suspend fun saveToken(token: String): Result<Unit> = runCatching {
        val trimmed = token.trim()
        require(trimmed.isNotEmpty()) { "Paste the token first." }
        caller.retryNow()
        listCaller.retryNow()
        caller.call { api.checkToken(trimmed) }
        store.setToken(trimmed)
        store.setRecord(STATE, REJECTED_AT, null)
        store.setRecord(STATE, FAILED_AT, null)
        refreshHint()
        failures = 0
        requestRun(includeNew = true)
    }

    /** Stops sending and forgets what was sent. What's in Readwise stays there. */
    suspend fun removeToken() {
        retryJob?.cancel()
        editJob?.cancel()
        runLock.withLock {
            store.setToken(null)
            store.clear()
        }
        refreshHint()
    }

    private suspend fun refreshHint() {
        tokenHint.value = store.token()?.takeLast(4)
    }

    /** A book by the id its highlights are kept under: each format of a book has its own (issue #932). */
    private fun bookKey(serverId: String, bookId: String) = "$serverId::$bookId"

    // ---- what starts a send -----------------------------------------------------------------

    /**
     * A highlight was made, changed or deleted here. Its book waits for the reader to close;
     * an edit or deletion of one Readwise has goes on its own a few seconds later.
     */
    suspend fun onChange(change: HighlightChange) {
        if (store.token() == null) return
        val key = bookKey(change.serverId, change.bookId)
        val known = record(key) != null
        val level = if (change.kind == HighlightChange.Kind.ADDED || !known) Pending.ALL else Pending.EDITS
        val edits = store.switch(ReadwiseSwitch.EDITS).first()
        // With edits off, Readwise keeps highlights as they were first sent: nothing waits.
        if (level == Pending.EDITS && !edits) return
        mark(key, level)
        if (level == Pending.EDITS) {
            editJob?.cancel()
            editJob = scope.launch {
                delay(editDelayMillis)
                run(includeNew = false)
            }
        }
    }

    /** A reader closed: with "Keep Readwise up to date" on, books with new or changed highlights go. */
    fun readerClosed() = requestRun(includeNew = true)

    /**
     * Export › Readwise: sends this book now, then says so. [othersWaiting] books queued with it
     * (on connecting) are named in the same line.
     */
    fun sendBook(serverId: String, bookId: String, othersWaiting: Int = 0) {
        scope.launch(SiteBackground) {
            sendNow(serverId, bookId).onSuccess { sent ->
                val text = bookLine(sent, othersWaiting)
                _notices.tryEmit(ReadwiseNotice(text, sent.readwiseId?.let(Readwise::bookUrl)))
            }.onFailure { e ->
                if (e !is CancellationException) _notices.tryEmit(ReadwiseNotice(failureLine(e), null))
            }
            run(includeNew = true)
        }
    }

    /** Sends one book now, whatever the switches say. */
    internal suspend fun sendNow(serverId: String, bookId: String): Result<ReadwiseBookSent> {
        val key = bookKey(serverId, bookId)
        mark(key, Pending.NOW)
        return runLock.withLock { sendOne(key, Pending.NOW) }
    }

    /** Connecting: [first] goes now, and with [others], every other book with highlights too. */
    suspend fun startSending(first: Pair<String, String>?, others: Boolean): Int {
        val books = if (others) library.highlightedBooks() else emptyList()
        val firstKey = first?.let { bookKey(it.first, it.second) }
        val rest = books.map { bookKey(it.serverId, it.bookId) }.filter { it != firstKey }
        rest.forEach { mark(it, Pending.NOW) }
        if (first != null) sendBook(first.first, first.second, rest.size) else requestRun(includeNew = true)
        return rest.size
    }

    /** Settings › Send all books now: every book with highlights. */
    suspend fun sendAll() {
        library.highlightedBooks().forEach { mark(bookKey(it.serverId, it.bookId), Pending.NOW) }
        scope.launch(SiteBackground) {
            run(includeNew = true)
            val rejected = store.record(STATE, REJECTED_AT) != null
            val failed = store.record(STATE, FAILED_AT) != null
            val books = store.records(BOOK).first().values.mapNotNull { decode(it) }.filter { it.highlights.isNotEmpty() }
            val line = when {
                rejected -> null
                failed -> "Some books couldn't be sent yet. The app tries again by itself."
                else -> allLine(books.size, books.sumOf { it.highlights.size })
            }
            line?.let { _notices.tryEmit(ReadwiseNotice(it, if (failed) null else Readwise.BOOKS_URL)) }
        }
    }

    /** Every book with highlights, for "Send my other books too". */
    suspend fun highlightedBooks(): List<HighlightedBook> = library.highlightedBooks()

    // ---- the queue ----------------------------------------------------------------------------

    private enum class Pending(val value: String, val rank: Int) {
        /** Only edits and deletions are waiting. */
        EDITS("edits", 1),

        /** New highlights wait for "Keep Readwise up to date". */
        ALL("all", 2),

        /** The reader asked for it: goes whatever the switch says. */
        NOW("now", 3);

        companion object {
            fun of(value: String?): Pending? = entries.firstOrNull { it.value == value }
        }
    }

    private suspend fun mark(key: String, level: Pending) {
        val current = Pending.of(store.record(PENDING, key))
        if (current == null || level.rank > current.rank) store.setRecord(PENDING, key, level.value)
    }

    private fun requestRun(includeNew: Boolean) {
        scope.launch(SiteBackground) { run(includeNew) }
    }

    /**
     * Sends the waiting books. [includeNew] false (after an edit) sends only edits and deletions;
     * new highlights wait for the reader to close.
     */
    internal suspend fun run(includeNew: Boolean) {
        runLock.withLock {
            if (store.token() == null || store.record(STATE, REJECTED_AT) != null) return
            val keepUp = store.switch(ReadwiseSwitch.KEEP_UP).first()
            val edits = store.switch(ReadwiseSwitch.EDITS).first()
            for ((key, value) in store.records(PENDING).first()) {
                val level = Pending.of(value) ?: Pending.ALL
                if (level != Pending.NOW && peeking(key)) continue
                val sendsNew = includeNew && (level == Pending.NOW || (level == Pending.ALL && keepUp))
                if (!sendsNew && !edits) continue
                val result = sendOne(key, if (sendsNew) level else Pending.EDITS)
                val error = result.exceptionOrNull() ?: continue
                if (error is CancellationException) throw error
                if (ReadwiseRetry.stopsAll(error)) break
            }
        }
    }

    /**
     * Sends one book; on success its waiting mark goes (unless new highlights still wait). A
     * failure is noted, and a retry set when one can help.
     */
    private suspend fun sendOne(key: String, level: Pending): Result<ReadwiseBookSent> {
        sending.value = true
        return try {
            val mode = if (level == Pending.EDITS) ReadwiseMode.EDITS else ReadwiseMode.ALL
            val sent = sendBookNow(key, mode)
            val still = Pending.of(store.record(PENDING, key))
            if (mode == ReadwiseMode.ALL || still == Pending.EDITS) store.setRecord(PENDING, key, null)
            store.setRecord(STATE, FAILED_AT, null)
            failures = 0
            Result.success(sent)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Readwise send failed: ${e::class.simpleName}")
            if (e is ReadwiseAuthException) {
                store.setRecord(STATE, REJECTED_AT, now().toString())
            } else {
                store.setRecord(STATE, FAILED_AT, now().toString())
                ReadwiseRetry.after(e, failures, backoff)?.let { wait ->
                    failures++
                    scheduleRetry(wait)
                }
            }
            Result.failure(e)
        } finally {
            sending.value = false
        }
    }

    private fun scheduleRetry(wait: Long) {
        retryJob?.cancel()
        retryJob = scope.launch(SiteBackground) {
            delay(wait)
            caller.retryNow()
            listCaller.retryNow()
            run(includeNew = true)
        }
    }

    // ---- one book -----------------------------------------------------------------------------

    private suspend fun sendBookNow(key: String, mode: ReadwiseMode): ReadwiseBookSent {
        val serverId = key.substringBefore("::")
        val bookId = key.substringAfter("::")
        val token = store.token() ?: throw ReadwiseAuthException("No token")
        val book = record(key)
        if (!library.serverExists(serverId)) {
            // Its server was removed here: Readwise keeps the book, the app forgets it.
            store.setRecord(BOOK, key, null)
            return ReadwiseBookSent(book?.title.orEmpty(), 0, 0, book?.readwiseId)
        }
        val local = library.highlights(serverId, bookId)
        val edits = store.switch(ReadwiseSwitch.EDITS).first()
        val changes = ReadwisePlan.changes(local, book, mode, edits)
        val needsCover = book != null && book.readwiseId != null && !book.coverSent
        if (changes.isEmpty && !needsCover) {
            return ReadwiseBookSent(book?.title.orEmpty(), 0, book?.highlights?.size ?: 0, book?.readwiseId)
        }
        val fresh = if (changes.create.isNotEmpty() || needsCover) library.book(serverId, bookId) else null
        val info = fresh ?: book?.let { ReadwiseBookInfo(it.title, it.author, null) }
            ?: throw ReadwiseBookUnknownException()
        var current: ReadwiseBook = book ?: ReadwiseBook(title = info.title, author = info.author)
        val places = ReadwisePlan.locations(local.filter { ReadwisePlan.text(it).isNotEmpty() })
        var sent = 0

        changes.create.chunked(CHUNK).forEach { chunk ->
            val results = caller.call { api.createHighlights(token, chunk.map { ReadwisePlan.toNew(it, info, places[it.id]) }) }
            val readwiseId = results.firstOrNull { it.id != 0L }?.id ?: current.readwiseId
            val listed = if (readwiseId == null) emptyList() else listCaller.call { api.bookHighlights(token, readwiseId) }
            val ids = ReadwisePlan.pairIds(chunk, listed, results.flatMap { it.modifiedHighlights })
            chunk.forEach { h ->
                val color = ReadwisePlan.color(h.color)
                val id = ids[h.id]
                if (id != null && color != ReadwisePlan.DEFAULT_COLOR) {
                    caller.call { api.updateHighlight(token, id, RwHighlightPatch(color = color)) }
                }
            }
            current = current.copy(
                readwiseId = readwiseId,
                highlights = current.highlights + chunk.associate { it.id to ReadwiseSent(ids[it.id], ReadwisePlan.signature(it, places[it.id])) },
                sentAt = now(),
            )
            save(key, current)
            sent += chunk.size
        }

        changes.update.forEach { (h, id) ->
            val gone = try {
                caller.call { api.updateHighlight(token, id, ReadwisePlan.toPatch(h, places[h.id])) }
                false
            } catch (e: ReadwiseApiException) {
                if (e.status != 404) throw e
                true
            }
            // One deleted in Readwise is made again on the next full send.
            current = current.copy(
                highlights = if (gone) current.highlights - h.id else current.highlights + (h.id to ReadwiseSent(id, ReadwisePlan.signature(h, places[h.id]))),
                sentAt = now(),
            )
            save(key, current)
            if (!gone) sent++
        }

        changes.delete.forEach { (highlightId, id) ->
            caller.call { api.deleteHighlight(token, id) }
            current = current.copy(highlights = current.highlights - highlightId, sentAt = now())
            save(key, current)
        }
        if (changes.forget.isNotEmpty()) {
            current = current.copy(highlights = current.highlights - changes.forget.toSet())
            save(key, current)
        }

        val readwiseId = current.readwiseId
        if (readwiseId != null && !current.coverSent && fresh != null) {
            val done = sendCover(token, readwiseId, fresh.coverUrl)
            if (done) {
                current = current.copy(coverSent = true)
                save(key, current)
            }
        }
        if (sent > 0 || changes.delete.isNotEmpty()) store.setRecord(STATE, SENT_AT, now().toString())
        return ReadwiseBookSent(current.title, sent, current.highlights.size, current.readwiseId)
    }

    /** The cover, best effort: true once tried, unless Readwise couldn't be reached. */
    private suspend fun sendCover(token: String, readwiseId: Long, url: String?): Boolean {
        if (url.isNullOrBlank()) return true
        return try {
            val cover = library.cover(url) ?: return true
            if (cover.bytes.size > MAX_COVER_BYTES) return true
            val dataUri = "data:${cover.mimeType};base64," + Base64.encode(cover.bytes)
            caller.call { api.setBookCover(token, readwiseId, dataUri) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: ReadwiseAuthException) {
            throw e
        } catch (e: Exception) {
            !SiteErrors.isUnreachable(e)
        }
    }

    private suspend fun record(key: String): ReadwiseBook? = store.record(BOOK, key)?.let(::decode)

    private suspend fun save(key: String, book: ReadwiseBook) {
        store.setRecord(BOOK, key, json.encodeToString(ReadwiseBook.serializer(), book))
    }

    private fun decode(raw: String): ReadwiseBook? = runCatching { json.decodeFromString<ReadwiseBook>(raw) }.getOrNull()

    companion object {
        private const val TAG = "ReadwiseSync"
        internal const val BOOK = "book"
        internal const val PENDING = "pending"
        internal const val STATE = "state"
        internal const val REJECTED_AT = "rejected_at"
        internal const val FAILED_AT = "failed_at"
        internal const val SENT_AT = "sent_at"

        /** Highlights per `POST highlights/`. */
        internal const val CHUNK = 100

        /** Covers bigger than this aren't sent. */
        private const val MAX_COVER_BYTES = 4 * 1024 * 1024

        /** "The Salt Road: 12 highlights sent to Readwise. 13 more books are on their way." */
        fun bookLine(sent: ReadwiseBookSent, othersWaiting: Int): String {
            val title = sent.title.ifBlank { "This book" }
            val first = when {
                sent.sent == 1 -> "$title: 1 highlight sent to Readwise."
                sent.sent > 1 -> "$title: ${sent.sent} highlights sent to Readwise."
                sent.total == 0 -> "$title has no highlights to send."
                sent.total == 1 -> "$title: Readwise already has its highlight."
                else -> "$title: Readwise already has all ${sent.total} highlights."
            }
            val rest = when (othersWaiting) {
                0 -> ""
                1 -> " 1 more book is on its way."
                else -> " $othersWaiting more books are on their way."
            }
            return first + rest
        }

        /** "Readwise has all your highlights: 14 books, 162 highlights." */
        fun allLine(books: Int, highlights: Int): String {
            val b = if (books == 1) "1 book" else "$books books"
            val h = if (highlights == 1) "1 highlight" else "$highlights highlights"
            return "Readwise has all your highlights: $b, $h."
        }

        fun failureLine(e: Throwable): String = when (e) {
            is ReadwiseAuthException -> "Readwise turned the token down. Paste a new one in Settings › Readwise."
            is ReadwiseBookUnknownException -> "The book's details couldn't be loaded. Its highlights go to Readwise once they can."
            else -> SiteErrors.describe(e).removeSuffix(".") + ". The highlights wait and go once they can."
        }
    }
}
