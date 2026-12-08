package net.dexxicon.reader.core.data.hardcover

import net.dexxicon.reader.core.common.Logger
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.ReadingProgressRepository
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.datastore.HardcoverStore
import net.dexxicon.reader.core.datastore.HardcoverSwitch
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverApi
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverAuthException
import net.dexxicon.reader.core.serverapi.hardcover.HardcoverUserBook

/** What the server says about a book: what Hardcover should end up saying too. */
data class HardcoverDesired(
    val status: ReadingStatus?,
    val rating: Int?,
    val review: String?,
    /** 0–1. */
    val percent: Double?,
    /** issue #583 — whether [rating] speaks for the book. False for a server that keeps no stars,
     *  whose null rating says nothing, so stars given on Hardcover itself are left alone. */
    val ownsRating: Boolean = true,
    /** The same for [review]: false for a server that keeps no reviews. */
    val ownsReview: Boolean = true,
    /** issue #583 — the review's spoiler flag; null leaves Hardcover's as it is. */
    val spoilers: Boolean? = null,
)

/** What was last sent for a book, so an unchanged book costs no request. */
@Serializable
data class HardcoverPushed(
    val statusId: Int? = null,
    val rating: Int? = null,
    val review: String? = null,
    /** Pages or seconds last sent, whichever the book uses. */
    val progress: Int? = null,
    /** issue #583 — false when the server keeps no stars, so [rating] wasn't sent. */
    val ratingSent: Boolean = true,
    /** False when the server keeps no reviews, so [review] wasn't sent. */
    val reviewSent: Boolean = true,
    val spoilers: Boolean? = null,
)

/** Which switches are on. */
data class HardcoverSwitches(val status: Boolean = true, val progress: Boolean = true, val ratings: Boolean = true)

/** issue #583 — what posting one review to Hardcover came to. */
sealed interface HardcoverPost {
    data object Posted : HardcoverPost
    /** Hardcover has no book that matches this one. */
    data object NotFound : HardcoverPost
    data class Failed(val message: String) : HardcoverPost
}

/** "Sync now" as Settings shows it. */
sealed interface HardcoverSyncRun {
    data object Idle : HardcoverSyncRun
    data class Running(val done: Int, val total: Int) : HardcoverSyncRun
    /** [problem] says why books couldn't be sent; [stopped] when the run gave up early
     *  because Hardcover couldn't be reached (the books left count as [failed]). */
    data class Finished(
        val sent: Int,
        val notFound: Int,
        val failed: Int,
        val problem: String? = null,
        val stopped: Boolean = false,
        /** issue #600 — your servers whose books couldn't be read, so weren't checked. */
        val servers: List<SyncServerTrouble> = emptyList(),
    ) : HardcoverSyncRun
}

/** issue #600 — why Sync now couldn't read a server's books. */
enum class SyncServerProblem { NOT_ANSWERING, SIGNED_OUT, UNREADABLE }

/** issue #600 — one of your servers Sync now couldn't read [books] books from. */
data class SyncServerTrouble(val server: String, val books: Int, val problem: SyncServerProblem)

/**
 * issue #600 — what Sync now says when it's done, for Hardcover and the reading sites alike.
 * Books on a server that couldn't be read are "not checked", never "couldn't be sent", and the
 * server is named, so an offline library isn't taken for the site failing.
 */
object SyncRunText {

    /** "4 books sent, 1 not found, 3 not checked." — [books] says "books sent", else just "sent". */
    fun summary(run: HardcoverSyncRun.Finished, books: Boolean): String = buildString {
        append(
            when {
                !books -> "${run.sent} sent"
                run.sent == 1 -> "1 book sent"
                else -> "${run.sent} books sent"
            },
        )
        if (run.notFound > 0) append(", ${run.notFound} not found")
        val unchecked = run.servers.sumOf { it.books }
        if (unchecked > 0) append(", $unchecked not checked")
        if (run.failed > 0) append(", ${run.failed} couldn't be sent")
        append(".")
        if (run.stopped) append(" Sync stopped early.")
    }

