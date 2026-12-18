package net.dexxicon.reader.core.data.stats

import io.ktor.http.URLBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlin.math.roundToLong
import net.dexxicon.reader.core.data.bookOrbitCawpile
import net.dexxicon.reader.core.data.bookOrbitCawpileSave
import net.dexxicon.reader.core.model.CawpileKind
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.CawpileKindSummary
import net.dexxicon.reader.core.model.stats.CawpileStats
import net.dexxicon.reader.core.model.stats.HistoryGoal
import net.dexxicon.reader.core.model.stats.HistoryMark
import net.dexxicon.reader.core.model.stats.HistoryMarks
import net.dexxicon.reader.core.model.stats.HistoryMonth
import net.dexxicon.reader.core.model.stats.HistoryPage
import net.dexxicon.reader.core.model.stats.HistoryPeriod
import net.dexxicon.reader.core.model.stats.HistoryRead
import net.dexxicon.reader.core.model.stats.HistoryRecord
import net.dexxicon.reader.core.model.stats.HistoryRecordKind
import net.dexxicon.reader.core.model.stats.HistorySummary
import net.dexxicon.reader.core.model.stats.ReadOutcome
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.serverapi.stats.BookOrbitHistoryItem
import net.dexxicon.reader.core.serverapi.stats.BookOrbitHistoryMarks
import net.dexxicon.reader.core.serverapi.stats.BookOrbitHistoryPage
import net.dexxicon.reader.core.serverapi.stats.BookOrbitHistoryRecord
import net.dexxicon.reader.core.serverapi.stats.BookOrbitHistorySummary
import net.dexxicon.reader.core.serverapi.stats.BookOrbitReadRating
import net.dexxicon.reader.core.serverapi.stats.BookOrbitReadingHistoryApi
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM

/** issue #798 — what a reading-history request brought back. */
sealed interface HistoryLoad<out T> {
    /** [offline]: the server couldn't be reached and this is the copy kept from last time. */
    data class Ready<T>(val value: T, val offline: Boolean = false) : HistoryLoad<T>

    data class Failed(val message: String) : HistoryLoad<Nothing>
}

/** issue #798 — the reads list's filters: Show (which outcomes), search and Order. */
data class ReadsQuery(
    val period: HistoryPeriod,
    val outcomes: Set<ReadOutcome> = ReadOutcome.entries.toSet(),
    val search: String = "",
    val newestFirst: Boolean = true,
)

/**
 * issues #798, #799 — the Reading history and CAWPILE cards on Stats › Me, from every BookOrbit
 * server with reading history, added up.
 */
data class HistoryOverview(
    val servers: List<Server>,
    val year: Int,
    val books: Int,
    val rereads: Int,
    val seconds: Long,
    /** This year's reading goal, when exactly one server has one. */
    val goal: HistoryGoal?,
    /** The latest finished reads, newest first. */
    val latest: List<HistoryRead>,
    /** Any read at all, in any year. */
    val anyReads: Boolean,
    /** The CAWPILE card, from the servers where CAWPILE is on; empty when nothing is scored. */
    val cawpile: Map<CawpileKind, CawpileKindSummary>,
    /** Every scored read on those servers, newest first. */
    val scored: List<HistoryRead>,
    /** Some of it is the copy kept from last time. */
    val offline: Boolean,
)

/**
 * issues #798, #799 — BookOrbit's reading history: which servers have it, its summaries and
 * reads, and changing a read's rating or removing it.
 *
 * Every answer is kept on disk ([directory]) so that, offline, the last loaded copy shows. The
 * reads seen are also kept in memory ([reads]) for a read's page and the lists to share, so a
 * change made on a read's page shows everywhere at once.
 */
