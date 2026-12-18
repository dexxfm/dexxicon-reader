package net.dexxicon.reader.shared.sites

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import net.dexxicon.reader.core.data.hardcover.HardcoverListRules
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.data.sites.SiteItem
import net.dexxicon.reader.core.serverapi.anilist.AniListStatus
import net.dexxicon.reader.core.serverapi.mal.MalStatus
import net.dexxicon.reader.core.serverapi.metron.Metron
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.hardcover.HardcoverProblem
import net.dexxicon.reader.shared.hardcover.Muted
import net.dexxicon.reader.core.designsystem.component.BackPill

/** A reading site's list, as Collections opens it. */
@Serializable
data class SiteListRef(val kind: String, val name: String, val id: Int = 0, val sub: String? = null) {
    companion object {
        const val MAL = "mal"

        /** issue #573 — one of your Hardcover lists ([id]; [sub] its line). */
        const val HC_LIST = "hc-list"

        /** issue #573 — not a list: Collections' "Allow lists", which opens Hardcover's sign-in. */
        const val HC_ALLOW = "hc-allow"

        /** issue #603 — an AniList status list ([sub] the status), or one of your own ([name]; [sub] its line). */
        const val AL = "al"
        const val AL_LIST = "al-list"
        const val CV_ARC = "cv-arc"
        const val MT_PULL = "mt-pull"
        const val MT_WISH = "mt-wish"
        const val MT_LIST = "mt-list"
    }
}

/** One row under a site's heading in Collections. */
data class SiteRowData(val ref: SiteListRef, val title: String, val subtitle: String, val brand: SiteBrand, val webUrl: String? = null)

/** A site's heading and rows. */
data class SiteSection(val title: String, val rows: List<SiteRowData>)

/**
 * issues #585–#587, boards 7 and 16 — the reading sites' parts of Library › Collections:
 * your MyAnimeList status lists, Comic Vine story arcs your comics are in, and Metron's pull
 * list, wish list, collection and reading lists. Each site loads on its own.
 */
class SiteCollectionsState(private val container: AppContainer, private val scope: CoroutineScope) {
    private val _sections = MutableStateFlow<List<SiteSection>>(emptyList())
    val sections: StateFlow<List<SiteSection>> = _sections.asStateFlow()

    /** issue #603 — the server groups copied to AniList ("serverId::groupId"), for their "AniList list" mark. */
    private val _copied = MutableStateFlow<Set<String>>(emptySet())
    val copiedToAniList: StateFlow<Set<String>> = _copied.asStateFlow()

    /** issue #573 — the server groups copied to Hardcover ("serverId::groupId"), for their "On Hardcover" mark. */
    private val _onHardcover = MutableStateFlow<Set<String>>(emptySet())
    val copiedToHardcover: StateFlow<Set<String>> = _onHardcover.asStateFlow()

    /** issue #573, board "allow" — the sign-in is from before lists were asked for. */
    private val _askHardcover = MutableStateFlow(false)
    val askToAllowHardcoverLists: StateFlow<Boolean> = _askHardcover.asStateFlow()

    init {
        load()
    }

    fun hardcoverNotNow() {
        _askHardcover.value = false
        scope.launch { container.hardcoverLists.notNow() }
    }

    fun load() {
        scope.launch {
            val hardcover = async { hardcoverSection() }
            val mal = async { malSection() }
            val aniList = async { aniListSections() }
            val metron = async { metronSections() }
            val cv = async { arcsSection() }
            _sections.value = listOfNotNull(hardcover.await(), mal.await()) + aniList.await() + metron.await() + listOfNotNull(cv.await())
        }
    }

    /** issue #573, board "collections" — your Hardcover lists, newest first, Owned left out. */
    private suspend fun hardcoverSection(): SiteSection? {
        _onHardcover.value = runCatching { container.hardcoverLists.copies.first().keys }.getOrDefault(emptySet())
        _askHardcover.value = runCatching { container.hardcoverLists.askToAllow() }.getOrDefault(false)
        val lists = (container.hardcoverLists.summaries() as? HardcoverLoad.Ready)?.value ?: return null
        if (lists.isEmpty()) return null
        return SiteSection(
            "Hardcover lists",
            lists.map { l ->
                SiteRowData(
                    SiteListRef(SiteListRef.HC_LIST, l.name, l.id, HardcoverListRules.listLine(l.privacy)), l.name,
                    HardcoverListRules.rowLine(l), SiteBrand.HARDCOVER,
                )
            },
        )
    }

