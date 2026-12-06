package net.dexxicon.reader.core.data.hardcover

import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.datastore.HardcoverStore
import net.dexxicon.reader.core.datastore.HardcoverSwitch
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverOAuth
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverReview

/** The Hardcover part of book details. */
data class HardcoverBookPanel(
    /** "Currently reading, 64%" — null when the book isn't on your Hardcover shelves. */
    val yourStatus: String?,
    val yourRating: Double?,
    val yourReview: Boolean,
    val average: Double?,
    val ratingsCount: Int?,
    /** The 5 most-liked reviews, or empty when that switch is off. */
    val reviews: List<HardcoverReview>,
    val url: String,
)

/**
 * issue #568 — what the app shows from Hardcover: a book's panel on book details, and your
 * reading goals on Stats › Me. Panels are kept for a few minutes so going back and forth
 * between books doesn't spend Hardcover's request allowance.
 */
class HardcoverInfo(
    private val api: HardcoverApi,
    private val account: HardcoverAccount,
    private val matcher: HardcoverMatcher,
    private val store: HardcoverStore,
    private val serverRepository: ServerRepository,
    private val now: () -> Long,
    private val keepMillis: Long = 5 * 60 * 1000L,
) {
    private val lock = Mutex()
    private val panels = mutableMapOf<String, Pair<Long, HardcoverBookPanel?>>()

    /** The panel for [detail], or null when not connected or the book isn't on Hardcover. */
    suspend fun bookPanel(serverId: String, detail: BookDetail): HardcoverBookPanel? {
        if (!account.isConnected() || account.expired.value) return null
        val key = HardcoverMatcher.key(serverId, detail.summary.id)
        lock.withLock { panels[key]?.takeIf { now() - it.first < keepMillis }?.let { return it.second } }
        val server = serverRepository.get(serverId)
        val match = runCatching { matcher.matchFor(serverId, server?.displayName, detail) }.getOrNull() ?: return null
        val bookId = match.bookId ?: return null
        val panel = runCatching {
            val mine = account.call { api.myUserBook(it, bookId) }
            val book = account.call { api.book(it, bookId) }
            val showReviews = store.switch(HardcoverSwitch.REVIEWS_ON_DETAILS).first()
            val reviews = if (showReviews) account.call { api.topReviews(it, bookId, 5) } else emptyList()
            val slug = book?.slug ?: match.slug
            HardcoverBookPanel(
                yourStatus = mine?.let { userBook ->
                    val label = HardcoverRules.statusLabel(userBook.statusId) ?: return@let null
                    val read = userBook.reads.firstOrNull()?.takeIf { it.finishedAt == null }
                    val percent = read?.progress?.takeIf { userBook.statusId == HardcoverRules.READING && it > 0 }
                    if (percent != null) "$label, ${percent.toInt()}%" else label
                },
                yourRating = mine?.rating?.takeIf { it > 0 },
                yourReview = mine?.hasReview == true,
                average = book?.rating?.takeIf { it > 0 },
                ratingsCount = book?.ratingsCount,
                reviews = reviews,
                url = slug?.let { "${HardcoverOAuth.WEB_URL}/books/$it" } ?: HardcoverOAuth.WEB_URL,
            )
        }.getOrNull()
        lock.withLock { panels[key] = now() to panel }
        return panel
    }

    /** Drops a kept panel, after a push changed what it would say. */
    suspend fun forget(serverId: String, bookId: String) = lock.withLock { panels.remove(HardcoverMatcher.key(serverId, bookId)) }

    /** Your active reading goals, for Stats › Me; empty when not connected. */
    suspend fun goals(): List<HardcoverGoalView> {
        if (!account.isConnected() || account.expired.value) return emptyList()
        val today = Instant.fromEpochMilliseconds(now()).toLocalDateTime(TimeZone.currentSystemDefault()).date
        return runCatching { account.call { api.goals(it) } }.getOrDefault(emptyList())
            .filter { it.state == null || it.state == "active" }
            .mapNotNull { HardcoverRules.goalView(it, today) }
    }

    /** Where a goal opens: your goals page on hardcover.app. */
    fun goalsUrl(): String = account.profile.value?.username
        ?.let { "${HardcoverOAuth.WEB_URL}/@$it/goals" } ?: HardcoverOAuth.WEB_URL
}
