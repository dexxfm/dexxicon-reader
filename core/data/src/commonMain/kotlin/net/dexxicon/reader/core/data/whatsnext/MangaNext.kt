package net.dexxicon.reader.core.data.whatsnext

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import net.dexxicon.reader.core.data.sites.AniListAccount
import net.dexxicon.reader.core.data.sites.AniListPlan
import net.dexxicon.reader.core.data.sites.AniListSync
import net.dexxicon.reader.core.data.sites.MalAccount
import net.dexxicon.reader.core.data.sites.MalSync
import net.dexxicon.reader.core.data.sites.SiteCaller
import net.dexxicon.reader.core.data.sites.SiteErrors
import net.dexxicon.reader.core.data.sites.SiteMatches
import net.dexxicon.reader.core.data.sites.SiteRules
import net.dexxicon.reader.core.data.social.SocialLibraryLink
import net.dexxicon.reader.core.datastore.MangaSource
import net.dexxicon.reader.core.datastore.WhatsNextShelf
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.anilist.AniListCredit
import net.dexxicon.reader.core.serverapi.anilist.AniListNextApi
import net.dexxicon.reader.core.serverapi.anilist.AniListNextMedia
import net.dexxicon.reader.core.serverapi.anilist.AniListStatus
import net.dexxicon.reader.core.serverapi.anilist.AniListTag
import net.dexxicon.reader.core.serverapi.anilist.AniListUserApi
import net.dexxicon.reader.core.serverapi.mal.MalApi
import net.dexxicon.reader.core.serverapi.mal.MalManga
import net.dexxicon.reader.core.serverapi.mal.MalOAuth

/** issue #608 — one manga suggested by MyAnimeList, AniList or both. Votes are 0 where a site didn't suggest it. */
data class MangaPick(
    val malId: Int?,
    val aniListId: Int?,
    val title: String,
    val coverUrl: String?,
    val author: String?,
    val novel: Boolean,
    val malVotes: Int = 0,
    val aniListVotes: Int = 0,
    val webUrl: String,
    val read: Boolean = false,
)

/** issue #608 — the finished manga found on MyAnimeList, AniList or both. */
data class MangaFound(val malId: Int?, val aniListId: Int?)

/**
 * issue #608 — the pure parts of manga What's next: merging the two sites' recommendations
 * (owner, 8 Dec 2026: Combined by default, or Best match, or one site), the genre shelf's genre
 * and tag, and the writer and artist from AniList's credits. Checked live against Berserk and
 * Fullmetal Alchemist on 8 Dec 2026.
 */
object MangaNextRules {

    /** Genres most manga have, which say little on their own. */
    private val BROAD = setOf("action", "adventure", "comedy", "drama")

    /** Credits that count as making the manga (not assisting, translating or editing it). */
    private val MAKING = setOf("story & art", "story", "art", "original story", "original creator", "original work")
    private val WRITING = setOf("story & art", "story", "original story", "original creator", "original work")

    fun isNovel(malMediaType: String?): Boolean = malMediaType == "novel" || malMediaType == "light_novel"

    fun isNovelFormat(aniListFormat: String?): Boolean = aniListFormat == "NOVEL"

    /** "Story & Art (vols 1-41)" is "Story & Art". */
    fun baseRole(role: String): String = role.substringBefore('(').trim()

    /**
     * The two sites' suggestions as one list, as [source] says:
     *  - Combined: each series once, those both sites suggest first, then by votes on both;
     *  - Best match: only the site with more votes in all for this series;
     *  - one site only.
     */
    fun combine(mal: List<MangaPick>, aniList: List<MangaPick>, source: MangaSource): List<MangaPick> = when (source) {
        MangaSource.MYANIMELIST -> mal.sortedByDescending { it.malVotes }
        MangaSource.ANILIST -> aniList.sortedByDescending { it.aniListVotes }
        MangaSource.BEST_MATCH ->
            if (mal.isNotEmpty() && mal.sumOf { it.malVotes } >= aniList.sumOf { it.aniListVotes }) {
                mal.sortedByDescending { it.malVotes }
            } else {
                aniList.sortedByDescending { it.aniListVotes }
            }
        MangaSource.COMBINED -> {
            val byMal = aniList.filter { it.malId != null }.associateBy { it.malId }
            val merged = mal.map { m ->
                val a = byMal[m.malId] ?: return@map m
                m.copy(aniListId = a.aniListId, aniListVotes = a.aniListVotes, coverUrl = m.coverUrl ?: a.coverUrl, author = m.author ?: a.author, read = m.read || a.read)
            }
            val malIds = mal.mapNotNull { it.malId }.toSet()
            val rest = aniList.filter { it.malId == null || it.malId !in malIds }
            (merged + rest).sortedWith(
                compareByDescending<MangaPick> { it.malVotes > 0 && it.aniListVotes > 0 }.thenByDescending { it.malVotes + it.aniListVotes },
            )
        }
    }

