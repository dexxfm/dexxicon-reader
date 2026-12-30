package net.dexxicon.reader.core.data.sites

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.datastore.SiteStore
import net.dexxicon.reader.core.model.FormatCopy

/**
 * Which entry on a reading site a server book (or, for MyAnimeList, a server series) is. [id]
 * null means none was found: it's listed under Not found and doesn't sync.
 */
@Serializable
data class SiteMatch(
    val id: Int? = null,
    /** The site's own name for it, for the screens. */
    val siteTitle: String? = null,
    /** MyAnimeList: the series' volume count, to tell the last volume. */
    val volumes: Int? = null,
    /** Comic Vine: the volume (run) the issue is in, for story arcs and Find. */
    val runId: Int? = null,
    /** The server side, for Not found and for opening it from a site list. */
    val title: String = "",
    val author: String? = null,
    val serverName: String? = null,
    val serverId: String? = null,
    val bookId: String? = null,
    val coverUrl: String? = null,
    /** Picked by hand from Find: never searched again. */
    val manual: Boolean = false,
    val checkedAt: Long = 0,
)

/** One row of Not found on a site. */
data class SiteUnmatched(val key: String, val match: SiteMatch)

/**
 * issues #585, #586, #587 — a site's matches, kept in its [SiteStore] under "match", keyed by
 * whatever that site matches on (a server book, or a server series for MyAnimeList). A miss is
 * tried again after [retryMissAfterMillis]; a hand-picked match never is.
 */
class SiteMatches(
    private val store: SiteStore,
    private val now: () -> Long,
    private val retryMissAfterMillis: Long = 7L * 24 * 60 * 60 * 1000,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val all: Flow<Map<String, SiteMatch>> = store.records(KIND).map { raw -> raw.mapNotNull { (k, v) -> decode(v)?.let { k to it } }.toMap() }

    val unmatched: Flow<List<SiteUnmatched>> = all.map { matches ->
        matches.filter { it.value.id == null }.map { SiteUnmatched(it.key, it.value) }.sortedWith(alphabetically { it.match.title })
    }

    suspend fun cached(key: String): SiteMatch? = store.record(KIND, key)?.let(::decode)

    /** The kept match when it's still good; null when it should be looked for again. */
    suspend fun fresh(key: String): SiteMatch? = cached(key)?.takeIf { it.id != null || it.manual || now() - it.checkedAt < retryMissAfterMillis }

    suspend fun save(key: String, match: SiteMatch) = store.setRecord(KIND, key, encode(match.copy(checkedAt = now())))

    /** "This one" from Find: the user's pick, kept for good. */
    suspend fun pick(key: String, id: Int, siteTitle: String?, volumes: Int? = null, runId: Int? = null) {
        val previous = cached(key) ?: SiteMatch()
        save(key, previous.copy(id = id, siteTitle = siteTitle, volumes = volumes ?: previous.volumes, runId = runId ?: previous.runId, manual = true))
        store.setRecord(PUSHED, key, null)
    }

    /** Site id → the first server book matched to it. */
    suspend fun byId(): Map<Int, SiteMatch> = buildMap {
        all.first().values.forEach { m -> val id = m.id ?: return@forEach; if (id !in this) put(id, m) }
    }

    suspend fun pushed(key: String): String? = store.record(PUSHED, key)

    suspend fun setPushed(key: String, value: String?) = store.setRecord(PUSHED, key, value)

    private fun decode(raw: String): SiteMatch? = runCatching { json.decodeFromString<SiteMatch>(raw) }.getOrNull()

    private fun encode(m: SiteMatch) = json.encodeToString(SiteMatch.serializer(), m)

    companion object {
        const val KIND = "match"
        const val PUSHED = "pushed"

        /** issue #932 — a book's formats are one book to the reading sites. */
        fun key(serverId: String, id: String) = "$serverId::${FormatCopy.wholeId(id)}"
    }
}