    private suspend fun malSection(): SiteSection? {
        if (!container.malAccount.isConnected()) return null
        val lists = (container.malInfo.listSummaries() as? HardcoverLoad.Ready)?.value ?: return null
        if (lists.isEmpty()) return null
        fun label(s: MalStatus) = net.dexxicon.reader.core.data.sites.SiteRules.malStatusLabel(s) ?: s.name
        val by = lists.associateBy { it.status }
        val rows = listOf(MalStatus.READING, MalStatus.PLAN_TO_READ, MalStatus.COMPLETED).mapNotNull { s ->
            val l = by[s] ?: return@mapNotNull null
            SiteRowData(SiteListRef(SiteListRef.MAL, label(s), sub = s.name), label(s), "${series(l.count)} · ${l.onServers} on your servers", SiteBrand.MYANIMELIST)
        } + listOfNotNull(
            by[MalStatus.ON_HOLD]?.let { h ->
                SiteRowData(SiteListRef(SiteListRef.MAL, "On hold", sub = MalStatus.ON_HOLD.name), "On hold", series(h.count), SiteBrand.MYANIMELIST)
            },
            by[MalStatus.DROPPED]?.let { d ->
                SiteRowData(SiteListRef(SiteListRef.MAL, "Dropped", sub = MalStatus.DROPPED.name), "Dropped", series(d.count), SiteBrand.MYANIMELIST)
            },
        )
        return SiteSection("MyAnimeList", rows)
    }

    private fun series(n: Int) = if (n == 1) "1 series" else "$n series"

    /** issue #603, board "collections" — your AniList status lists, then your own lists. */
    private suspend fun aniListSections(): List<SiteSection> {
        if (!container.aniListAccount.isConnected()) return emptyList()
        _copied.value = runCatching { container.aniListInfo.copies().keys }.getOrDefault(emptySet())
        val lists = (container.aniListInfo.listSummaries() as? HardcoverLoad.Ready)?.value ?: return emptyList()
        if (lists.isEmpty()) return emptyList()
        val statusRows = lists.filter { it.status != null }.map { l ->
            val main = l.status in listOf(AniListStatus.CURRENT, AniListStatus.PLANNING, AniListStatus.COMPLETED)
            SiteRowData(
                SiteListRef(SiteListRef.AL, l.name, sub = l.status!!.name), l.name,
                if (main) "${series(l.count)} · ${l.onServers} on your servers" else series(l.count),
                SiteBrand.ANILIST,
            )
        }
        val own = lists.filter { it.status == null }.map { l ->
            val line = l.copy?.let { c -> listOfNotNull("copied from ${c.serverName ?: "your server"}", "kept in step".takeIf { c.keepInStep }).joinToString(", ") }
                ?: "${l.onServers} on your servers"
            SiteRowData(
                SiteListRef(SiteListRef.AL_LIST, l.name, sub = l.copy?.let { copyLine(it) } ?: "AniList list"), l.name,
                "${series(l.count)} · $line", SiteBrand.ANILIST,
            )
        }
        return listOfNotNull(
            SiteSection("AniList", statusRows),
            own.takeIf { it.isNotEmpty() }?.let { SiteSection("Your AniList lists", it) },
        )
    }