    /** One line for each server that couldn't be read: which one, and what to do. */
    fun serverLines(run: HardcoverSyncRun.Finished): List<String> = run.servers.map { t ->
        val them = if (t.books == 1) "its 1 book wasn't checked" else "its ${t.books} books weren't checked"
        when (t.problem) {
            SyncServerProblem.NOT_ANSWERING -> "${t.server} isn't answering, so $them. Sync again once it's back."
            SyncServerProblem.SIGNED_OUT -> "${t.server} needs you to sign in again, so $them."
            SyncServerProblem.UNREADABLE -> "${t.server} couldn't be read, so $them. Sync again later."
        }
    }

    /** How a failed read from your server counts; null when the book is simply gone. */
    fun problemOf(error: DexxiconError): SyncServerProblem? = when (error) {
        is DexxiconError.Network -> SyncServerProblem.NOT_ANSWERING
        is DexxiconError.Unauthorized -> SyncServerProblem.SIGNED_OUT
        is DexxiconError.NotFound -> null
        else -> SyncServerProblem.UNREADABLE
    }

    /** Adds one unread book from [server] to [into], keyed by server id. */
    fun count(into: MutableMap<String, SyncServerTrouble>, serverId: String, server: String, problem: SyncServerProblem) {
        val was = into[serverId]
        into[serverId] = SyncServerTrouble(server, (was?.books ?: 0) + 1, was?.problem ?: problem)
    }
}

/**
 * issue #568 — one-way sync from your servers to Hardcover (owner, 2026-12-06: when they
 * differ, the server wins). A book is sent when:
 *  - you change its status, stars or review in the app ([onStatus], [onRating], [onReview]);
 *  - you read or listen to it (a progress row changes; sent a minute after you stop);
 *  - you open its details ([onDetails]), which catches changes made on the server itself;
 *  - you tap Sync now, which goes through every book the app has progress for.
 *
 * Unread books with no stars and no review aren't sent: a status is what puts a book on
 * Hardcover shelves. BookOrbit servers are left to BookOrbit's own Hardcover sync unless the
 * user picked "Sync them from Dexxicon Reader" for that server.
 */
