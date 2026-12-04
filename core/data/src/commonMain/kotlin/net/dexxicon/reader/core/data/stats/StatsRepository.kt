package net.dexxicon.reader.core.data.stats

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.LibraryStats
import net.dexxicon.reader.core.model.stats.ReadingStats

/** issue #455 — the Me tab: everyone's reading added up, and which servers couldn't be asked. */
data class CombinedReading(
    val stats: ReadingStats,
    /** Servers whose numbers are in [stats]. */
    val servers: List<Server>,
    /** Servers that have stats but couldn't be reached this time. */
    val failed: List<Pair<Server, DexxiconError>>,
)

/**
 * issue #455 — the Stats screen's data. Only BookOrbit and Grimmory have statistics so far; every
 * other server family is listed but left out ([hasStats]).
 */
class StatsRepository(
    private val servers: Flow<List<Server>>,
    private val bookOrbit: StatsSource,
    private val grimmory: StatsSource,
    private val io: CoroutineDispatcher,
) {
    private fun sourceFor(server: Server): StatsSource? = when (server.type) {
        ServerType.BOOKORBIT -> bookOrbit
        ServerType.GRIMMORY -> grimmory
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

    companion object {
        fun hasStats(server: Server): Boolean =
            server.type == ServerType.BOOKORBIT || server.type == ServerType.GRIMMORY
    }
}