    /** "MyAnimeList + AniList", "MyAnimeList", "AniList": where Like this came from. */
    fun sourceLabel(picks: List<MangaPick>): String {
        val mal = picks.any { it.malVotes > 0 }
        val al = picks.any { it.aniListVotes > 0 }
        return when {
            mal && al -> "MyAnimeList + AniList"
            mal -> "MyAnimeList"
            else -> "AniList"
        }
    }

    /** A pick's line: "MAL · AniList", "MyAnimeList", "AniList". */
    fun pickNote(pick: MangaPick): String = when {
        pick.malVotes > 0 && pick.aniListVotes > 0 -> "MAL · AniList"
        pick.malVotes > 0 -> "MyAnimeList"
        else -> "AniList"
    }

    /**
     * The genre shelf's genre and tag: the first genre that isn't one most manga have, and the
     * best-fitting tag that isn't a spoiler, a readership (Seinen) or about the cast. A genre
     * alone is too broad (Action brings One Piece); with the tag it's close.
     */
    fun genreAndTag(genres: List<String>, tags: List<AniListTag>): Pair<String, String?>? {
        val genre = genres.firstOrNull { it.lowercase() !in BROAD } ?: genres.firstOrNull() ?: return null
        val tag = tags.filter { t ->
            !t.spoiler && t.rank >= MIN_TAG_RANK && t.category != "Demographic" && t.category?.startsWith("Cast") != true
        }.maxByOrNull { it.rank }?.name
        return genre to tag
    }

    /** "Fantasy · Tragedy", for "More Fantasy · Tragedy". */
    fun genreTitle(genre: String, tag: String?): String = if (tag != null) "$genre · $tag" else genre

    /** Who wrote it: the first credit for the story. */
    fun writer(staff: List<AniListCredit>): AniListCredit? = staff.firstOrNull { baseRole(it.role).lowercase() in WRITING }

    /** Who drew it, when that's someone other than the writer; null when the writer drew it too. */
    fun artist(staff: List<AniListCredit>): AniListCredit? {
        val writer = writer(staff)
        return staff.firstOrNull { baseRole(it.role).equals("Art", ignoreCase = true) && it.name != writer?.name }
    }

    /** [credit]'s other manga they made, without [selfId] or one-shots, with their role as the note. */
    fun works(credit: AniListCredit, selfId: Int): List<Pair<AniListNextMedia, String>> =
        credit.works.filter { (media, role) ->
            media.id != selfId && media.format != "ONE_SHOT" && baseRole(role).lowercase() in MAKING
        }.distinctBy { it.first.id }.map { (media, role) -> media to baseRole(role) }

    /**
     * The row after the volumes on your servers: "Volume 14 and on" while the count isn't
     * known, else "Volumes 14 to 42" or "Volume 42"; null when [next] is past the last.
     */
    fun restTitle(next: Int, volumes: Int?): String? = when {
        volumes == null -> "Volume $next and on"
        next > volumes -> null
        next == volumes -> "Volume $next"
        else -> "Volumes $next to $volumes"
    }

    /** The rest row's line: "Not on your servers · still coming out, says AniList". */
    fun restNote(releasing: Boolean, site: String): String =
        if (releasing) "Not on your servers · still coming out, says $site" else "Not on your servers · on $site"

    /** [picks] kept to the finished manga's kind: novels after a novel, manga after manga. */
    fun sameKind(picks: List<MangaPick>, novel: Boolean): List<MangaPick> = picks.filter { it.novel == novel }

    /** [picks] less any series already on [earlier] (the Like shelf), matched by either site's id. */
    fun notOn(picks: List<MangaPick>, earlier: List<MangaPick>): List<MangaPick> {
        val mal = earlier.mapNotNull { it.malId }.toSet()
        val aniList = earlier.mapNotNull { it.aniListId }.toSet()
        return picks.filterNot { (it.malId != null && it.malId in mal) || (it.aniListId != null && it.aniListId in aniList) }
    }

    private const val MIN_TAG_RANK = 60
}

/** issue #608 — the manga shelves for What's next, before they're marked and arranged. */
data class MangaShelves(
    val books: Map<WhatsNextShelf, List<NextBook>>,
    /** "Volume 14 and on", after the volumes on your servers. */
    val rest: NextBook?,
    val similarSource: String,
    val genreTitle: String?,
    val writer: String?,
    val artist: String?,
    val error: String?,
)