class HardcoverSync(
    private val api: HardcoverApi,
    private val account: HardcoverAccount,
    private val matcher: HardcoverMatcher,
    private val store: HardcoverStore,
    private val serverRepository: ServerRepository,
    private val catalogRepository: CatalogRepository,
    private val progressRepository: ReadingProgressRepository,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val progressQuietMillis: Long = 60_000,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val perBook = mutableMapOf<String, Mutex>()
    private val perBookLock = Mutex()
    private val progressJobs = mutableMapOf<String, Job>()

    private val _run = MutableStateFlow<HardcoverSyncRun>(HardcoverSyncRun.Idle)
    val run: StateFlow<HardcoverSyncRun> = _run.asStateFlow()

    /** Watches reading progress; call once at start-up. */
    fun start() {
        scope.launch {
            var previous: Map<String, ReadingProgress>? = null
            progressRepository.observeAll().collect { rows ->
                val before = previous
                previous = rows
                if (before == null || !account.isConnected()) return@collect
                rows.values.filter { row ->
                    val old = before[row.key]
                    row.percent != null && row.percent != old?.percent && now() - row.updatedAt < RECENT_MILLIS
                }.forEach { row -> scheduleProgress(row.serverId, row.bookId) }
            }
        }
    }

    private fun scheduleProgress(serverId: String, bookId: String) {
        val key = HardcoverMatcher.key(serverId, bookId)
        progressJobs.remove(key)?.cancel()
        progressJobs[key] = scope.launch(HardcoverBackground) {
            delay(progressQuietMillis)
            push(serverId, bookId) { it }
        }
    }

    fun onStatus(copies: List<Pair<String, String>>, status: ReadingStatus) = copies.distinct().forEach { (s, b) ->
        scope.launch(HardcoverBackground) {
            push(s, b) { desired ->
                desired.copy(
                    status = status,
                    percent = when (status) {
                        ReadingStatus.READ -> 1.0
                        ReadingStatus.UNREAD -> 0.0
                        else -> desired.percent
                    },
                )
            }
        }
    }

    fun onRating(copies: List<Pair<String, String>>, rating: Int) = copies.distinct().forEach { (s, b) ->
        scope.launch(HardcoverBackground) { push(s, b) { it.copy(rating = rating) } }
    }

    fun onReview(serverId: String, bookId: String, text: String?, rating: Int?) {
        scope.launch(HardcoverBackground) { push(serverId, bookId) { it.copy(review = text, rating = rating ?: it.rating) } }
    }

    /**
     * issue #583 — the end-of-book page's "Also post to Hardcover": sends [review] (with its
     * [spoilers] flag), [rating] and Read for this one book, whatever the sync switches say and
     * whether or not this server is synced. A server that keeps no reviews (Grimmory) never
     * sends one again, so what's posted here stays.
     */
    suspend fun postReview(
        serverId: String,
        bookId: String,
        review: String?,
        rating: Int?,
        spoilers: Boolean,
    ): HardcoverPost = withContext(HardcoverBackground) {
        var error: Throwable? = null
        val text = review?.takeIf { it.isNotBlank() }
        if (text != null) store.setReviewKeptOff(HardcoverMatcher.key(serverId, bookId), false)
        val result = push(serverId, bookId, onError = { error = it }, forced = true) {
            it.copy(
                status = ReadingStatus.READ,
                percent = 1.0,
                review = text ?: it.review,
                ownsReview = it.ownsReview || text != null,
                rating = rating ?: it.rating,
                ownsRating = it.ownsRating || rating != null,
                spoilers = spoilers,
            )
        }
        when (result) {
            PushResult.SENT, PushResult.SKIPPED -> HardcoverPost.Posted
            PushResult.NOT_FOUND -> HardcoverPost.NotFound
            PushResult.SIGNED_OUT -> HardcoverPost.Failed(HardcoverErrors.describe(HardcoverAuthException("signed out")))
            PushResult.FAILED -> HardcoverPost.Failed(error?.let(HardcoverErrors::describe) ?: "Couldn't post to Hardcover")
            PushResult.SERVER -> HardcoverPost.Failed("Couldn't read this book from its server, so nothing went to Hardcover.")
        }
    }

    /** issue #583 — "Also post to Hardcover" switched off for a book whose server's reviews sync:
     *  its Hardcover review is left as it is from now on. Posting it later undoes this. */
    suspend fun keepReviewOff(serverId: String, bookId: String, off: Boolean) =
        store.setReviewKeptOff(HardcoverMatcher.key(serverId, bookId), off)

    /** issue #583 — whether Hardcover sync already sends this server's reviews, so saving one
     *  on the server posts it there too. */
    suspend fun sendsReviewsFor(serverId: String): Boolean {
        if (!account.isConnected()) return false
        val server = serverRepository.get(serverId)?.takeIf { it.enabled } ?: return false
        return server.type.hasReviews && syncsServer(server) && switches().ratings
    }

    /** Book details opened: send whatever changed on the server since last time. True when
     *  something was sent (what Hardcover says about the book changed). */
    suspend fun onDetails(serverId: String, detail: BookDetail): Boolean =
        push(serverId, detail.summary.id, known = detail) { it } == PushResult.SENT

    /** Sync now: every book the app has progress for, one after another. Stops at the first
     *  sign that Hardcover can't be reached, rather than waiting it out book by book. */
    suspend fun syncNow() = withContext(HardcoverBackground) {
        if (_run.value is HardcoverSyncRun.Running) return@withContext
        account.retryNow()
        val rows = progressRepository.observeAll().first().values.toList()
        var sent = 0
        var notFound = 0
        var failed = 0
        var problem: String? = null
        val servers = linkedMapOf<String, SyncServerTrouble>()
        _run.value = HardcoverSyncRun.Running(0, rows.size)
        rows.forEachIndexed { index, row ->
            var error: Throwable? = null
            var unread: SyncServerProblem? = null
            when (push(row.serverId, row.bookId, onError = { error = it }, onServer = { unread = it }) { it }) {
                PushResult.SENT -> sent++
                PushResult.NOT_FOUND -> notFound++
                PushResult.FAILED -> {
                    failed++
                    val e = error
                    if (e != null) {
                        problem = problem ?: HardcoverErrors.describe(e)
                        if (HardcoverErrors.isUnreachable(e)) {
                            _run.value = HardcoverSyncRun.Finished(
                                sent, notFound, failed + rows.size - index - 1, problem, stopped = true, servers = servers.values.toList(),
                            )
                            return@withContext
                        }
                    }
                }
                // issue #600 — your server, not Hardcover: say which one, and don't count it as a failed send.
                PushResult.SERVER -> unread?.let { p ->
                    SyncRunText.count(servers, row.serverId, serverRepository.get(row.serverId)?.displayName ?: "A server", p)
                }
                PushResult.SKIPPED -> {}
                PushResult.SIGNED_OUT -> {
                    _run.value = HardcoverSyncRun.Finished(
                        sent, notFound, failed + rows.size - index,
                        HardcoverErrors.describe(HardcoverAuthException("signed out")), stopped = true, servers = servers.values.toList(),
                    )
                    return@withContext
                }
            }
            _run.value = HardcoverSyncRun.Running(index + 1, rows.size)
        }
        store.setLastSyncAt(now())
        _run.value = HardcoverSyncRun.Finished(sent, notFound, failed, problem, servers = servers.values.toList())
    }

    /** Pushes one book after a manual match from Find. */
    fun pushNow(serverId: String, bookId: String) {
        scope.launch(HardcoverBackground) { push(serverId, bookId) { it } }
    }

    /** [SERVER]: the book couldn't be read from your own server (issue #600). */
    internal enum class PushResult { SENT, SKIPPED, NOT_FOUND, FAILED, SIGNED_OUT, SERVER }

    internal suspend fun push(
        serverId: String,
        bookId: String,
        known: BookDetail? = null,
        onError: (Throwable) -> Unit = {},
        forced: Boolean = false,
        onServer: (SyncServerProblem) -> Unit = {},
        change: (HardcoverDesired) -> HardcoverDesired,
    ): PushResult = lockFor(serverId, bookId).withLock {
        try {
            pushLocked(serverId, bookId, known, forced, onServer, change)
        } catch (e: HardcoverAuthException) {
            PushResult.SIGNED_OUT
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("HardcoverSync", "push failed: ${e.message}")
            onError(e)
            PushResult.FAILED
        }
    }

    private suspend fun pushLocked(
        serverId: String,
        bookId: String,
        known: BookDetail?,
        forced: Boolean,
        onServer: (SyncServerProblem) -> Unit,
        change: (HardcoverDesired) -> HardcoverDesired,
    ): PushResult {
        if (!account.isConnected() || account.expired.value) return if (forced) PushResult.SIGNED_OUT else PushResult.SKIPPED
        val server = serverRepository.get(serverId)?.takeIf { it.enabled } ?: return PushResult.SKIPPED
        if (!forced && !syncsServer(server)) return PushResult.SKIPPED
        // A forced post (issue #583) sends its status, stars and review; progress follows the switch.
        val switches = switches().let { if (forced) it.copy(status = true, ratings = true) else it }
        if (!switches.status && !switches.progress && !switches.ratings) return PushResult.SKIPPED
        val detail = known ?: when (val outcome = catalogRepository.detail(serverId, bookId)) {
            is Outcome.Success -> outcome.value
            is Outcome.Failure -> return SyncRunText.problemOf(outcome.error)
                ?.let { onServer(it); PushResult.SERVER } ?: PushResult.SKIPPED
        }
        val percent = progressRepository.get(serverId, bookId)?.percent
        val desired = change(
            HardcoverDesired(
                status = detail.readingStatus,
                rating = detail.rating,
                review = detail.review?.text,
                percent = percent,
                ownsRating = server.type.hasRatings,
                ownsReview = server.type.hasReviews && !store.reviewKeptOff(HardcoverMatcher.key(serverId, bookId)),
            ),
        )
        if (HardcoverRules.statusId(desired.status) == null &&
            (desired.rating == null || !desired.ownsRating) &&
            (desired.review.isNullOrBlank() || !desired.ownsReview)
        ) {
            return PushResult.SKIPPED
        }
        var match = matcher.matchFor(serverId, server.displayName, detail)
        val hardcoverBookId = match.bookId ?: return PushResult.NOT_FOUND
        match = matcher.withAudioLength(serverId, bookId, match)
        val key = HardcoverMatcher.key(serverId, bookId)
        val pushed = store.pushed(key)?.let { runCatching { json.decodeFromString<HardcoverPushed>(it) }.getOrNull() }
        val target = HardcoverPlan.target(desired, match, switches)
        if (!forced && pushed != null && HardcoverPlan.sameAs(target, pushed, switches)) return PushResult.SKIPPED

        val current = account.call { api.myUserBook(it, hardcoverBookId) }
        val today = today()
        val plan = HardcoverPlan.plan(target, current, match, switches, today)
        if (plan.isEmpty) {
            store.setPushed(key, json.encodeToString(HardcoverPushed.serializer(), target))
            return PushResult.SKIPPED
        }
        val userBookId = when {
            current == null -> account.call { api.insertUserBook(it, hardcoverBookId, plan.userBook) }
            plan.userBook.isNotEmpty() -> current.id.also { id -> account.call { api.updateUserBook(it, id, plan.userBook) } }
            else -> current.id
        }
        // A new status makes Hardcover open or finish a read itself, so plan the reads again
        // against what it has now rather than adding a second one.
        val reads = if ("status_id" in plan.userBook && (plan.updateRead != null || plan.insertRead != null)) {
            val now = account.call { api.myUserBook(it, hardcoverBookId) }
            HardcoverPlan.plan(target, now, match, switches, today)
        } else {
            plan
        }
        reads.updateRead?.let { (readId, fields) -> account.call { api.updateRead(it, readId, fields) } }
        reads.insertRead?.let { fields -> account.call { api.insertRead(it, userBookId, fields) } }
        store.setPushed(key, json.encodeToString(HardcoverPushed.serializer(), target))
        return PushResult.SENT
    }

    private suspend fun syncsServer(server: Server): Boolean =
        server.type != ServerType.BOOKORBIT || store.bookOrbitChoices.first()[server.id] == true

    private suspend fun switches() = HardcoverSwitches(
        status = store.switch(HardcoverSwitch.STATUS).first(),
        progress = store.switch(HardcoverSwitch.PROGRESS).first(),
        ratings = store.switch(HardcoverSwitch.RATINGS).first(),
    )

    private fun today(): LocalDate =
        Instant.fromEpochMilliseconds(now()).toLocalDateTime(TimeZone.currentSystemDefault()).date

    private suspend fun lockFor(serverId: String, bookId: String): Mutex = perBookLock.withLock {
        perBook.getOrPut(HardcoverMatcher.key(serverId, bookId)) { Mutex() }
    }

    private companion object {
        /** Progress rows touched longer ago than this are old news (a seed from a server). */
        const val RECENT_MILLIS = 10 * 60 * 1000L
    }
}