class ReadingHistoryRepository(
    private val api: BookOrbitReadingHistoryApi,
    private val servers: Flow<List<Server>>,
    private val io: CoroutineDispatcher,
    /** issue #799 — whether CAWPILE is on for the reader on that server (#783's switch). */
    private val cawpileOn: suspend (Server) -> Boolean = { false },
    directory: String? = null,
    private val fs: FileSystem = FileSystem.SYSTEM,
) {
    private val root: Path? = directory?.toPath()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
    private val lock = Mutex()
    private val supported = mutableMapOf<String, Boolean>()

    private val _reads = MutableStateFlow<Map<String, HistoryRead>>(emptyMap())

    /** Every read seen this run, by [HistoryRead.key], as last changed here. */
    val reads: StateFlow<Map<String, HistoryRead>> = _reads.asStateFlow()

    private val _version = MutableStateFlow(0)

    /** Goes up after every change made here, so summaries and lists load again. */
    val version: StateFlow<Int> = _version.asStateFlow()

    private val _scored = MutableStateFlow<List<HistoryRead>>(emptyList())

    /** issue #799 — the scored reads behind the CAWPILE card, newest first. */
    val scored: StateFlow<List<HistoryRead>> = _scored.asStateFlow()

    /** The BookOrbit servers with reading history, in the user's order. */
    suspend fun historyServers(refresh: Boolean = false): List<Server> = withContext(io) {
        val all = servers.first()
        sweep(all.map { it.id }.toSet())
        coroutineScope {
            all.filter { it.type == ServerType.BOOKORBIT && it.enabled }
                .map { server -> async { server.takeIf { hasHistory(it, refresh) } } }
                .awaitAll()
                .filterNotNull()
        }
    }

    /** One server, by id, when it has reading history. */
    suspend fun historyServer(serverId: String): Server? = historyServers().firstOrNull { it.id == serverId }

    /** Asks `app-info` once per run; offline, a server with a kept copy counts. */
    private suspend fun hasHistory(server: Server, refresh: Boolean): Boolean {
        if (!refresh) lock.withLock { supported[server.id] }?.let { return it }
        val answer = try {
            val info = api.appInfo(server.resolve("/api/v1/app-info"))
            when {
                info.isSuccessful -> FEATURE in info.body()?.features.orEmpty()
                // Older than app-info: no reading history.
                info.code() == 404 -> false
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (answer == null) return lock.withLock { supported[server.id] } ?: hasKeptCopy(server.id)
        lock.withLock { supported[server.id] = answer }
        return answer
    }

    /** The summary of [period] on [server]. */
    suspend fun summary(server: Server, period: HistoryPeriod): HistoryLoad<HistorySummary> = withContext(io) {
        val url = urlOf(server, "/api/v1/reading-history/summary", periodParams(period))
        fetch(server, url, BookOrbitHistorySummary.serializer()) { api.summary(it) }.map { bookOrbitSummary(server, period, it) }
    }

    /** A page of reads; [HistoryPage.months] comes with the first one ([offset] 0). */
    suspend fun page(server: Server, query: ReadsQuery, offset: Int, limit: Int = PAGE_SIZE): HistoryLoad<HistoryPage> = withContext(io) {
        val url = urlOf(server, "/api/v1/reading-history", readsParams(query) + listOf("offset" to "$offset", "limit" to "${limit.coerceIn(1, PAGE_MAX)}"))
        fetch(server, url, BookOrbitHistoryPage.serializer()) { api.page(it) }.map { page ->
            HistoryPage(
                items = page.items.map { bookOrbitRead(server, it) }.also(::remember),
                offset = page.offset,
                total = page.total,
                months = page.months?.map { HistoryMonth(it.month, it.reads, it.completed, it.rereads, it.pages, it.seconds) },
            )
        }
    }

    /** issue #798 — the other completed reads of the same book, for "Your 1st read" on a read's page. */
    suspend fun readsOfBook(server: Server, bookId: String): List<HistoryRead> = withContext(io) {
        val url = urlOf(server, "/api/v1/reading-history", listOf("bookId" to bookId, "sort" to "oldest", "limit" to "50"))
        val page = fetch(server, url, BookOrbitHistoryPage.serializer()) { api.page(it) }
        (page as? HistoryLoad.Ready)?.value?.items.orEmpty().map { bookOrbitRead(server, it) }.also(::remember)
    }

    /** The first highlights and journal entries made during a read. */
    suspend fun marks(server: Server, readId: Long): HistoryLoad<HistoryMarks> = withContext(io) {
        fetch(server, server.resolve("/api/v1/reading-history/$readId/marks"), BookOrbitHistoryMarks.serializer()) { api.marks(it) }.map { m ->
            HistoryMarks(
                highlights = m.highlights.filter { it.text.isNotBlank() }.map { HistoryMark(it.text.trim(), it.note, it.color) },
                highlightCount = m.highlightCount,
                journal = m.journal.map { it.body.trim() }.filter { it.isNotEmpty() },
                journalCount = m.journalCount,
            )
        }
    }

    /** issue #798 — the Me tab's two cards, from every server with reading history. */
    suspend fun overview(year: Int, refresh: Boolean = false): HistoryOverview? = withContext(io) {
        val list = historyServers(refresh)
        if (list.isEmpty()) return@withContext null
        coroutineScope {
            val parts = list.map { server ->
                async {
                    val summary = async { summary(server, HistoryPeriod(year)) }
                    val latest = async { page(server, ReadsQuery(HistoryPeriod.ALL_TIME, setOf(ReadOutcome.COMPLETED)), 0, LATEST) }
                    val scored = async { if (cawpileOn(server)) scoredReads(server) else HistoryLoad.Ready(emptyList()) }
                    Triple(summary.await(), latest.await(), scored.await())
                }
            }.awaitAll()
            val summaries = parts.mapNotNull { (it.first as? HistoryLoad.Ready)?.value }
            val latest = parts.flatMap { (it.second as? HistoryLoad.Ready)?.value?.items.orEmpty() }
                .sortedWith(NEWEST).take(LATEST)
            val scored = parts.flatMap { (it.third as? HistoryLoad.Ready)?.value.orEmpty() }.sortedWith(NEWEST)
            _scored.value = scored
            HistoryOverview(
                servers = list,
                year = year,
                books = summaries.sumOf { it.books },
                rereads = summaries.sumOf { it.rereads },
                seconds = summaries.sumOf { it.seconds },
                goal = summaries.mapNotNull { it.goal }.singleOrNull(),
                latest = latest,
                anyReads = latest.isNotEmpty() || summaries.any { it.years.isNotEmpty() || it.allReads > 0 },
                cawpile = CawpileStats.summarize(scored),
                scored = scored,
                offline = parts.any { p -> listOf(p.first, p.second, p.third).any { (it as? HistoryLoad.Ready)?.offline == true } },
            )
        }
    }

    /** Every read of [server] that has CAWPILE scores, a page of [PAGE_MAX] at a time. */
    private suspend fun scoredReads(server: Server): HistoryLoad<List<HistoryRead>> {
        val all = mutableListOf<HistoryRead>()
        var offset = 0
        var offline = false
        while (true) {
            when (val load = page(server, ReadsQuery(HistoryPeriod.ALL_TIME), offset, PAGE_MAX)) {
                is HistoryLoad.Failed -> return if (all.isEmpty()) load else HistoryLoad.Ready(all, offline)
                is HistoryLoad.Ready -> {
                    offline = offline || load.offline
                    all += load.value.items
                    offset += load.value.items.size
                    if (load.value.items.isEmpty() || offset >= load.value.total || offset >= SCORED_MAX) {
                        return HistoryLoad.Ready(all.filter { it.cawpile != null }, offline)
                    }
                }
            }
        }
    }

    /** Sets a read's stars (1–5); BookOrbit moves the book's stars too when it's the latest read. */
    suspend fun setRating(read: HistoryRead, stars: Int): Result<RatingChange> = change(read) { server ->
        api.setRating(server.resolve("/api/v1/reading-history/${read.id}/rating"), stars.coerceIn(1, 5).toDouble())
    }

    /** Saves a read's CAWPILE scores (all seven, C to E); BookOrbit sets its stars from them. */
    suspend fun saveCawpile(read: HistoryRead, kind: CawpileKind, scores: List<Int>): Result<RatingChange> = change(read) { server ->
        api.saveCawpile(server.resolve("/api/v1/reading-history/${read.id}/cawpile"), bookOrbitCawpileSave(kind, scores))
    }

    /** Removes a read's CAWPILE scores; its stars stay. */
    suspend fun removeCawpile(read: HistoryRead): Result<RatingChange> = change(read) { server ->
        api.removeCawpile(server.resolve("/api/v1/reading-history/${read.id}/cawpile"))
    }

    /** What a rating change left: the read now, and whether the book's own stars moved with it. */
    data class RatingChange(val read: HistoryRead, val bookRatingChanged: Boolean)

    private suspend fun change(
        read: HistoryRead,
        call: suspend (Server) -> ApiResponse<BookOrbitReadRating>,
    ): Result<RatingChange> = withContext(io) {
        runCatching {
            val server = requireNotNull(servers.first().firstOrNull { it.id == read.serverId }) { "No server ${read.serverId}" }
            val response = call(server)
            if (!response.isSuccessful) throw IllegalStateException("Couldn't save the rating (HTTP ${response.code()})")
            val body = response.body()
            val now = if (body == null) {
                read
            } else {
                read.copy(rating = body.ratingExact ?: body.rating, cawpile = bookOrbitCawpile(body.cawpile))
            }
            update(now)
            RatingChange(now, body?.bookRatingChanged == true)
        }
    }

    /**
     * Removes a read from BookOrbit for good. A read of a book still on the server goes through
     * the book's reading attempts; a deleted book's read through reading history.
     */
    suspend fun remove(read: HistoryRead): Result<Unit> = withContext(io) {
        runCatching {
            val server = requireNotNull(servers.first().firstOrNull { it.id == read.serverId }) { "No server ${read.serverId}" }
            val url = read.bookId?.let { server.resolve("/api/v1/books/$it/reading-attempts/${read.id}") }
                ?: server.resolve("/api/v1/reading-history/${read.id}")
            val response = api.delete(url)
            if (!response.isSuccessful && response.code() != 404) {
                throw IllegalStateException("Couldn't remove the read (HTTP ${response.code()})")
            }
            _reads.update { it - read.key }
            _scored.update { list -> list.filterNot { it.key == read.key } }
            _version.update { it + 1 }
        }
    }

    private fun remember(items: List<HistoryRead>) {
        if (items.isEmpty()) return
        _reads.update { known -> known + items.associateBy { it.key } }
    }

    private fun update(read: HistoryRead) {
        _reads.update { it + (read.key to read) }
        _scored.update { list ->
            val others = list.filterNot { it.key == read.key }
            (if (read.cawpile != null) others + read else others).sortedWith(NEWEST)
        }
        _version.update { it + 1 }
    }

    // ---- Requests and the kept copies ----------------------------------------------------------

    private suspend fun <T> fetch(
        server: Server,
        url: String,
        serializer: KSerializer<T>,
        call: suspend (String) -> ApiResponse<T>,
    ): HistoryLoad<T> {
        val response = try {
            call(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return keptCopy(server, url, serializer)?.let { HistoryLoad.Ready(it, offline = true) }
                ?: HistoryLoad.Failed("Couldn't reach ${server.displayName}. Check the connection and try again.")
        }
        val body = response.body()
        if (!response.isSuccessful || body == null) {
            return HistoryLoad.Failed(
                when (response.code()) {
                    401 -> "Your session on ${server.displayName} has ended. Sign in again in Settings › Servers."
                    404 -> "${server.displayName} has no reading history."
                    else -> "${server.displayName} couldn't load your reading history (HTTP ${response.code()})."
                },
            )
        }
        keep(server, url, serializer, body)
        return HistoryLoad.Ready(body)
    }

    private fun fileFor(server: Server, url: String): Path? {
        val dir = root ?: return null
        val path = url.removePrefix(server.normalizedBaseUrl)
        return dir / safeName(server.id) / "${fnv(path)}.json"
    }

    private fun <T> keep(server: Server, url: String, serializer: KSerializer<T>, value: T) {
        val file = fileFor(server, url) ?: return
        runCatching {
            file.parent?.let { fs.createDirectories(it) }
            fs.write(file) { writeUtf8(json.encodeToString(serializer, value)) }
        }
    }

    private fun <T> keptCopy(server: Server, url: String, serializer: KSerializer<T>): T? {
        val file = fileFor(server, url) ?: return null
        return runCatching { json.decodeFromString(serializer, fs.read(file) { readUtf8() }) }.getOrNull()
    }

    private fun hasKeptCopy(serverId: String): Boolean {
        val dir = root?.div(safeName(serverId)) ?: return false
        return runCatching { fs.list(dir).isNotEmpty() }.getOrDefault(false)
    }

    /** A removed server's kept copies go with it. */
    private fun sweep(serverIds: Set<String>) {
        val dir = root ?: return
        val keep = serverIds.map(::safeName).toSet()
        runCatching {
            if (!fs.exists(dir)) return
            fs.list(dir).filter { it.name !in keep }.forEach { fs.deleteRecursively(it) }
        }
    }

    companion object {
        const val FEATURE = "reading-history"

        /** A page of the reads list. */
        const val PAGE_SIZE = 50

        /** The most BookOrbit sends in one page. */
        const val PAGE_MAX = 200

        /** The Me card's latest reads. */
        const val LATEST = 3

        /** How many reads the CAWPILE card looks through on one server, at most. */
        const val SCORED_MAX = 5000

        private val NEWEST = compareByDescending<HistoryRead> { it.endedOn ?: "" }.thenByDescending { it.id }

        private fun safeName(id: String): String = id.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("")

        /** A short, stable name for a request's kept copy. */
        private fun fnv(text: String): String {
            var hash = 0xcbf29ce484222325uL
            text.encodeToByteArray().forEach { byte ->
                hash = hash xor byte.toUByte().toULong()
                hash *= 0x100000001b3uL
            }
            return hash.toString(16)
        }

        private fun urlOf(server: Server, path: String, params: List<Pair<String, String>>): String =
            URLBuilder(server.resolve(path)).apply { params.forEach { (k, v) -> parameters.append(k, v) } }.buildString()

        private fun periodParams(period: HistoryPeriod): List<Pair<String, String>> = listOfNotNull(
            period.year?.let { "year" to "$it" },
            period.quarter?.let { "quarter" to "$it" },
        )

        internal fun readsParams(query: ReadsQuery): List<Pair<String, String>> = periodParams(query.period) + listOfNotNull(
            "outcomes" to ReadOutcome.entries.filter { it in query.outcomes }.ifEmpty { ReadOutcome.entries }.joinToString(",") { it.apiName },
            query.search.trim().takeIf { it.isNotEmpty() }?.let { "search" to it.take(200) },
            "sort" to if (query.newestFirst) "newest" else "oldest",
        )
    }
}

private inline fun <T, R> HistoryLoad<T>.map(transform: (T) -> R): HistoryLoad<R> = when (this) {
    is HistoryLoad.Ready -> HistoryLoad.Ready(transform(value), offline)
    is HistoryLoad.Failed -> this
}

/** issue #798 — one BookOrbit reading-history row as the app keeps it. */
fun bookOrbitRead(server: Server, dto: BookOrbitHistoryItem): HistoryRead {
    val bookId = dto.bookId?.toString()
    return HistoryRead(
        serverId = server.id,
        id = dto.id,
        bookId = bookId,
        title = dto.title?.takeIf { it.isNotBlank() } ?: "Untitled",
        authors = dto.authors,
        coverUrl = bookId?.let { server.resolve("/api/v1/books/$it/cover") },
        pageCount = dto.pageCount,
        startedOn = dto.startedOn,
        endedOn = dto.endedOn,
        outcome = ReadOutcome.of(dto.outcome),
        readNumber = dto.readNumber,
        completedReads = dto.completedReads,
        progressPercent = dto.progressPercent,
        sessions = dto.sessions,
        seconds = dto.seconds,
        sources = dto.sources,
        rating = dto.ratingExact ?: dto.rating,
        cawpile = bookOrbitCawpile(dto.cawpile),
        highlightCount = dto.highlightCount,
        journalCount = dto.journalCount,
    )
}

/** issue #798 — BookOrbit's summary of [period] as the app keeps it. */
fun bookOrbitSummary(server: Server, period: HistoryPeriod, dto: BookOrbitHistorySummary): HistorySummary {
    fun record(r: BookOrbitHistoryRecord?): HistoryRecord? = r?.let {
        val bookId = it.item.bookId?.toString()
        HistoryRecord(
            readId = it.item.id,
            bookId = bookId,
            title = it.item.title?.takeIf { t -> t.isNotBlank() } ?: "Untitled",
            coverUrl = bookId?.let { id -> server.resolve("/api/v1/books/$id/cover") },
            value = it.value.roundToLong(),
        )
    }
    val months = IntArray(12)
    dto.months.filter { it.month in 1..12 }.forEach { months[it.month - 1] = it.reads }
    return HistorySummary(
        period = period,
        years = dto.years.filter { it.year > 0 }.sortedByDescending { it.year }.map { it.year to it.reads },
        reads = dto.reads,
        books = dto.books,
        rereads = dto.rereads,
        pages = dto.pages,
        seconds = dto.seconds,
        daysRead = dto.daysRead,
        averageRating = dto.averageRating,
        ratedReads = dto.ratedReads,
        notCounted = dto.notCounted,
        outcomes = ReadOutcome.entries.associateWith { dto.outcomes[it.apiName] ?: 0 },
        monthReads = if (dto.months.isEmpty()) emptyList() else months.toList(),
        records = listOfNotNull(
            record(dto.records.longestBook)?.let { HistoryRecordKind.LONGEST_BOOK to it },
            record(dto.records.longestRead)?.let { HistoryRecordKind.LONGEST_READ to it },
            record(dto.records.fastest)?.let { HistoryRecordKind.FASTEST to it },
            record(dto.records.mostReread)?.takeIf { it.value > 1 }?.let { HistoryRecordKind.MOST_REREAD to it },
        ).toMap(),
        sources = dto.sources.filter { it.reads > 0 }.sortedByDescending { it.reads }.map { it.source to it.reads },
        goal = dto.goal?.takeIf { it.target > 0 }?.let { HistoryGoal(it.target, it.reached) },
    )
}