    private suspend fun metronSections(): List<SiteSection> {
        if (!container.metronAccount.isConnected()) return emptyList()
        val lists = (container.metronSync.lists() as? HardcoverLoad.Ready)?.value ?: return emptyList()
        val mine = listOfNotNull(
            SiteRowData(
                SiteListRef(SiteListRef.MT_PULL, "Pull list"), "Pull list",
                "${lists.pullSeries} series · ${lists.outThisWeek} issues out this week", SiteBrand.METRON,
            ),
            SiteRowData(SiteListRef(SiteListRef.MT_WISH, "Wish list"), "Wish list", "${lists.wishItems} issues · ${lists.wishFound} found", SiteBrand.METRON),
            lists.collection?.let { SiteRowData(SiteListRef("mt-collection", "Collection"), "Collection", it, SiteBrand.METRON, "${Metron.WEB_URL}/collection/") },
        )
        val reading = lists.readingLists.map { l ->
            val sub = listOfNotNull(l.listType, l.source, l.averageRating?.let { "★ ${(it * 10).toInt() / 10.0}" }).joinToString(" · ")
            SiteRowData(SiteListRef(SiteListRef.MT_LIST, l.name, l.id, l.slug), l.name, sub, SiteBrand.METRON)
        }
        return listOfNotNull(SiteSection("Metron", mine), reading.takeIf { it.isNotEmpty() }?.let { SiteSection("Metron reading lists", it) })
    }

    private suspend fun arcsSection(): SiteSection? {
        if (!container.comicVineAccount.isConnected() || !container.comicVine.arcsShown()) return null
        val arcs = container.comicVine.arcs.first()
        if (arcs.isEmpty()) return null
        return SiteSection(
            "Comic Vine story arcs",
            arcs.map { a ->
                SiteRowData(SiteListRef(SiteListRef.CV_ARC, a.name, a.id), a.name, "${a.issues} issues · ${a.onServers} on your servers", SiteBrand.COMIC_VINE)
            },
        )
    }
}