/** The writes one push makes. */
internal data class HardcoverWrites(
    val userBook: JsonObject,
    val updateRead: Pair<Int, JsonObject>?,
    val insertRead: JsonObject?,
) {
    val isEmpty: Boolean get() = userBook.isEmpty() && updateRead == null && insertRead == null
}

/** The pure part of a push: what Hardcover should say, and which writes get it there. */
internal object HardcoverPlan {

    /** [desired] as the values Hardcover keeps; switched-off parts are left null. */
    fun target(desired: HardcoverDesired, match: HardcoverMatch, switches: HardcoverSwitches): HardcoverPushed {
        val rating = desired.rating?.takeIf { switches.ratings && desired.ownsRating && it > 0 }
        var statusId = HardcoverRules.statusId(desired.status)?.takeIf { switches.status }
        // Stars alone still need a shelf: a rated book you haven't marked counts as read.
        if (statusId == null && switches.status && rating != null && desired.status != ReadingStatus.UNREAD) {
            statusId = HardcoverRules.READ
        }
        val progress = desired.percent?.takeIf { switches.progress && statusId == HardcoverRules.READING }
            ?.let { if (match.audio) HardcoverRules.secondsAt(it, match.audioSeconds) else HardcoverRules.pagesAt(it, match.pages) }
        return HardcoverPushed(
            statusId = statusId,
            rating = if (switches.ratings) rating else null,
            review = if (switches.ratings && desired.ownsReview) desired.review?.takeIf { it.isNotBlank() } else null,
            progress = progress,
            ratingSent = desired.ownsRating,
            reviewSent = desired.ownsReview,
            spoilers = desired.spoilers.takeIf { desired.ownsReview },
        )
    }

