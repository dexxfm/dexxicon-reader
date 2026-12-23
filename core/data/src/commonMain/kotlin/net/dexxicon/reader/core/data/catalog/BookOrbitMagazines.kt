package net.dexxicon.reader.core.data.catalog

import io.ktor.client.plugins.ResponseException
import io.ktor.http.URLBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.dexxicon.reader.core.common.alphabeticalOrder
import net.dexxicon.reader.core.model.IssueDatePrecision
import net.dexxicon.reader.core.model.IssueDay
import net.dexxicon.reader.core.model.IssueEntry
import net.dexxicon.reader.core.model.Magazine
import net.dexxicon.reader.core.model.MagazineIssue
import net.dexxicon.reader.core.model.MagazineYear
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBook
import net.dexxicon.reader.core.serverapi.browse.BookOrbitIssue
import net.dexxicon.reader.core.serverapi.browse.BookOrbitMagazine
import net.dexxicon.reader.core.serverapi.browse.BookOrbitMagazineApi
import net.dexxicon.reader.core.serverapi.browse.decimalText

/** issue #784 — BookOrbit's `BookIssue` as the app keeps it, in the magazine [magazineId] / [magazineName]. */
fun bookOrbitIssue(dto: BookOrbitIssue, magazineId: String?, magazineName: String?): MagazineIssue = MagazineIssue(
    magazineId = magazineId,
    magazineName = magazineName,
    date = IssueDay.parse(dto.date),
    precision = IssueDatePrecision.of(dto.precision),
    endDate = IssueDay.parse(dto.endDate),
    number = dto.number.decimalText(),
    numberEnd = dto.numberEnd.decimalText(),
    volume = dto.volume.decimalText(),
    label = dto.label?.trim()?.takeIf { it.isNotEmpty() },
    special = dto.special,
)

/**
 * issue #784 — the issue [this] book is, or null when it isn't one. The magazine is the series
 * the server marks as a periodical; a book of an older server carries no issue at all.
 */
fun BookOrbitBook.magazineIssue(): MagazineIssue? {
    val dto = issue ?: return null
    val magazine = seriesMemberships.firstOrNull { it.kind.equals(PERIODICAL, ignoreCase = true) }
    return bookOrbitIssue(
        dto,
        magazineId = (magazine?.seriesId ?: seriesId)?.toString(),
        magazineName = magazine?.seriesName ?: seriesName,
    )
}

/** BookOrbit's `readingProgress`: a percent on 3.x servers, a fraction on some older ones. */
internal fun bookOrbitProgress(value: Double?): Float? {
    val v = value ?: return null
    if (v <= 0.0) return null
    return (if (v > 1.0) v / 100.0 else v).toFloat().coerceIn(0f, 1f)
}

internal const val PERIODICAL = "periodical"

/**
 * issue #784 — magazines on BookOrbit 3.13.0 and later: which servers have them (`magazines` in
 * `/api/v1/app-info`, asked once per run like PDF page bookmarks #785), the Library's Magazines
 * list, a magazine's years and a year's issues.
 *
 * Other servers, and BookOrbit servers without the feature, have no magazines: nothing changes there.
 */
