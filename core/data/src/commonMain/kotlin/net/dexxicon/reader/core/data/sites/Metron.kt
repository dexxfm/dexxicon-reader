package net.dexxicon.reader.core.data.sites

import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CatalogRepository
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.serverapi.metron.Metron
import net.dexxicon.reader.core.serverapi.metron.MetronApi
import net.dexxicon.reader.core.serverapi.metron.MtCollectionItem
import net.dexxicon.reader.core.serverapi.metron.MtIssueSummary
import net.dexxicon.reader.core.serverapi.metron.MtReadingList

/** What was last sent to Metron for an issue. */
@Serializable
data class MetronPushed(val read: Boolean = false, val rating: Int? = null)

/** The one write a push makes. */
internal sealed interface MetronWrite {
    /** Mark read today (with stars, when there are any); adds it to the collection. */
    data class Scrobble(val rating: Int?) : MetronWrite
    data class Rate(val itemId: Int, val rating: Int) : MetronWrite
    data object None : MetronWrite
}

/**
 * issue #587 — the pure part of a Metron push. Metron's only writes for your reading are
 * "mark read" (scrobble, which also takes stars) and changing an item's stars, and stars
 * belong to items in your collection — so stars on an issue you haven't finished wait until
 * you do. An issue already read isn't marked read again.
 */
internal object MetronPlan {
    fun target(status: ReadingStatus?, stars: Double?, readOn: Boolean, ratingsOn: Boolean) = MetronPushed(
        read = readOn && status == ReadingStatus.READ,
        rating = if (ratingsOn) SiteRules.metronRating(stars) else null,
    )

    fun write(target: MetronPushed, current: MtCollectionItem?): MetronWrite = when {
        target.read && current?.read != true -> MetronWrite.Scrobble(target.rating)
        target.rating != null && current != null && current.rating != target.rating -> MetronWrite.Rate(current.id, target.rating)
        else -> MetronWrite.None
    }

    /** The end-of-book card's line: "Read on 7 Dec · 4 stars · added to your collection". */
    fun endLine(target: MetronPushed, today: LocalDate): String = listOfNotNull(
        if (target.read) "Read on ${today.day} ${MONTHS[today.month.ordinal]}" else null,
        target.rating?.let { if (it == 1) "1 star" else "$it stars" },
        if (target.read) "added to your collection" else null,
    ).joinToString(" · ").ifEmpty { "Nothing new to send" }

    /** Monday of [today]'s week, and the Sunday [weeks] weeks on. */
    fun weekSpan(today: LocalDate, weeks: Int): Pair<LocalDate, LocalDate> {
        val monday = today.minus(today.dayOfWeek.ordinal - DayOfWeek.MONDAY.ordinal, DateTimeUnit.DAY)
        return monday to monday.plus(7 * weeks - 1, DateTimeUnit.DAY)
    }

    /** "Out Wed 10 Dec" for an issue not out yet; null once it is. */
    fun outLine(storeDate: String?, today: LocalDate): String? {
        val date = storeDate?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: return null
        if (date <= today) return null
        return "Out ${DAYS[date.dayOfWeek.ordinal]} ${date.day} ${MONTHS[date.month.ordinal]}"
    }

    private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
}

/** The Metron part of a comic issue's details. */
data class MetronIssuePanel(
    /** "read on 2 Dec, 4 stars"; null when it isn't in your collection. */
    val yours: String?,
    val inCollection: Boolean,
    val seriesId: Int?,
    val seriesName: String?,
    val onPullList: Boolean,
    /** "#11 out Wed 10 Dec". */
    val nextOut: String?,
    val missing: List<String>,
    val url: String,
)

/** Library › Collections › Metron. */
data class MetronLists(
    val pullSeries: Int,
    val outThisWeek: Int,
    val wishItems: Int,
    val wishFound: Int,
    val collection: String?,
    val readingLists: List<MtReadingList>,
)