    fun sameAs(target: HardcoverPushed, pushed: HardcoverPushed, switches: HardcoverSwitches): Boolean =
        (!switches.status || target.statusId == pushed.statusId) &&
            (!switches.ratings || (sameRating(target, pushed) && sameReview(target, pushed))) &&
            (!switches.progress || target.progress == pushed.progress)

    private fun sameRating(target: HardcoverPushed, pushed: HardcoverPushed) =
        !target.ratingSent || (pushed.ratingSent && target.rating == pushed.rating)

    private fun sameReview(target: HardcoverPushed, pushed: HardcoverPushed) =
        !target.reviewSent || (pushed.reviewSent && target.review == pushed.review &&
            (target.spoilers == null || target.spoilers == pushed.spoilers))

    fun plan(
        target: HardcoverPushed,
        current: HardcoverUserBook?,
        match: HardcoverMatch,
        switches: HardcoverSwitches,
        today: LocalDate,
    ): HardcoverWrites {
        val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>()
        if (switches.status && target.statusId != null && target.statusId != current?.statusId) {
            fields["status_id"] = JsonPrimitive(target.statusId)
        }
        // issue #583 — a server that keeps no stars or no reviews leaves Hardcover's as they are.
        if (switches.ratings && target.ratingSent && !HardcoverRules.ratingAgrees(target.rating, current?.rating)) {
            fields["rating"] = target.rating?.let { JsonPrimitive(it) } ?: JsonNull
        }
        if (switches.ratings && target.reviewSent) {
            val currentReview = current?.reviewRaw?.takeIf { it.isNotBlank() }
            if (target.review?.trim() != currentReview?.trim()) {
                if (target.review != null) {
                    fields["review_markdown"] = JsonPrimitive(target.review)
                    fields["review_has_spoilers"] = JsonPrimitive(target.spoilers ?: current?.reviewHasSpoilers ?: false)
                    fields["reviewed_at"] = JsonPrimitive(today.toString())
                } else if (current != null) {
                    fields["review_markdown"] = JsonNull
                    fields["review_slate"] = JsonNull
                }
            } else if (target.review != null && target.spoilers != null && target.spoilers != (current?.reviewHasSpoilers ?: false)) {
                fields["review_has_spoilers"] = JsonPrimitive(target.spoilers)
            }
        }
        // Hardcover marks a book Read when it gets a rating alone; saying the status in the same
        // write keeps a book you're still reading (or paused, or want to read) where it is.
        if ("rating" in fields && switches.status && target.statusId != null) {
            fields["status_id"] = JsonPrimitive(target.statusId)
        }
        if (current == null && fields.isEmpty()) {
            return HardcoverWrites(JsonObject(emptyMap()), null, null)
        }
        if (current == null && match.editionId != null) fields["edition_id"] = JsonPrimitive(match.editionId)

        var updateRead: Pair<Int, JsonObject>? = null
        var insertRead: JsonObject? = null
        if (switches.progress || switches.status) {
            val latest = current?.reads?.firstOrNull()
            val open = latest?.takeIf { it.finishedAt == null }
            val progressField = if (match.audio) "progress_seconds" else "progress_pages"
            when (target.statusId) {
                HardcoverRules.READING -> if (switches.progress && target.progress != null) {
                    val currentProgress = if (match.audio) open?.progressSeconds else open?.progressPages
                    if (open == null) {
                        insertRead = buildJsonObject {
                            put("started_at", today.toString())
                            put(progressField, target.progress)
                            match.editionId?.let { put("edition_id", it) }
                        }
                    } else if (currentProgress != target.progress) {
                        updateRead = open.id to buildJsonObject {
                            open.startedAt?.let { put("started_at", it) }
                            put(progressField, target.progress)
                            (open.editionId ?: match.editionId)?.let { put("edition_id", it) }
                        }
                    }
                }
                HardcoverRules.READ -> if (switches.status && current?.statusId != HardcoverRules.READ) {
                    if (open != null) {
                        updateRead = open.id to buildJsonObject {
                            open.startedAt?.let { put("started_at", it) }
                            put("finished_at", today.toString())
                            val full = if (match.audio) match.audioSeconds else match.pages
                            full?.let { put(progressField, it) }
                            (open.editionId ?: match.editionId)?.let { put("edition_id", it) }
                        }
                    } else if (latest == null) {
                        insertRead = buildJsonObject {
                            put("finished_at", today.toString())
                            match.editionId?.let { put("edition_id", it) }
                        }
                    }
                }
            }
        }
        return HardcoverWrites(JsonObject(fields), updateRead, insertRead)
    }
}
