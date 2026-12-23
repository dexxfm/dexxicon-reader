package net.dexxicon.reader.core.data.sites

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.data.ServerRepository
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.serverapi.comicvine.ComicVine
import net.dexxicon.reader.core.serverapi.comicvine.ComicVineApi
import net.dexxicon.reader.core.serverapi.comicvine.CvIssue
import net.dexxicon.reader.core.serverapi.comicvine.CvVolume

/** The Comic Vine part of a comic issue's details. */
data class CvIssuePanel(
    /** "part 3 of 8 in Night Tide"; null when the issue is in no arc. */
    val arcLine: String?,
    val arcId: Int?,
    val arcName: String? = null,
    val creators: List<String>,
    val characters: List<String>,
    val firstAppearances: List<String>,
    val hasStaffReview: Boolean,
    val url: String,
)

/** A story arc kept for Collections once one of your issues was found in it. */
@Serializable
data class CvArcRecord(val id: Int, val name: String, val issues: Int = 0, val onServers: Int = 0)

/**
 * issue #586 — what the app shows from Comic Vine: an issue's arc, creators, characters and
 * first appearances on its details, and the story arcs your comics are in, in reading order.
 * Comic Vine has nothing for your account, so nothing is sent to it. Its limit is 200 requests
 * an hour per resource, so matches, issues and arcs are all kept.
 */