/** The sites' sections, after the server collections in Collections' list. */
internal fun LazyListScope.siteSections(sections: List<SiteSection>, onOpen: (SiteListRef) -> Unit, onOpenWeb: (String) -> Unit) {
    sections.forEach { section ->
        item(key = "site-header:${section.title}") {
            Text(
                section.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
            )
        }
        section.rows.forEach { row ->
            item(key = "site-row:${section.title}:${row.ref.kind}:${row.ref.id}:${row.ref.sub}") {
                ListItem(
                    headlineContent = { Text(row.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    supportingContent = if (row.subtitle.isBlank()) null else { { Text(row.subtitle) } },
                    leadingContent = { SiteBadge(row.brand, 26) },
                    modifier = Modifier.fillMaxWidth().clickable { row.webUrl?.let(onOpenWeb) ?: onOpen(row.ref) },
                )
                HorizontalDivider()
            }
        }
    }
}

/**
 * Boards 8, 12 and 17 — one site list as a grid: what's on your servers opens there; the rest
 * opens on the site. A Comic Vine arc keeps its reading order; the pull list shows when each
 * issue comes out.
 */
@Composable
fun SiteListScreen(
    container: AppContainer,
    ref: SiteListRef,
    onBack: () -> Unit,
    onOpenBook: (String, String) -> Unit,
    /** issue #573 — a Hardcover book not on your servers opens Hardcover's book screen, as in Trending. */
    onOpenHardcoverBook: (Int) -> Unit = {},
) {
    val uri = LocalUriHandler.current
    var load by remember(ref) { mutableStateOf<HardcoverLoad<Pair<String?, List<SiteItem>>>>(HardcoverLoad.Loading) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(ref, attempt) {
        load = HardcoverLoad.Loading
        load = when (ref.kind) {
            SiteListRef.HC_LIST -> container.hardcoverLists.items(ref.id)
            SiteListRef.MAL -> container.malInfo.listItems(MalStatus.valueOf(ref.sub ?: MalStatus.READING.name)).map { null to it }
            SiteListRef.AL -> container.aniListInfo.listItems(AniListStatus.fromApi(ref.sub) ?: AniListStatus.CURRENT, null).map { null to it }
            SiteListRef.AL_LIST -> container.aniListInfo.listItems(null, ref.name).map { null to it }
            SiteListRef.CV_ARC -> container.comicVine.arcItems(ref.id)
            SiteListRef.MT_PULL -> container.metronSync.pullItems().map { null to it }
            SiteListRef.MT_WISH -> container.metronSync.wishItems().map { null to it }
            else -> container.metronSync.readingListItems(ref.id).map { null to it }
        }
    }
    val (brand, sub, credit, countWord) = when (ref.kind) {
        SiteListRef.HC_LIST -> Quad(SiteBrand.HARDCOVER, ref.sub ?: "Hardcover list · yours", null, "BOOKS")
        SiteListRef.MAL -> Quad(SiteBrand.MYANIMELIST, "MyAnimeList · yours", null, "SERIES")
        SiteListRef.AL -> Quad(SiteBrand.ANILIST, "AniList · yours", null, "SERIES")
        SiteListRef.AL_LIST -> Quad(SiteBrand.ANILIST, ref.sub ?: "AniList list", null, "SERIES")
        SiteListRef.CV_ARC -> Quad(SiteBrand.COMIC_VINE, "Comic Vine story arc", "Comic data from Comic Vine", "ISSUES IN READING ORDER")
        SiteListRef.MT_PULL -> Quad(SiteBrand.METRON, "Metron · yours", Metron.CREDIT, "OUT THIS WEEK AND NEXT")
        SiteListRef.MT_WISH -> Quad(SiteBrand.METRON, "Metron · yours", Metron.CREDIT, "ISSUES")
        else -> Quad(SiteBrand.METRON, "Metron reading list", Metron.CREDIT, "ISSUES IN READING ORDER")
    }
    Scaffold { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(110.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BackPill(onBack)
                        Spacer(Modifier.width(12.dp))
                        SiteBadge(brand, 28)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(ref.name, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Muted(sub)
                        }
                    }
                    val ready = load as? HardcoverLoad.Ready
                    ready?.value?.first?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    ready?.value?.second?.let { items ->
                        val mine = items.count { it.library != null }
                        Text(
                            if (ref.kind == SiteListRef.MT_PULL) countWord else "${items.size} $countWord · $mine ON YOUR SERVERS",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            when (val l = load) {
                HardcoverLoad.Loading -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() }
                }
                is HardcoverLoad.Failed -> item(span = { GridItemSpan(maxLineSpan) }) {
                    HardcoverProblem("Couldn't load ${ref.name}", l.message) { attempt++ }
                }
                is HardcoverLoad.Ready -> {
                    if (l.value.second.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) { Muted("Nothing here yet.") }
                    }
                    items(l.value.second, key = { it.id }) { item ->
                        SiteCover(item, brand) {
                            val lib = item.library
                            when {
                                lib?.bookId != null -> onOpenBook(lib.serverId, lib.bookId!!)
                                ref.kind == SiteListRef.HC_LIST -> onOpenHardcoverBook(item.id)
                                else -> runCatching { uri.openUri(item.webUrl) }
                            }
                        }
                    }
                    credit?.let { c -> item(span = { GridItemSpan(maxLineSpan) }) { Muted(c, Modifier.padding(top = 8.dp)) } }
                }
            }
        }
    }
}

private data class Quad(val brand: SiteBrand, val sub: String, val credit: String?, val count: String)

private fun <T, R> HardcoverLoad<T>.map(f: (T) -> R): HardcoverLoad<R> = when (this) {
    HardcoverLoad.Loading -> HardcoverLoad.Loading
    is HardcoverLoad.Failed -> this
    is HardcoverLoad.Ready -> HardcoverLoad.Ready(f(value))
}

/** A cover with its title and where it is: your server in the link colour, or the site. */
@Composable
internal fun SiteCover(item: SiteItem, brand: SiteBrand, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            item.coverUrl?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            if (item.library == null) Box(Modifier.padding(6.dp)) { SiteBadge(brand, 20) }
        }
        Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val where = item.library?.serverName?.let { "On $it" } ?: item.note ?: "On ${brandName(brand)}"
        Text(
            where,
            style = MaterialTheme.typography.labelMedium,
            color = if (item.library != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (item.library != null) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.library != null) item.note?.let { Muted(it) }
        Spacer(Modifier.height(2.dp))
    }
}

private fun brandName(brand: SiteBrand) = when (brand) {
    SiteBrand.HARDCOVER -> "Hardcover"
    SiteBrand.MYANIMELIST -> "MyAnimeList"
    SiteBrand.COMIC_VINE -> "Comic Vine"
    SiteBrand.METRON -> "Metron"
    SiteBrand.KAVITA -> "Kavita"
    SiteBrand.ANILIST -> "AniList"
    SiteBrand.READWISE -> "Readwise"
}