class BookOrbitMagazines(
    private val api: BookOrbitMagazineApi,
    private val serverOf: suspend (String) -> Server?,
) {
    private val lock = Mutex()
    private val supported = HashMap<String, Boolean>()

    private val _withMagazines = MutableStateFlow<Set<String>>(emptySet())

    /** Servers that have the feature and at least one magazine: the Library's Magazines view shows for them. */
    val withMagazines: StateFlow<Set<String>> = _withMagazines.asStateFlow()

    /**
     * True when [server] is a BookOrbit server with magazines. A server too old to have app-info
     * is an answer (no); no answer at all is false for now and asked again next time.
     */
    suspend fun supports(server: Server): Boolean {
        if (server.type != ServerType.BOOKORBIT) return false
        lock.withLock { supported[server.id] }?.let { return it }
        val answer = try {
            FEATURE in api.appInfo(server.resolve("/api/v1/app-info")).features
        } catch (e: CancellationException) {
            throw e
        } catch (e: ResponseException) {
            if (e.response.status.value != 404) return false
            false
        } catch (e: Exception) {
            return false
        }
        lock.withLock { supported[server.id] = answer }
        return answer
    }

    /** Works out [withMagazines] again for [servers] (the ones turned on). */
    suspend fun refresh(servers: List<Server>) {
        val found = coroutineScope {
            servers.filter { it.type == ServerType.BOOKORBIT }.map { server ->
                async { server.id.takeIf { hasMagazines(server) } }
            }.awaitAll().filterNotNull().toSet()
        }
        _withMagazines.update { found }
    }

    /** The feature, and a magazine to show. A server that can't count says yes: the list will tell. */
    private suspend fun hasMagazines(server: Server): Boolean {
        if (!supports(server)) return false
        return try {
            (api.counts(server.resolve("/api/v1/series/counts")).periodicals ?: 1) > 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            true
        }
    }

    /**
     * Every magazine on [servers] that have them, the one with the newest issue first (undated
     * ones last, by name). A server that fails is left out; all failing is a failure.
     */
    suspend fun list(servers: List<Server>, query: String?): Result<List<Magazine>> = coroutineScope {
        val results = servers.filter { it.type == ServerType.BOOKORBIT }.map { server ->
            async { if (supports(server)) runCatching { magazinesOn(server, query) } else null }
        }.awaitAll().filterNotNull()
        val ok = results.mapNotNull { it.getOrNull() }
        if (ok.isEmpty() && results.isNotEmpty()) {
            Result.failure(results.firstNotNullOf { it.exceptionOrNull() })
        } else {
            Result.success(newestFirst(ok.flatten()))
        }
    }

    private suspend fun magazinesOn(server: Server, query: String?): List<Magazine> {
        val all = mutableListOf<BookOrbitMagazine>()
        var page = 0
        while (page < MAX_PAGES) {
            val url = URLBuilder(server.resolve("/api/v1/series")).apply {
                parameters.append("kind", PERIODICAL)
                parameters.append("sort", "latestIssue")
                parameters.append("order", "desc")
                parameters.append("page", page.toString())
                parameters.append("size", PAGE_SIZE.toString())
                query?.trim()?.takeIf { it.isNotEmpty() }?.let { parameters.append("q", it) }
            }.buildString()
            val response = api.magazines(url)
            all += response.items
            page++
            if (response.items.isEmpty() || page * PAGE_SIZE >= response.total) break
        }
        return all.map { m ->
            Magazine(
                serverId = server.id,
                serverName = server.displayName,
                id = m.id.toString(),
                name = m.name,
                issueCount = m.bookCount,
                readCount = m.readCount,
                latest = m.latestIssue?.issue?.let { bookOrbitIssue(it, m.id.toString(), m.name) },
                firstYear = m.firstYear,
                lastYear = m.lastYear,
                coverUrl = (m.coverBookIds.firstOrNull() ?: m.latestIssue?.bookId)?.let { bookOrbitCoverUrl(server, it) },
            )
        }
    }

    /** A magazine's rows: its years, newest first, then its undated issues. */
    suspend fun years(serverId: String, magazineId: String): Result<List<MagazineYear>> = runCatching {
        val server = requireNotNull(serverOf(serverId)) { "This server isn't set up any more" }
        val response = api.years(server.resolve("/api/v1/series/$magazineId/years"))
        (response.years + listOfNotNull(response.undated?.copy(year = null))).map { group ->
            MagazineYear(
                year = group.year,
                issueCount = group.bookCount,
                readCount = group.readCount,
                coverUrls = group.covers.take(MagazineYear.MAX_COVERS).map { bookOrbitCoverUrl(server, it.bookId) },
            )
        }
    }

    /**
     * The issues of one [year] (null: the ones without a date, [ALL]: every one) in date order,
     * [newestFirst] or oldest first; undated ones come last either way.
     */
    suspend fun issues(serverId: String, magazineId: String, year: Int?, newestFirst: Boolean): Result<List<IssueEntry>> = runCatching {
        val server = requireNotNull(serverOf(serverId)) { "This server isn't set up any more" }
        val books = mutableListOf<BookOrbitBook>()
        var page = 0
        while (page < MAX_PAGES) {
            val url = URLBuilder(server.resolve("/api/v1/series/$magazineId/books")).apply {
                parameters.append("page", page.toString())
                parameters.append("size", PAGE_SIZE.toString())
                parameters.append("sort", "seriesIndex")
                parameters.append("order", if (newestFirst) "desc" else "asc")
                when (year) {
                    ALL -> Unit
                    null -> parameters.append("year", "none")
                    else -> parameters.append("year", year.toString())
                }
            }.buildString()
            val response = api.issues(url)
            books += response.items
            page++
            if (response.items.isEmpty() || page * PAGE_SIZE >= response.total) break
        }
        books.distinctBy { it.id }.map { it.issueEntry(server, magazineId) }
    }

    private fun BookOrbitBook.issueEntry(server: Server, magazineId: String): IssueEntry {
        // Listed under the magazine: it's that magazine's issue, whatever the book itself names.
        val issue = (magazineIssue() ?: MagazineIssue(magazineName = seriesName))
            .let { if (it.magazineId == null) it.copy(magazineId = magazineId) else it }
        return IssueEntry(
            serverId = server.id,
            bookId = id.toString(),
            title = title ?: "Untitled",
            issue = issue,
            read = ReadingStatus.fromServer(readStatus?.status) == ReadingStatus.READ,
            progress = bookOrbitProgress(readingProgress),
            coverUrl = coverUrl(server),
            pageCount = pageCount,
            format = format(),
            coverAspect = if (coverAspectRatio == "1/1") 1f else null,
        )
    }

    companion object {
        const val FEATURE = "magazines"

        /** [issues]' year for every issue of the magazine. */
        const val ALL = Int.MIN_VALUE

        /** The series routes' own `@Max(100)`. */
        private const val PAGE_SIZE = 100
        private const val MAX_PAGES = 20

        /** Newest issue first; magazines without a dated issue after them, by name. */
        fun newestFirst(magazines: List<Magazine>): List<Magazine> =
            magazines.sortedWith(
                compareByDescending<Magazine> { it.latest?.date }
                    .thenBy(alphabeticalOrder()) { it.name },
            )
    }
}