class ComicVineInfo(
    private val api: ComicVineApi,
    private val account: KeyAccount,
    private val matches: SiteMatches,
    private val serverRepository: ServerRepository,
    private val now: () -> Long,
    private val keepMillis: Long = 60 * 60 * 1000L,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val issues = mutableMapOf<Int, Pair<Long, CvIssue>>()

    private suspend fun on(switch: String) = account.isConnected() && !account.rejected.value && account.store.switch(switch).first()

    /** The Comic Vine issue that is [detail], from the cache or found now; null id when none is. */
    suspend fun matchFor(serverId: String, detail: BookDetail): SiteMatch {
        val key = SiteMatches.key(serverId, detail.summary.id)
        matches.fresh(key)?.let { return it }
        val book = detail.summary
        val series = SiteRules.seriesName(book)
        val number = SiteRules.issueNumberOf(book.title, book.seriesIndex)
        val year = SiteRules.yearOf(book.series) ?: SiteRules.yearOf(book.title)
        val volume = if (series.isBlank()) null else SiteRules.bestVolume(series, year, account.call { api.volumesNamed(it, series) })
        val issue = if (volume == null || number == null) null else account.call { api.issuesOf(it, volume.id, number) }
            .firstOrNull { SiteRules.sameNumber(it.issueNumber, number) }
        val match = SiteMatch(
            id = issue?.id, siteTitle = issue?.let { "${volume?.name} #${it.issueNumber}" }, runId = volume?.id,
            title = book.title, author = book.authors.firstOrNull(), serverName = serverRepository.get(serverId)?.displayName,
            serverId = serverId, bookId = book.id, coverUrl = book.coverUrl,
        )
        matches.save(key, match)
        return match
    }

    suspend fun issuePanel(serverId: String, detail: BookDetail): HardcoverLoad<CvIssuePanel?> {
        if (!SiteRules.isComicCandidate(detail.summary) || !on(SiteSwitch.ISSUE_DETAILS)) return HardcoverLoad.Ready(null)
        return attempt {
            val id = matchFor(serverId, detail).id ?: return@attempt null
            val issue = issue(id)
            val arcRef = issue.storyArcs.firstOrNull()
            var arcLine: String? = null
            if (arcRef != null) {
                val arc = account.call { api.storyArc(it, arcRef.id) }
                val mine = matches.byId()
                val position = arc.issues.indexOfFirst { it.id == id }
                arcLine = if (position >= 0) "part ${position + 1} of ${arc.issues.size} in ${arc.name}" else "in ${arc.name}"
                saveArc(CvArcRecord(arc.id, arc.name, arc.issues.size, arc.issues.count { it.id in mine }))
            }
            CvIssuePanel(
                arcLine = arcLine,
                arcId = arcRef?.id,
                arcName = arcRef?.name,
                creators = issue.creators.map { c -> if (c.roles.isEmpty()) c.name else "${c.name} · ${c.roles.first()}" },
                characters = issue.characters.take(12),
                firstAppearances = issue.firstAppearances,
                hasStaffReview = issue.hasStaffReview,
                url = issue.summary.webUrl ?: ComicVine.WEB_URL,
            )
        }
    }

    /** Story arcs your comics were found in, for Collections; empty when that switch is off. */
    val arcs: Flow<List<CvArcRecord>> = account.store.records(ARC).map { raw ->
        raw.values.mapNotNull { runCatching { json.decodeFromString<CvArcRecord>(it) }.getOrNull() }.sortedWith(alphabetically { it.name })
    }

    suspend fun arcsShown(): Boolean = on(SiteSwitch.IN_COLLECTIONS)

    /** An arc in reading order: your issues open on their server, the rest on Comic Vine. */
    suspend fun arcItems(arcId: Int): HardcoverLoad<Pair<String?, List<SiteItem>>> = attempt {
        val arc = account.call { api.storyArc(it, arcId) }
        val mine = links()
        saveArc(CvArcRecord(arc.id, arc.name, arc.issues.size, arc.issues.count { it.id in mine }))
        arc.about to arc.issues.map { i ->
            val title = listOfNotNull(i.volumeName, i.issueNumber?.let { "#$it" }).joinToString(" ").ifBlank { i.name ?: "Issue" }
            SiteItem(i.id, title, i.coverUrl, i.coverDate?.take(4), mine[i.id], i.webUrl ?: ComicVine.WEB_URL)
        }
    }

    /** Find on Not found on Comic Vine: runs (volumes) named like [text]; the issue is picked by number. */
    suspend fun search(text: String): HardcoverLoad<List<SiteCandidate>> = attempt {
        account.caller.retryNow()
        account.call { api.searchVolumes(it, text.trim()) }.map { v ->
            SiteCandidate(v.id, v.name, listOfNotNull(v.startYear?.toString(), v.publisher, v.issueCount?.let { "$it issues" }).joinToString(" · "), v.coverUrl)
        }
    }

    /** "This one" from Find: the issue numbered like the book, in the run picked. */
    suspend fun pick(key: String, run: SiteCandidate): HardcoverLoad<Boolean> = attempt {
        val volume = CvVolume(run.id, run.title, null, null, null, null, null)
        val m = matches.cached(key) ?: return@attempt false
        val number = SiteRules.issueNumberOf(m.title, null)
        val issue = account.call { api.issuesOf(it, volume.id, number) }.firstOrNull { number == null || SiteRules.sameNumber(it.issueNumber, number) }
            ?: return@attempt false
        matches.pick(key, issue.id, "${volume.name} #${issue.issueNumber}", runId = volume.id)
        true
    }

    private suspend fun issue(id: Int): CvIssue {
        lock.withLock { issues[id]?.takeIf { now() - it.first < keepMillis }?.let { return it.second } }
        val fetched = account.call { api.issue(it, id) }
        lock.withLock { issues[id] = now() to fetched }
        return fetched
    }

    private suspend fun saveArc(arc: CvArcRecord) =
        account.store.setRecord(ARC, arc.id.toString(), json.encodeToString(CvArcRecord.serializer(), arc))

    private suspend fun links(): Map<Int, SocialLibraryLink> {
        val names = serverRepository.servers.first().associate { it.id to it.displayName }
        return matches.byId().mapNotNull { (id, m) ->
            val serverId = m.serverId?.takeIf { it in names } ?: return@mapNotNull null
            id to SocialLibraryLink(serverId, names[serverId], bookId = m.bookId)
        }.toMap()
    }

    private suspend fun <T> attempt(block: suspend () -> T): HardcoverLoad<T> = try {
        HardcoverLoad.Ready(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        HardcoverLoad.Failed(SiteErrors.describe(e))
    }

    fun retryNow() = account.caller.retryNow()

    companion object {
        const val ARC = "arc"
    }
}
