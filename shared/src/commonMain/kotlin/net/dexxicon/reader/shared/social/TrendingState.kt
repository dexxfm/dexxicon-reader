package net.dexxicon.reader.shared.social

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.sites.MalTrendingBook
import net.dexxicon.reader.core.data.sites.MalTrendingRepository
import net.dexxicon.reader.core.data.sites.MalTrendingRules
import net.dexxicon.reader.core.data.sites.TrendingService
import net.dexxicon.reader.core.data.social.SocialLoad
import net.dexxicon.reader.core.data.social.TrendingBook
import net.dexxicon.reader.core.data.social.TrendingRepository
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverTrendingPeriod
import net.dexxicon.reader.core.serverapi.mal.MalRankingType

/**
 * issues #576, #595 — Social › Trending: the list for the picked service and its option
 * (Hardcover's period, MyAnimeList's ranking), a page at a time as you scroll. Kept for the
 * app's life, like the feed; nothing is asked until Trending is shown.
 */
class TrendingState(
    private val repository: TrendingRepository,
    private val mal: MalTrendingRepository,
    private val scope: CoroutineScope,
    /** issue #603 — MyAnimeList id → "Kenji and Mira are reading it", from AniList follows. */
    private val aniListLines: suspend (List<Int>) -> Map<Int, String> = { emptyMap() },
) {
    /** The sites you're signed in to that have a trending list; null until known. */
    var services by mutableStateOf<List<TrendingService>?>(null)
        private set

    /** The service shown; null until known, or with none signed in. */
    var service by mutableStateOf<TrendingService?>(null)
        private set

    /** Null until the saved period has been read. */
    var period by mutableStateOf<HardcoverTrendingPeriod?>(null)
        private set

    /** Null until the saved ranking has been read. */
    var ranking by mutableStateOf<MalRankingType?>(null)
        private set

    /** Hardcover's books, while it's the service shown. */
    val books = mutableStateListOf<TrendingBook>()

    /** MyAnimeList's manga, while it's the service shown. */
    val manga = mutableStateListOf<MalTrendingBook>()

    /** issue #603 — AniList friends' line by MyAnimeList id, once asked. */
    val aniListFriends = mutableStateMapOf<Int, String>()

    /** "41 volumes", by "serverId::series", once counted. */
    val volumes = mutableStateMapOf<String, Int?>()

    /** Loading the first page, or the next one. */
    var loading by mutableStateOf(false)
        private set

    var refreshing by mutableStateOf(false)
        private set

    /** Why the last page couldn't be loaded; null when it could. */
    var problem by mutableStateOf<String?>(null)
        private set

    var hasMore by mutableStateOf(true)
        private set

    private var saved: String? = null
    private var savedRead = false
    private var started = false
    private var job: Job? = null

    val empty: Boolean get() = if (service == TrendingService.MYANIMELIST) manga.isEmpty() else books.isEmpty()

    /** Trending came into view. */
    fun shown() {
        if (started) {
            remark()
            return
        }
        started = true
        scope.launch {
            combine(repository.connected, mal.connected) { hc, m -> MalTrendingRules.services(hc, m) }
                .distinctUntilChanged()
                .collect { available ->
                    services = available
                    choose()
                }
        }
        scope.launch {
            repository.savedService.distinctUntilChanged().collect {
                saved = it
                savedRead = true
                choose()
            }
        }
        scope.launch {
            repository.period.distinctUntilChanged().collect { value ->
                if (value != period) {
                    period = value
                    if (service == TrendingService.HARDCOVER) reload()
                }
            }
        }
        scope.launch {
            mal.ranking.distinctUntilChanged().collect { value ->
                if (value != ranking) {
                    ranking = value
                    if (service == TrendingService.MYANIMELIST) reload()
                }
            }
        }
    }

    fun pickService(value: TrendingService) {
        if (value == service) return
        service = value
        saved = value.name
        reload()
        scope.launch { repository.setService(value.name) }
    }

    fun pick(period: HardcoverTrendingPeriod) {
        if (period == this.period) return
        this.period = period
        reload()
        scope.launch { repository.setPeriod(period) }
    }

    fun pick(ranking: MalRankingType) {
        if (ranking == this.ranking) return
        this.ranking = ranking
        reload()
        scope.launch { mal.setRanking(ranking) }
    }

    /** The end of the list came into view. */
    fun loadMore() {
        if (loading || !hasMore || problem != null || empty) return
        next()
    }

    fun retry() {
        retryNow()
        problem = null
        next()
    }

    /** Pull to refresh: the service's list again, from the top. */
    fun refresh() {
        retryNow()
        refreshing = true
        scope.launch {
            if (service == TrendingService.MYANIMELIST) {
                mal.forget()
                volumes.clear()
                aniListFriends.clear()
            } else {
                repository.forget()
            }
            reload()
            job?.join()
            refreshing = false
        }
    }

    fun friendsLine(book: TrendingBook): String? = repository.friendsLine(book.id)

    /** Counts the volumes of [book]'s series on its server, once, for its row. */
    fun countVolumes(book: MalTrendingBook) {
        val link = book.library ?: return
        val key = volumeKey(book) ?: return
        if (key in volumes) return
        volumes[key] = null
        scope.launch { volumes[key] = mal.libraryVolumes(link) }
    }

    fun volumesOf(book: MalTrendingBook): Int? = volumeKey(book)?.let { volumes[it] }

    private fun volumeKey(book: MalTrendingBook): String? {
        val link = book.library ?: return null
        val name = link.seriesName ?: return null
        return "${link.serverId}::$name"
    }

    private fun retryNow() {
        if (service == TrendingService.MYANIMELIST) mal.retryNow() else repository.retryNow()
    }

    /** Settles the service once both the signed-in sites and the saved pick are known. */
    private fun choose() {
        val available = services ?: return
        if (!savedRead) return
        val next = MalTrendingRules.service(saved ?: service?.name, available)
        if (next != service) {
            service = next
            reload()
        }
    }

    private fun reload() {
        job?.cancel()
        books.clear()
        manga.clear()
        hasMore = true
        problem = null
        loading = false
        next()
    }

    private fun next() {
        when (service) {
            TrendingService.HARDCOVER -> nextHardcover()
            TrendingService.MYANIMELIST -> nextMal()
            null -> Unit
        }
    }

    private fun nextHardcover() {
        val period = period ?: return
        loading = true
        val offset = books.size
        job = scope.launch {
            when (val result = repository.page(period, offset)) {
                is SocialLoad.Ready -> {
                    val known = books.map { it.id }.toSet()
                    books.addAll(result.value.books.filter { it.id !in known })
                    hasMore = result.value.hasMore && result.value.books.isNotEmpty()
                }
                is SocialLoad.Failed -> problem = result.message
                SocialLoad.Loading -> Unit
            }
            loading = false
        }
    }

    private fun nextMal() {
        val ranking = ranking ?: return
        loading = true
        val offset = manga.size
        job = scope.launch {
            when (val result = mal.page(ranking, offset)) {
                is SocialLoad.Ready -> {
                    val known = manga.map { it.id }.toSet()
                    val added = result.value.books.filter { it.id !in known }
                    manga.addAll(added)
                    hasMore = result.value.hasMore && result.value.books.isNotEmpty()
                    if (added.isNotEmpty()) scope.launch { aniListFriends.putAll(aniListLines(added.map { it.id })) }
                }
                is SocialLoad.Failed -> problem = result.message
                SocialLoad.Loading -> Unit
            }
            loading = false
        }
    }

    /** After a book's screen found it on a server: mark it on the list too. */
    private fun remark() {
        scope.launch {
            if (books.isNotEmpty()) {
                val marks = repository.libraryMarks()
                books.indices.forEach { i ->
                    val book = books.getOrNull(i) ?: return@forEach
                    val mark = marks[book.id]
                    if (mark != book.library) books[i] = book.copy(library = mark)
                }
            }
            if (manga.isNotEmpty()) {
                val marks = mal.libraryMarks()
                manga.indices.forEach { i ->
                    val book = manga.getOrNull(i) ?: return@forEach
                    val mark = marks[book.id]
                    if (mark != book.library) manga[i] = book.copy(library = mark)
                }
            }
        }
    }
}
