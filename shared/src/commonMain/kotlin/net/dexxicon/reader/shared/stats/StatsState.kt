package net.dexxicon.reader.shared.stats

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlinx.datetime.toLocalDateTime
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.stats.CombinedReading
import net.dexxicon.reader.core.data.stats.MeMoreEverywhere
import net.dexxicon.reader.core.data.stats.StatsRepository
import net.dexxicon.reader.core.data.stats.YearEverywhere
import net.dexxicon.reader.core.data.stats.YearInReview
import net.dexxicon.reader.core.data.stats.YearStory
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.stats.LibraryStats
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

enum class StatsTab(val label: String) { ME("Me"), SERVER("My Server") }

/** What one part of the screen has to show. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

@OptIn(ExperimentalTime::class)
private fun thisYear(): Int = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).year

@OptIn(ExperimentalTime::class)
private fun localToday(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

/**
 * issue #455 — the Stats screen: the user's own reading across every server (Me), and one
 * server's library (My Server). Each loads the first time it's shown and is kept for the session;
 * pulling down reloads whichever is on screen.
 */
class StatsState(
    private val repository: StatsRepository,
    private val scope: CoroutineScope,
    val year: Int = thisYear(),
    /** issue #506 — decides whether Year in Review is on offer, and which year it covers. */
    private val today: () -> LocalDate = ::localToday,
    /**
     * issue #535 — the day Dexxicon started sending reading time (#534), for the note under the
     * time-based cards; null words the note without a date.
     */
    private val readingTimeSince: suspend () -> LocalDate? = { null },
) {
    var tab by mutableStateOf(StatsTab.ME)
        private set
    var servers by mutableStateOf<List<Server>>(emptyList())
        private set
    var selectedId by mutableStateOf<String?>(null)
        private set
    var me by mutableStateOf<Load<CombinedReading>>(Load.Loading)
        private set
    var refreshing by mutableStateOf(false)
        private set
    private val libraries = mutableStateMapOf<String, Load<LibraryStats>>()
    private var meJob: Job? = null

    /** issue #535 — the Me tab's extra cards; loads beside [me] and fills in when ready. */
    var more by mutableStateOf<Load<MeMoreEverywhere>>(Load.Loading)
        private set

    /** issue #535 — see [readingTimeSince]. */
    var timeSince by mutableStateOf<LocalDate?>(null)
        private set
    private var moreJob: Job? = null

    /** The day the cards count "today" as. */
    val todayDate: LocalDate get() = today()

    /** issue #506 — the year the story covers, or null outside 20 December – 20 January. */
    var storyYear by mutableStateOf<Int?>(null)
        private set

    /** issue #506 — the year across every server; null while there's no story on offer. */
    var review by mutableStateOf<Load<YearEverywhere>?>(null)
        private set

    /** The story on screen, if it's open. */
    var shownStory by mutableStateOf<YearStory?>(null)
        private set
    private var reviewJob: Job? = null

    val selected: Server? get() = servers.firstOrNull { it.id == selectedId }
    val anyWithStats: Boolean get() = servers.any(StatsRepository::hasStats)

    fun library(serverId: String): Load<LibraryStats> = libraries[serverId] ?: Load.Loading

    init {
        scope.launch {
            var known: Set<String>? = null
            repository.allServers.collect { list ->
                servers = list
                if (list.none { it.id == selectedId && StatsRepository.hasStats(it) }) {
                    selectedId = list.firstOrNull(StatsRepository::hasStats)?.id
                }
                val ids = list.filter(StatsRepository::hasStats).map { it.id }.toSet()
                // A server added or removed changes what Me adds up.
                if (ids != known) {
                    known = ids
                    loadMe(refresh = false)
                    loadReview(refresh = false)
                    libraries.keys.retainAll(ids)
                    if (tab == StatsTab.SERVER) selectedId?.let { ensureLibrary(it) }
                }
            }
        }
    }

    fun openTab(newTab: StatsTab) {
        tab = newTab
        if (newTab == StatsTab.SERVER) selectedId?.let { ensureLibrary(it) }
    }

    fun select(server: Server) {
        if (!StatsRepository.hasStats(server)) return
        selectedId = server.id
        ensureLibrary(server.id)
    }

    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            when (tab) {
                StatsTab.ME -> {
                    val review = loadReview(refresh = true)
                    loadMe(refresh = true).join()
                    review?.join()
                }
                StatsTab.SERVER -> selected?.let { loadLibrary(it, refresh = true) }
            }
            refreshing = false
        }
    }

    /** Opens the story, once the year has been added up. */
    fun showStory() {
        shownStory = (review as? Load.Ready)?.value?.story
    }

    fun closeStory() {
        shownStory = null
    }

    private fun loadReview(refresh: Boolean): Job? {
        reviewJob?.cancel()
        val year = YearInReview.storyYear(today())
        storyYear = year
        if (year == null) {
            review = null
            return null
        }
        if (review !is Load.Ready) review = Load.Loading
        val day = today()
        return scope.launch {
            review = Load.Ready(repository.yearEverywhere(year, day, refresh))
        }.also { reviewJob = it }
    }

    private fun ensureLibrary(serverId: String) {
        if (serverId in libraries) return
        val server = servers.firstOrNull { it.id == serverId } ?: return
        scope.launch { loadLibrary(server, refresh = false) }
    }

    private suspend fun loadLibrary(server: Server, refresh: Boolean) {
        if (libraries[server.id] !is Load.Ready) libraries[server.id] = Load.Loading
        libraries[server.id] = when (val outcome = repository.library(server, refresh)) {
            is Outcome.Success -> Load.Ready(outcome.value)
            // A failed refresh keeps the numbers already on screen.
            is Outcome.Failure -> (libraries[server.id] as? Load.Ready)?.takeIf { refresh }
                ?: Load.Failed(outcome.error.message ?: "Couldn't load this server's stats")
        }
    }

    private fun loadMe(refresh: Boolean): Job {
        meJob?.cancel()
        if (me !is Load.Ready) me = Load.Loading
        loadMore()
        return scope.launch {
            me = Load.Ready(repository.readingEverywhere(year, refresh))
            moreJob?.join()
        }.also { meJob = it }
    }

    private fun loadMore() {
        moreJob?.cancel()
        if (more !is Load.Ready) more = Load.Loading
        val day = today()
        moreJob = scope.launch {
            timeSince = runCatching { readingTimeSince() }.getOrNull()
            more = Load.Ready(repository.meMoreEverywhere(day))
        }
    }
}
