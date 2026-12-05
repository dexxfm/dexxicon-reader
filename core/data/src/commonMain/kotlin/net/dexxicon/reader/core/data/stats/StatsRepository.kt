package net.dexxicon.reader.core.data.stats

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.Highlight
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.LibraryStats
import net.dexxicon.reader.core.model.stats.MeMore
import net.dexxicon.reader.core.model.stats.ReadingStats
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** issue #455 — the Me tab: everyone's reading added up, and which servers couldn't be asked. */
data class CombinedReading(
    val stats: ReadingStats,
    /** Servers whose numbers are in [stats]. */
    val servers: List<Server>,
    /** Servers that have stats but couldn't be reached this time. */
    val failed: List<Pair<Server, DexxiconError>>,
)

/** issue #506 — the year across every server, and the servers left out of it. */
data class YearEverywhere(
    val story: YearStory,
    /** Servers whose numbers are in [story]. */
    val servers: List<Server>,
    /** Servers where the account may not see its reading stats. */
    val noPermission: List<Server>,
    /** Servers that couldn't be reached this time. */
    val failed: List<Pair<Server, String>>,
)

/** issue #535 — the Me tab's extra cards, and the servers whose stats the account may not see. */
data class MeMoreEverywhere(
    val more: MeMore,
    /** Servers where the account may not see its reading stats. */
    val noPermission: List<Server>,
)

/** A book's title and author by `serverId/bookId`, for naming a highlight's book. */
typealias BookNames = Map<String, Pair<String?, String?>>

/**
 * issue #455 — the Stats screen's data. Only BookOrbit and Grimmory have statistics so far; every
 * other server family is listed but left out ([hasStats]).
 */