/**
 * issue #608 — What's next after a manga: the finished series found on MyAnimeList or AniList
 * (from your saved matches, else by search), then their recommendations combined, AniList's
 * genre and top tag, and the writer's and artist's other manga. Both sites answer without
 * signing in; a site you're signed in to also says which suggestions you've read. Nothing is
 * sent to either site.
 */
class MangaNext(
    private val malApi: MalApi,
    private val malAccount: MalAccount,
    private val malSync: MalSync,
    private val malMatches: SiteMatches,
    private val aniList: AniListNextApi,
    private val aniListUser: AniListUserApi,
    private val aniListAccount: AniListAccount,
    private val aniListSync: AniListSync,
    private val aniListMatches: SiteMatches,
    /** For AniList without signing in (AniListAccount's own caller needs a sign-in). */
    private val aniListCaller: SiteCaller,
) {
    private suspend fun malOn() = malAccount.isConnected() && !malAccount.expired.value

    /** The finished book's series on MyAnimeList or AniList, or null when it isn't a manga there. */
    suspend fun find(serverId: String, serverName: String?, serverType: ServerType?, detail: BookDetail): MangaFound? {
        if (!SiteRules.isMangaCandidate(serverType, detail.summary)) return null
        val series = SiteRules.seriesName(detail.summary)
        val key = MalSync.seriesKey(serverId, series)
        var malId = malMatches.cached(key)?.id
        var aniListId = aniListMatches.cached(key)?.id
        if (malId == null && aniListId == null) {
            if (malOn()) malId = malSync.matchFor(key, series, serverName, serverId, detail).id
            if (aniListAccount.usable()) aniListId = aniListSync.matchFor(key, series, serverName, serverId, detail).id
        }
        if (malId == null && aniListId == null && series.length >= 3) {
            // Neither site signed in, or not matched yet: AniList's public search, kept nowhere.
            val hit = AniListPlan.best(series, detail.summary.authors, aniListCaller.call { aniListUser.search(null, series.take(64), 10) })
            malId = hit?.idMal
            aniListId = hit?.id
        }
        if (aniListId == null && malId != null) aniListId = aniListCaller.call { aniListUser.mangaByMalId(null, malId) }?.id
        return if (malId == null && aniListId == null) null else MangaFound(malId, aniListId)
    }

    suspend fun load(
        found: MangaFound,
        detail: BookDetail,
        shown: Set<WhatsNextShelf>,
        source: MangaSource,
        sameKind: Boolean,
        perShelf: Int,
        lastOnServers: Int?,
        names: Map<String, String?>,
    ): MangaShelves = coroutineScope {
        var error: String? = null
        val fail: (Throwable) -> Unit = { e -> if (error == null) error = SiteErrors.describe(e) }
        val aniListOn = aniListAccount.usable()
        val about = async {
            val id = found.aniListId ?: return@async null
            attempt(fail) { if (aniListOn) aniListAccount.call { aniList.about(it, id) } else aniListCaller.call { aniList.about(null, id) } }
        }
        val mal = async {
            val id = found.malId ?: return@async null
            if (source == MangaSource.ANILIST && found.aniListId != null) return@async null
            if (WhatsNextShelf.SIMILAR !in shown && WhatsNextShelf.SERIES !in shown) return@async null
            attempt(fail) { if (malOn()) malAccount.call { malApi.recommendations(it, id) } else malAccount.caller.call { malApi.recommendations(null, id) } }
        }
        val known = about.await()
        val malKnown = mal.await()
        val novel = known?.media?.format?.let(MangaNextRules::isNovelFormat) ?: MangaNextRules.isNovel(malKnown?.manga?.mediaType)
        val links = links(names)
        val selfAniList = found.aniListId
        val selfMal = found.malId

        fun keep(picks: List<MangaPick>) = (if (sameKind) MangaNextRules.sameKind(picks, novel) else picks)
            .filter { (it.aniListId == null || it.aniListId != selfAniList) && (it.malId == null || it.malId != selfMal) }

        val malPicks = malKnown?.recommended.orEmpty().map { r -> r.manga.toPick(r.votes) }
        val aniListPicks = known?.recommendations.orEmpty().map { r -> r.media.toPick(votes = r.votes) }
        val similarPicks = keep(MangaNextRules.combine(malPicks, aniListPicks, source))
        val similar = similarPicks.map { it.toNext("similar", links, MangaNextRules.pickNote(it)) }

        val genreTag = known?.let { MangaNextRules.genreAndTag(it.genres, it.tags) }
        val genre = if (WhatsNextShelf.GENRE in shown && genreTag != null) {
            val formats = when {
                !sameKind -> listOf("MANGA", "NOVEL")
                novel -> listOf("NOVEL")
                else -> listOf("MANGA")
            }
            attempt(fail) {
                val (g, t) = genreTag
                val ask: suspend (String?) -> List<AniListNextMedia> = { token -> aniList.byGenre(token, g, t, formats, perShelf * 2 + 5) }
                if (aniListOn) aniListAccount.call { ask(it) } else aniListCaller.call { ask(null) }
            }.orEmpty().filter { it.id != selfAniList }.map { it.toPick(0) }
                .let { MangaNextRules.notOn(it, similarPicks.take(perShelf)) }
                .map { it.toNext("genre", links, "AniList") }
        } else {
            emptyList()
        }

        val writer = known?.let { MangaNextRules.writer(it.staff) }
        val artist = known?.let { MangaNextRules.artist(it.staff) }
        fun worksOf(credit: AniListCredit?, shelf: String) = credit?.let { c ->
            val made = MangaNextRules.works(c, selfAniList ?: -1).map { (media, role) -> media.toPick(0) to role }
            val kept = keep(made.map { it.first }).map { it.aniListId }.toSet()
            made.filter { it.first.aniListId in kept }.map { (pick, role) -> pick.toNext(shelf, links, role) }
        }.orEmpty()

        val volumes = known?.volumes ?: malKnown?.manga?.volumes
        val releasing = known?.status?.let { it == "RELEASING" || it == "HIATUS" } ?: (malKnown?.manga?.publishing == "currently_publishing")
        val nextVolume = (lastOnServers ?: SiteRules.volumeOf(detail.summary.title, detail.summary.seriesIndex))?.plus(1)
        val restTitle = nextVolume?.let { MangaNextRules.restTitle(it, volumes) }
        val restSite = if (known != null) "AniList" else "MyAnimeList"
        val rest = restTitle?.let {
            NextBook(
                key = "series:rest",
                title = it,
                author = null,
                coverUrl = null,
                malId = selfMal,
                webUrl = known?.media?.siteUrl ?: selfMal?.let(MalOAuth::mangaUrl),
                note = MangaNextRules.restNote(releasing, restSite),
            )
        }
        MangaShelves(
            books = mapOf(
                WhatsNextShelf.SIMILAR to similar,
                WhatsNextShelf.GENRE to genre,
                WhatsNextShelf.AUTHOR to worksOf(writer, "author"),
                WhatsNextShelf.ARTIST to worksOf(artist, "artist"),
            ),
            rest = rest,
            similarSource = MangaNextRules.sourceLabel(similarPicks),
            genreTitle = genreTag?.let { (g, t) -> MangaNextRules.genreTitle(g, t) },
            writer = writer?.name,
            artist = artist?.name,
            error = error,
        )
    }

    /** MyAnimeList and AniList ids of series on your servers → where (the book that was matched). */
    private suspend fun links(names: Map<String, String?>): Pair<Map<Int, SocialLibraryLink>, Map<Int, SocialLibraryLink>> {
        suspend fun of(matches: SiteMatches) = matches.byId().mapNotNull { (id, m) ->
            val serverId = m.serverId?.takeIf { it in names } ?: return@mapNotNull null
            id to SocialLibraryLink(serverId, names[serverId], bookId = m.bookId)
        }.toMap()
        return of(malMatches) to of(aniListMatches)
    }

    private fun MangaPick.toNext(shelf: String, links: Pair<Map<Int, SocialLibraryLink>, Map<Int, SocialLibraryLink>>, note: String) = NextBook(
        key = "$shelf:" + (malId?.let { "mal:$it" } ?: "al:$aniListId"),
        title = title,
        author = author,
        coverUrl = coverUrl,
        library = malId?.let { links.first[it] } ?: aniListId?.let { links.second[it] },
        read = read,
        malId = malId,
        webUrl = webUrl,
        note = note,
    )

    private fun MalManga.toPick(votes: Int) = MangaPick(
        malId = id,
        aniListId = null,
        title = title,
        coverUrl = coverUrl,
        author = authors.firstOrNull(),
        novel = MangaNextRules.isNovel(mediaType),
        malVotes = votes,
        webUrl = MalOAuth.mangaUrl(id),
    )

    private fun AniListNextMedia.toPick(votes: Int) = MangaPick(
        malId = idMal,
        aniListId = id,
        title = title,
        coverUrl = coverUrl,
        author = author,
        novel = MangaNextRules.isNovelFormat(format),
        aniListVotes = votes,
        webUrl = siteUrl,
        read = listStatus == AniListStatus.COMPLETED,
    )

    private suspend fun <T> attempt(fail: (Throwable) -> Unit, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        fail(e)
        null
    }
}
