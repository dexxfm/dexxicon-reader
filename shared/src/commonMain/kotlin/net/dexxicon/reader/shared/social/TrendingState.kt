package net.dexxicon.reader.shared.social

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.social.SocialLoad
import net.dexxicon.reader.core.data.social.TrendingBook
import net.dexxicon.reader.core.data.social.TrendingRepository
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverTrendingPeriod

/**
 * issue #576 — Social › Trending: the list for the picked period, a page at a time as you
 * scroll. Kept for the app's life, like the feed; nothing is asked until Trending is shown.
 */
class TrendingState(
    private val repository: TrendingRepository,
    private val scope: CoroutineScope,
) {
    /** Null until the saved period has been read. */
    var period by mutableStateOf<HardcoverTrendingPeriod?>(null)
        private set

    /** Null until known. */
    var connected by mutableStateOf<Boolean?>(null)
        private set

    val books = mutableStateListOf<TrendingBook>()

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

    private var started = false
    private var job: Job? = null

    /** Trending came into view. */
    fun shown() {
        if (started) {
            remark()
            return
        }
        started = true
        scope.launch { repository.connected.distinctUntilChanged().collect { connected = it; if (it && books.isEmpty()) reload() } }
        scope.launch {
            repository.period.distinctUntilChanged().collect { saved ->
                if (saved != period) {
                    period = saved
                    reload()
                }
            }
        }
    }

    fun pick(period: HardcoverTrendingPeriod) {
        if (period == this.period) return
        this.period = period
        reload()
        scope.launch { repository.setPeriod(period) }
    }

    /** The end of the list came into view. */
    fun loadMore() {
        if (loading || !hasMore || problem != null || books.isEmpty()) return
        next()
    }

    fun retry() {
        repository.retryNow()
        problem = null
        next()
    }

    /** Pull to refresh: Hardcover's list again, from the top. */
    fun refresh() {
        repository.retryNow()
        refreshing = true
        scope.launch {
            repository.forget()
            reload()
            job?.join()
            refreshing = false
        }
    }

    fun friendsLine(book: TrendingBook): String? = repository.friendsLine(book.id)

    private fun reload() {
        job?.cancel()
        books.clear()
        hasMore = true
        problem = null
        loading = false
        next()
    }

    private fun next() {
        val period = period ?: return
        if (connected != true) return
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

    /** After a book's screen found it on a server: mark it on the list too. */
    private fun remark() {
        if (books.isEmpty()) return
        scope.launch {
            val marks = repository.libraryMarks()
            books.indices.forEach { i ->
                val book = books.getOrNull(i) ?: return@forEach
                val mark = marks[book.id]
                if (mark != book.library) books[i] = book.copy(library = mark)
            }
        }
    }
}
