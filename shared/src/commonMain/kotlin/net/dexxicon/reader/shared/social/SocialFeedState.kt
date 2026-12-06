package net.dexxicon.reader.shared.social

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.social.SocialEntry
import net.dexxicon.reader.core.data.social.SocialKind
import net.dexxicon.reader.core.data.social.SocialLoad
import net.dexxicon.reader.core.data.social.SocialRepository
import net.dexxicon.reader.core.data.social.SocialRules
import net.dexxicon.reader.core.data.social.SocialSource

/**
 * issue #569 — the Social tab's feed. Each source loads in its own coroutine, so the tab (and
 * the rest of the app) shows straight away and a slow source only holds up its own part.
 * Kept for the app's life so going back and forth between tabs doesn't ask again; it reloads
 * when opened after [staleMillis], on pull-to-refresh, and when you follow or unfollow.
 */
class SocialFeedState(
    private val repository: SocialRepository,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val staleMillis: Long = 5 * 60 * 1000L,
) {
    var sources by mutableStateOf<List<SocialSource>?>(null)
        private set

    /** Source id → its part of the feed. */
    val loads = mutableStateMapOf<String, SocialLoad<List<SocialEntry>>>()

    /** The source the dropdown picked; null for All sources. */
    var filter by mutableStateOf<String?>(null)
        private set

    var refreshing by mutableStateOf(false)
        private set

    /** issue #576 — Trending picked in the My feed | Trending switch; kept while the app runs. */
    var trendingShown by mutableStateOf(false)

    /** Each source's last good answer, still shown while it reloads or after a reload fails. */
    private val lastGood = mutableStateMapOf<String, List<SocialEntry>>()
    private val jobs = mutableMapOf<String, Job>()
    private var loadedAt = 0L

    init {
        scope.launch {
            repository.sources.collect { list ->
                val gone = loads.keys - list.map { it.id }.toSet()
                gone.forEach { id -> jobs.remove(id)?.cancel(); loads.remove(id); lastGood.remove(id) }
                if (filter != null && list.none { it.id == filter }) filter = null
                sources = list
                list.filter { it.id !in loads }.forEach(::load)
            }
        }
        // Following or unfollowing a Kavita reader changes what that server's part shows.
        scope.launch {
            repository.following.drop(1).collect {
                sources.orEmpty().filter { it.kind == SocialKind.KAVITA }.forEach(::load)
            }
        }
    }

    /** The tab came into view: reload if what's shown is old. */
    fun opened() {
        if (loadedAt != 0L && now() - loadedAt > staleMillis) refresh()
    }

    /** Pull to refresh: every source again; the spinner stays until they've all answered. */
    fun refresh() {
        repository.retryNow()
        sources.orEmpty().forEach(::load)
        val running = jobs.values.toList()
        refreshing = running.isNotEmpty()
        scope.launch {
            running.forEach { it.join() }
            refreshing = false
        }
    }

    fun retry(source: SocialSource) {
        repository.retryNow()
        load(source)
    }

    fun pick(sourceId: String?) {
        filter = sourceId
    }

    /** The feed as shown: every ready source's entries (or the picked one's), newest first. */
    val entries: List<SocialEntry>
        get() = SocialRules.merge(lastGood.filterKeys { filter == null || it == filter }.values)

    val shownSources: List<SocialSource>
        get() = sources.orEmpty().filter { filter == null || it.id == filter }

    private fun load(source: SocialSource) {
        jobs.remove(source.id)?.cancel()
        // What's shown stays while it reloads; only a source with nothing yet shows Loading.
        if (source.id !in lastGood) loads[source.id] = SocialLoad.Loading
        jobs[source.id] = scope.launch {
            val result = repository.load(source)
            if (result is SocialLoad.Ready) lastGood[source.id] = result.value
            loads[source.id] = result
            loadedAt = now()
        }
    }
}