/**
 * issue #587 — Metron: finished comic issues are marked read there with your stars; issue
 * details show your read date, pull list and missing issues; Collections shows your pull list,
 * wish list, collection and reading lists; Home can show what's out this week.
 *
 * Issues are matched by Comic Vine id when Comic Vine has found the issue (Metron keeps those
 * ids), else by series name and number.
 */
class MetronSync(
    private val api: MetronApi,
    private val account: KeyAccount,
    private val matches: SiteMatches,
    private val comicVineMatch: suspend (serverId: String, bookId: String) -> Int?,
    private val serverRepository: ServerRepository,
    private val catalogRepository: CatalogRepository,
    private val scope: CoroutineScope,
    private val now: () -> Long,
) : SiteListener {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val keep = mutableMapOf<String, Pair<Long, Any?>>()

    private suspend fun connected() = account.isConnected() && !account.rejected.value

    override fun onStatus(copies: List<Pair<String, String>>, status: ReadingStatus) = copies.distinct().forEach { (s, b) ->
        scope.launch(SiteBackground) { push(s, b) { st, stars -> status to stars } }
    }

    override fun onRating(copies: List<Pair<String, String>>, rating: Int) = copies.distinct().forEach { (s, b) ->
        scope.launch(SiteBackground) { push(s, b) { st, _ -> st to rating.toDouble() } }
    }

    override suspend fun endPreview(serverId: String, detail: BookDetail): SiteEndPreview? {
        if (!connected()) return null
        val readOn = account.store.switch(SiteSwitch.STATUS).first()
        val ratingsOn = account.store.switch(SiteSwitch.RATINGS).first()
        if (!readOn && !ratingsOn) return null
        serverRepository.get(serverId)?.takeIf { it.enabled } ?: return null
        if (!SiteRules.isComicCandidate(detail.summary)) return null
        val match = try {
            matchFor(serverId, detail)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        val issueId = match.id ?: return SiteEndPreview(ReadingSite.METRON, found = false)
        val today = today()
        return SiteEndPreview(
            site = ReadingSite.METRON,
            found = true,
            line = { stars ->
                MetronPlan.endLine(MetronPlan.target(ReadingStatus.READ, (stars ?: detail.rating)?.toDouble(), readOn, ratingsOn), today)
            },
            webUrl = Metron.issueUrl(issueId),
        )
    }

    override fun onEnd(serverId: String, detail: BookDetail, rating: Int?) {
        scope.launch(SiteBackground) {
            push(serverId, detail.summary.id, detail) { _, stars -> ReadingStatus.READ to (rating?.toDouble() ?: stars) }
        }
    }

    suspend fun onDetails(serverId: String, detail: BookDetail) {
        push(serverId, detail.summary.id, detail) { st, stars -> st to stars }
    }

    fun pushNow(serverId: String, bookId: String) {
        scope.launch(SiteBackground) { push(serverId, bookId) { st, stars -> st to stars } }
    }

    internal suspend fun push(
        serverId: String,
        bookId: String,
        known: BookDetail? = null,
        change: (ReadingStatus?, Double?) -> Pair<ReadingStatus?, Double?>,
    ): Boolean = try {
        pushOne(serverId, bookId, known, change)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w("MetronSync", "push failed: ${e.message}")
        false
    }

    private suspend fun pushOne(
        serverId: String,
        bookId: String,
        known: BookDetail?,
        change: (ReadingStatus?, Double?) -> Pair<ReadingStatus?, Double?>,
    ): Boolean {
        if (!connected()) return false
        val readOn = account.store.switch(SiteSwitch.STATUS).first()
        val ratingsOn = account.store.switch(SiteSwitch.RATINGS).first()
        if (!readOn && !ratingsOn) return false
        serverRepository.get(serverId)?.takeIf { it.enabled } ?: return false
        val detail = known ?: when (val o = catalogRepository.detail(serverId, bookId)) {
            is Outcome.Success -> o.value
            is Outcome.Failure -> return false
        }
        if (!SiteRules.isComicCandidate(detail.summary)) return false
        val (status, stars) = change(detail.readingStatus, detail.rating?.toDouble())
        val target = MetronPlan.target(status, stars, readOn, ratingsOn)
        if (!target.read && target.rating == null) return false
        val key = SiteMatches.key(serverId, bookId)
        val pushed = matches.pushed(key)?.let { runCatching { json.decodeFromString<MetronPushed>(it) }.getOrNull() }
        if (pushed == target) return false
        val match = matchFor(serverId, detail)
        val issueId = match.id ?: return false
        val current = account.call { api.collectionItemFor(it, issueId, match.runId) }
        when (val w = MetronPlan.write(target, current)) {
            is MetronWrite.Scrobble -> account.call { api.scrobble(it, issueId, today().toString(), w.rating) }
            is MetronWrite.Rate -> account.call { api.setRating(it, w.itemId, w.rating) }
            MetronWrite.None -> {}
        }
        matches.setPushed(key, json.encodeToString(MetronPushed.serializer(), target))
        lock.withLock { keep.remove("panel:$key") }
        return true
    }

    /** The Metron issue that is [detail]: by Comic Vine id first, then series and number. */
    suspend fun matchFor(serverId: String, detail: BookDetail): SiteMatch {
        val key = SiteMatches.key(serverId, detail.summary.id)
        matches.fresh(key)?.let { return it }
        val book = detail.summary
        val series = SiteRules.seriesName(book)
        val number = SiteRules.issueNumberOf(book.title, book.seriesIndex)
        val year = SiteRules.yearOf(book.series) ?: SiteRules.yearOf(book.title)
        val cvId = runCatching { comicVineMatch(serverId, book.id) }.getOrNull()
        var hit: MtIssueSummary? = cvId?.let { id -> account.call { api.findIssues(it, cvId = id) }.firstOrNull() }
        if (hit == null && series.isNotBlank() && number != null) {
            hit = SiteRules.bestIssue(series, number, year, account.call { api.findIssues(it, seriesName = series, number = number) })
        }
        val match = SiteMatch(
            id = hit?.id, siteTitle = hit?.let { "${it.series?.name.orEmpty()} #${it.number.orEmpty()}".trim() }, runId = hit?.series?.id,
            title = book.title, author = book.authors.firstOrNull(), serverName = serverRepository.get(serverId)?.displayName,
            serverId = serverId, bookId = book.id, coverUrl = book.coverUrl,
        )
        matches.save(key, match)
        return match
    }

    suspend fun issuePanel(serverId: String, detail: BookDetail): HardcoverLoad<MetronIssuePanel?> {
        if (!connected() || !SiteRules.isComicCandidate(detail.summary)) return HardcoverLoad.Ready(null)
        val key = SiteMatches.key(serverId, detail.summary.id)
        cachedOf<MetronIssuePanel?>("panel:$key")?.let { return HardcoverLoad.Ready(it.value) }
        return attempt {
            val match = matchFor(serverId, detail)
            val issueId = match.id
            val panel = if (issueId == null) null else coroutineScope {
                val seriesId = match.runId
                // issue #593 — your issues of this series: Metron calls every issue "missing" from
                // a series you collect none of, so missing ones show only once you collect some.
                val owned = async {
                    if (seriesId == null) listOfNotNull(account.call { api.collectionItemFor(it, issueId) })
                    else account.call { api.collectionForSeries(it, seriesId) }
                }
                val pullSeries = async { pullSeries() }
                val upcoming = async { upcoming(weeks = 2) }
                val collected = owned.await()
                val missing = if (seriesId == null || collected.isEmpty()) emptyList() else account.call { api.missingIssues(it, seriesId) }
                val mine = collected.firstOrNull { it.issueId == issueId }
                val onPull = seriesId != null && pullSeries.await().any { it.id == seriesId }
                val today = today()
                MetronIssuePanel(
                    yours = mine?.let { m ->
                        listOfNotNull(
                            if (m.read) "read" + (m.dateRead?.let { " on ${shortDate(it)}" } ?: "") else "in your collection, not read",
                            m.rating?.let { "$it ${if (it == 1) "star" else "stars"}" },
                        ).joinToString(", ")
                    },
                    inCollection = mine != null,
                    seriesId = seriesId,
                    seriesName = match.siteTitle?.substringBeforeLast(" #"),
                    onPullList = onPull,
                    nextOut = upcoming.await().firstOrNull { it.series?.id == seriesId }?.let { i ->
                        listOfNotNull(i.number?.let { "#$it" }, MetronPlan.outLine(i.storeDate, today)?.replaceFirstChar { it.lowercase() }).joinToString(" ")
                    },
                    missing = missing.take(6).mapNotNull { it.number?.let { n -> "#$n" } },
                    url = Metron.issueUrl(issueId),
                )
            }
            remember("panel:$key", panel)
            panel
        }
    }

    /** Find on Not found on Metron: issues of series named like [text], with the book's number. */
    suspend fun search(key: String, text: String): HardcoverLoad<List<SiteCandidate>> = attempt {
        account.caller.retryNow()
        val number = matches.cached(key)?.title?.let { SiteRules.issueNumberOf(it, null) }
        account.call { api.findIssues(it, seriesName = text.trim(), number = number) }.take(20).map { i ->
            SiteCandidate(
                i.id, listOfNotNull(i.series?.name, i.number?.let { "#$it" }).joinToString(" "),
                listOfNotNull(i.coverDate?.take(4), i.series?.yearBegan?.let { "series from $it" }).joinToString(" · "), i.coverUrl, i.series?.id,
            )
        }
    }

    /** "This one" from Find. [SiteCandidate.volumes] carries the series id here. */
    suspend fun pick(key: String, candidate: SiteCandidate) {
        matches.pick(key, candidate.id, candidate.title, runId = candidate.volumes)
        lock.withLock { keep.remove("panel:$key") }
        matches.cached(key)?.let { m -> if (m.serverId != null && m.bookId != null) pushNow(m.serverId, m.bookId) }
    }

    /** Library › Collections › Metron; null when off or not connected. */
    suspend fun lists(): HardcoverLoad<MetronLists?> {
        if (!connected() || !account.store.switch(SiteSwitch.IN_COLLECTIONS).first()) return HardcoverLoad.Ready(null)
        return attempt {
            coroutineScope {
                val series = async { pullSeries() }
                val thisWeek = async { upcoming(weeks = 1) }
                val wish = async { wishList() }
                val stats = async { runCatching { account.call { api.collectionStats(it) } }.getOrNull() }
                val owner = account.profile.value?.name
                val lists = async { if (owner.isNullOrBlank()) emptyList() else account.call { api.readingLists(it, owner = owner) } }
                val w = wish.await()
                MetronLists(
                    pullSeries = series.await().size,
                    outThisWeek = thisWeek.await().size,
                    wishItems = w.size,
                    wishFound = w.count { it.status.equals("Found", ignoreCase = true) },
                    collection = stats.await()?.let { "${it.totalItems} issues · ${it.read} read" },
                    readingLists = lists.await(),
                )
            }
        }
    }

    /** The pull list grid: out this week and next. */
    suspend fun pullItems(): HardcoverLoad<List<SiteItem>> = attempt { items(upcoming(weeks = 2)) }

    /** Home's New this week: pull list issues out this week; empty when off. */
    suspend fun newThisWeek(): HardcoverLoad<List<SiteItem>> {
        if (!connected() || !account.store.switch(SiteSwitch.NEW_THIS_WEEK).first()) return HardcoverLoad.Ready(emptyList())
        return attempt { items(upcoming(weeks = 1)) }
    }

    suspend fun wishItems(): HardcoverLoad<List<SiteItem>> = attempt { items(wishList().map { it.issue }) }

    suspend fun readingListItems(listId: Int): HardcoverLoad<List<SiteItem>> =
        attempt { items(account.call { api.readingListItems(it, listId) }.sortedBy { it.order }.map { it.issue }) }

    suspend fun setPullList(seriesId: Int, on: Boolean): Result<Unit> = runCatching {
        account.call { if (on) api.addToPullList(it, seriesId) else api.removeFromPullList(it, seriesId) }
        lock.withLock { keep.clear() }
    }

    suspend fun addToWishList(issueId: Int): Result<Unit> = runCatching {
        account.call { api.addToWishList(it, issueId) }
        lock.withLock { keep.clear() }
    }

    private suspend fun items(issues: List<MtIssueSummary>): List<SiteItem> {
        val links = links()
        val today = today()
        return issues.map { i ->
            val title = listOfNotNull(i.series?.name?.replace(Regex("""\s*\(\d{4}\)$"""), ""), i.number?.let { "#$it" }).joinToString(" ")
            SiteItem(i.id, title.ifBlank { "Issue" }, i.coverUrl, MetronPlan.outLine(i.storeDate, today), links[i.id], Metron.issueUrl(i.id))
        }
    }

    /**
     * issue #594 — Metron makes your pull list or wish list the first time its contents are
     * asked for, so the app asks whether you have one first and treats none as empty. Adding a
     * series or an issue yourself is what makes one.
     */
    private suspend fun hasPullList(): Boolean = cachedOf<Boolean>("has:pull")?.value
        ?: account.call { api.hasPullList(it) }.also { remember("has:pull", it) }

    private suspend fun hasWishList(): Boolean = cachedOf<Boolean>("has:wish")?.value
        ?: account.call { api.hasWishList(it) }.also { remember("has:wish", it) }

    private suspend fun pullSeries(): List<net.dexxicon.reader.core.serverapi.metron.MtSeriesRef> {
        cachedOf<List<net.dexxicon.reader.core.serverapi.metron.MtSeriesRef>>("pull")?.let { return it.value }
        if (!hasPullList()) return emptyList()
        return account.call { api.pullListSeries(it) }.also { remember("pull", it) }
    }

    private suspend fun wishList(): List<net.dexxicon.reader.core.serverapi.metron.MtWishItem> {
        cachedOf<List<net.dexxicon.reader.core.serverapi.metron.MtWishItem>>("wish")?.let { return it.value }
        if (!hasWishList()) return emptyList()
        return account.call { api.wishList(it) }.also { remember("wish", it) }
    }

    private suspend fun upcoming(weeks: Int): List<MtIssueSummary> {
        val (from, to) = MetronPlan.weekSpan(today(), weeks)
        val k = "upcoming:$weeks"
        cachedOf<List<MtIssueSummary>>(k)?.let { return it.value }
        if (!hasPullList()) return emptyList()
        return account.call { api.pullListIssues(it, from.toString(), to.toString()) }.also { remember(k, it) }
    }

    private class Kept<T>(val value: T)

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> cachedOf(key: String): Kept<T>? = lock.withLock {
        keep[key]?.takeIf { now() - it.first < KEEP_MILLIS }?.let { Kept(it.second as T) }
    }

    private suspend fun remember(key: String, value: Any?) = lock.withLock { keep[key] = now() to value }

    private suspend fun links(): Map<Int, SocialLibraryLink> {
        val names = serverRepository.servers.first().associate { it.id to it.displayName }
        return matches.byId().mapNotNull { (id, m) ->
            val serverId = m.serverId?.takeIf { it in names } ?: return@mapNotNull null
            id to SocialLibraryLink(serverId, names[serverId], bookId = m.bookId)
        }.toMap()
    }

    private fun today(): LocalDate = Instant.fromEpochMilliseconds(now()).toLocalDateTime(TimeZone.currentSystemDefault()).date

    private fun shortDate(iso: String): String {
        val d = runCatching { LocalDate.parse(iso.take(10)) }.getOrNull() ?: return iso.take(10)
        val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        return "${d.day} ${months[d.month.ordinal]}" + if (d.year != today().year) " ${d.year}" else ""
    }

    private suspend fun <T> attempt(block: suspend () -> T): HardcoverLoad<T> = try {
        HardcoverLoad.Ready(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        HardcoverLoad.Failed(SiteErrors.describe(e))
    }

    fun retryNow() = account.caller.retryNow()

    private companion object {
        const val KEEP_MILLIS = 5 * 60 * 1000L
    }
}
