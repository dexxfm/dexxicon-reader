package net.dexxicon.reader.core.data.hardcover

import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.social.SocialEntry
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.datastore.HardcoverStore
import net.dexxicon.reader.core.datastore.HardcoverSwitch
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverOAuth
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverBook
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverReview
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverUserBook

/** Something a screen loads from Hardcover, on its own after the screen itself has shown. */
sealed interface HardcoverLoad<out T> {
    data object Loading : HardcoverLoad<Nothing>
    data class Ready<T>(val value: T) : HardcoverLoad<T>
    /** [message] says what went wrong, for the reader ([HardcoverErrors.describe]). */
    data class Failed(val message: String) : HardcoverLoad<Nothing>
}

/** The Hardcover part of book details. */
data class HardcoverBookPanel(
    /** "Currently reading, 64%" — null when the book isn't on your Hardcover shelves. */
    val yourStatus: String?,
    val yourRating: Double?,
    val yourReview: Boolean,
    val average: Double?,
    val ratingsCount: Int?,
    /** The 5 most-liked reviews, or empty when that switch is off — friends' left out (issue #569). */
    val reviews: List<HardcoverReview>,
    val url: String,
    /** issue #569 — people you follow on Hardcover, with this book: reviews first. */
    val friends: List<SocialEntry> = emptyList(),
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
    /** issue #569 — friends with a Hardcover book ([net.dexxicon.reader.core.data.social.SocialRepository.hardcoverFriendsOf]). */
    private val friendsOf: suspend (hardcoverBookId: Int, here: SocialLibraryLink) -> List<SocialEntry> = { _, _ -> emptyList() },
) {
    private val lock = Mutex()
    private val panels = mutableMapOf<String, Pair<Long, HardcoverBookPanel?>>()

    /**
     * The panel for [detail]: Ready(null) when not connected or the book isn't on Hardcover,
     * Failed with a reason a reader understands when Hardcover couldn't be asked. Only answers
     * are kept, so a Retry after a failure asks again.
     */
    suspend fun bookPanel(serverId: String, detail: BookDetail): HardcoverLoad<HardcoverBookPanel?> {
        if (!account.isConnected() || account.expired.value) return HardcoverLoad.Ready(null)
        val key = HardcoverMatcher.key(serverId, detail.summary.id)
        lock.withLock { panels[key]?.takeIf { now() - it.first < keepMillis }?.let { return HardcoverLoad.Ready(it.second) } }
        return try {
            val server = serverRepository.get(serverId)
            val match = matcher.matchFor(serverId, server?.displayName, detail)
            val bookId = match.bookId
            val panel = if (bookId == null) null else coroutineScope {
                // Four requests at once rather than one after another.
                val mine = async { account.call { api.myUserBook(it, bookId) } }
                val book = async { account.call { api.book(it, bookId) } }
                val showReviews = store.switch(HardcoverSwitch.REVIEWS_ON_DETAILS).first()
                // A few extra, so there are still 5 once friends' reviews are left out.
                val reviews = async { if (showReviews) account.call { api.topReviews(it, bookId, 5 + FRIENDS_ROOM) } else emptyList() }
                val here = SocialLibraryLink(serverId, server?.displayName, bookId = detail.summary.id)
                val friends = async { friendsOf(bookId, here) }
                panelOf(mine.await(), book.await(), reviews.await(), match, friends.await())
            }
            lock.withLock { panels[key] = now() to panel }
            HardcoverLoad.Ready(panel)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HardcoverLoad.Failed(HardcoverErrors.describe(e))
        }
    }

    private fun panelOf(
        mine: HardcoverUserBook?,
        book: HardcoverBook?,
        reviews: List<HardcoverReview>,
        match: HardcoverMatch,
        friends: List<SocialEntry>,
    ): HardcoverBookPanel {
        val friendHandles = friends.mapNotNull { it.person.handle }.toSet()
        val slug = book?.slug ?: match.slug
        return HardcoverBookPanel(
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
            reviews = reviews.filter { it.user?.username !in friendHandles }.take(5),
            friends = friends.sortedWith(compareByDescending<SocialEntry> { it.hasReview }.thenByDescending { it.sortKey }),
            url = slug?.let { "${HardcoverOAuth.WEB_URL}/books/$it" } ?: HardcoverOAuth.WEB_URL,
        )
    }

    /** Drops a kept panel, after a push changed what it would say. */
    suspend fun forget(serverId: String, bookId: String) = lock.withLock { panels.remove(HardcoverMatcher.key(serverId, bookId)) }

    /** Your active reading goals, for Stats › Me; Ready(empty) when not connected. */
    suspend fun goals(): HardcoverLoad<List<HardcoverGoalView>> {
        if (!account.isConnected() || account.expired.value) return HardcoverLoad.Ready(emptyList())
        val today = Instant.fromEpochMilliseconds(now()).toLocalDateTime(TimeZone.currentSystemDefault()).date
        return try {
            HardcoverLoad.Ready(
                account.call { api.goals(it) }
                    .filter { it.state == null || it.state == "active" }
                    .mapNotNull { HardcoverRules.goalView(it, today) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HardcoverLoad.Failed(HardcoverErrors.describe(e))
        }
    }

    private companion object {
        /** Extra most-liked reviews asked for, in case friends wrote some of them. */
        const val FRIENDS_ROOM = 3
    }

    /** A Retry the user asked for: ask Hardcover now even if it failed a moment ago. */
    fun retryNow() = account.retryNow()

    /** Where a goal opens: your goals page on hardcover.app. */
    fun goalsUrl(): String = account.profile.value?.username
        ?.let { "${HardcoverOAuth.WEB_URL}/@$it/goals" } ?: HardcoverOAuth.WEB_URL
}