class StatsRepository(
    private val servers: Flow<List<Server>>,
    private val bookOrbit: StatsSource,
    private val grimmory: StatsSource,
    private val io: CoroutineDispatcher,
    /** issue #506 — Year in Review's sources, and the app's own highlights and book names. */
    private val bookOrbitYear: YearSource? = null,
    private val grimmoryYear: YearSource? = null,
    private val highlightsBetween: suspend (from: Long, to: Long) -> List<Highlight> = { _, _ -> emptyList() },
    private val bookNames: suspend () -> BookNames = { emptyMap() },
    /** issue #535 — the Me tab's extra cards, and the latest reading sessions. */
    private val bookOrbitMe: MeSource? = null,
    private val grimmoryMe: MeSource? = null,
    private val sessions: ReadingSessionsRepository? = null,
) {
    private fun sourceFor(server: Server): StatsSource? = when (server.type) {
        ServerType.BOOKORBIT -> bookOrbit
        ServerType.GRIMMORY -> grimmory
        else -> null
    }

    private fun yearSourceFor(server: Server): YearSource? = when (server.type) {
        ServerType.BOOKORBIT -> bookOrbitYear
        ServerType.GRIMMORY -> grimmoryYear
        else -> null
    }

    /** Every server, in the user's order — those without stats too, for the picker to grey out. */
    val allServers: Flow<List<Server>> get() = servers

    suspend fun library(server: Server, refresh: Boolean = false): Outcome<LibraryStats> = withContext(io) {
        sourceFor(server)?.library(server, refresh)
            ?: Outcome.Failure(DexxiconError.Unsupported("${server.displayName} has no statistics yet"))
    }

    suspend fun readingEverywhere(year: Int, refresh: Boolean = false): CombinedReading = withContext(io) {
        val withStats = servers.first().filter { hasStats(it) }
        val results = coroutineScope {
            withStats.map { server -> async { server to sourceFor(server)!!.reading(server, year, refresh) } }.awaitAll()
        }
        CombinedReading(
            stats = ReadingStats.combine(results.mapNotNull { (_, o) -> (o as? Outcome.Success)?.value }),
            servers = results.filter { it.second is Outcome.Success }.map { it.first },
            failed = results.mapNotNull { (server, o) -> (o as? Outcome.Failure)?.let { server to it.error } },
        )
    }

    private fun meSourceFor(server: Server): MeSource? = when (server.type) {
        ServerType.BOOKORBIT -> bookOrbitMe
        ServerType.GRIMMORY -> grimmoryMe
        else -> null
    }

    /**
     * issue #535 — the Me tab's extra cards from every server with stats, as of [today]: each
     * server's own numbers, and the latest sessions from the books read in the last
     * [RECENT_DAYS] days.
     */
    suspend fun meMoreEverywhere(today: LocalDate): MeMoreEverywhere = withContext(io) {
        val withStats = servers.first().filter { meSourceFor(it) != null }
        coroutineScope {
            val recent = async {
                sessions?.since(today.minus(DatePeriod(days = RECENT_DAYS)), today, maxBooks = MeLimits.RECENT_SESSIONS)
            }
            val results = withStats.map { server -> async { server to meSourceFor(server)!!.me(server, today) } }.awaitAll()
            val ready = results.mapNotNull { (server, r) -> (r as? MeResult.Ready)?.let { server.type to it.data } }
            val sessionsBack = recent.await()
            MeMoreEverywhere(
                more = combineMe(ready, sessionsBack?.byType.orEmpty(), today),
                noPermission = results.filter { it.second == MeResult.NoPermission }.map { it.first },
            )
        }
    }

    /** issue #506 — [year]'s story from every server with stats, as of [today]. */
    @OptIn(ExperimentalTime::class)
    suspend fun yearEverywhere(year: Int, today: LocalDate, refresh: Boolean = false): YearEverywhere = withContext(io) {
        val withStats = servers.first().filter { yearSourceFor(it) != null }
        val results = coroutineScope {
            withStats.map { server -> async { server to yearSourceFor(server)!!.year(server, year, today, refresh) } }.awaitAll()
        }
        val ready = results.mapNotNull { (server, r) -> (r as? YearResult.Ready)?.let { server to it.data } }
        val zone = TimeZone.currentSystemDefault()
        val from = LocalDate(year, 1, 1).atStartOfDayIn(zone).toEpochMilliseconds()
        val to = LocalDate(year + 1, 1, 1).atStartOfDayIn(zone).toEpochMilliseconds()
        val highlights = runCatching { highlightsBetween(from, to) }.getOrDefault(emptyList())
        val names = runCatching { bookNames() }.getOrDefault(emptyMap()) +
            ready.flatMap { (_, d) -> d.books.map { "${it.serverId}/${it.id}" to (it.title to it.authors.firstOrNull()) } }
        YearEverywhere(
            story = buildYearStory(
                year = year,
                servers = ready.map { (server, data) -> sourceName(server.type) to data },
                highlights = yearHighlights(highlights, names, zone),
                asOf = today,
            ),
            servers = ready.map { it.first },
            noPermission = results.filter { it.second == YearResult.NoPermission }.map { it.first },
            failed = results.mapNotNull { (server, r) -> (r as? YearResult.Failed)?.let { server to it.message } },
        )
    }

    companion object {
        /** issue #535 — how far back the Me tab looks for recent sessions. */
        const val RECENT_DAYS = 28

        fun hasStats(server: Server): Boolean =
            server.type == ServerType.BOOKORBIT || server.type == ServerType.GRIMMORY

        fun sourceName(type: ServerType): String = when (type) {
            ServerType.BOOKORBIT -> "BookOrbit"
            ServerType.GRIMMORY -> "Grimmory"
            else -> type.name.lowercase().replaceFirstChar { it.uppercase() }
        }
    }
}

/** issue #506 — the app's highlights as the story's, each with its book's name where known. */
@OptIn(ExperimentalTime::class)
fun yearHighlights(highlights: List<Highlight>, names: BookNames, zone: TimeZone): List<YearHighlight> =
    highlights.mapNotNull { h ->
        val text = h.text.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val (title, author) = names["${h.serverId}/${h.bookId}"] ?: (null to null)
        YearHighlight(
            text = text,
            bookTitle = title?.takeIf { it.isNotBlank() },
            author = author?.takeIf { it.isNotBlank() },
            createdOn = Instant.fromEpochMilliseconds(h.createdAt).toLocalDateTime(zone).date,
        )
    }
