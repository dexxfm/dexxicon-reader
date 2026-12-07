package net.dexxicon.reader.shared.sites

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.data.sites.MalCopyPreview
import net.dexxicon.reader.core.data.sites.SiteItem
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.core.serverapi.mal.MalRankingType
import net.dexxicon.reader.core.serverapi.metron.Metron
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.hardcover.HardcoverLoadingLine
import net.dexxicon.reader.shared.hardcover.HardcoverProblem
import net.dexxicon.reader.shared.hardcover.Muted

/** A row of covers: on your servers they open there, the rest open on the site. */
@Composable
private fun CoverRow(items: List<SiteItem>, brand: SiteBrand, onOpenBook: (String, String) -> Unit) {
    val uri = LocalUriHandler.current
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(items, key = { it.id }) { item ->
            Box(Modifier.width(112.dp)) {
                SiteCover(item, brand) {
                    val lib = item.library
                    if (lib?.bookId != null) onOpenBook(lib.serverId, lib.bookId!!) else runCatching { uri.openUri(item.webUrl) }
                }
            }
        }
    }
}

@Composable
private fun ShelfTitle(text: String, brand: SiteBrand) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SiteBadge(brand, 22)
        Text(text, style = MaterialTheme.typography.labelLarge, letterSpacing = 1.2.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** issue #585, board 6 — Social › MyAnimeList: MAL's rankings, like Hardcover's Trending. */
@Composable
fun MalTopManga(container: AppContainer, onOpenBook: (String, String) -> Unit) {
    var type by remember { mutableStateOf(MalRankingType.ALL) }
    var load by remember { mutableStateOf<HardcoverLoad<List<SiteItem>>>(HardcoverLoad.Loading) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(type, attempt) {
        load = HardcoverLoad.Loading
        load = container.malInfo.ranking(type)
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 6.dp)) {
        ShelfTitle("TOP MANGA ON MYANIMELIST", SiteBrand.MYANIMELIST)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MalRankingType.entries.forEach { t ->
                FilterChip(selected = t == type, onClick = { type = t }, label = { Text(t.label) })
            }
        }
        when (val l = load) {
            HardcoverLoad.Loading -> HardcoverLoadingLine("Loading ${type.label.lowercase()}…")
            is HardcoverLoad.Failed -> HardcoverProblem("Couldn't load MyAnimeList's rankings", l.message) {
                container.malInfo.retryNow()
                attempt++
            }
            is HardcoverLoad.Ready -> CoverRow(l.value, SiteBrand.MYANIMELIST, onOpenBook)
        }
        Spacer(Modifier.height(4.dp))
        ShelfTitle("YOUR MYANIMELIST FRIENDS", SiteBrand.MYANIMELIST)
    }
}

/**
 * issue #587 — Home's New this week: issues out this week from series on your Metron pull
 * list. Shows nothing while Metron isn't connected or the switch is off.
 */
@Composable
fun MetronNewThisWeek(container: AppContainer, onOpenBook: (String, String) -> Unit, onSeeAll: () -> Unit) {
    val profile by container.metronAccount.profile.collectAsState()
    var load by remember { mutableStateOf<HardcoverLoad<List<SiteItem>>>(HardcoverLoad.Ready(emptyList())) }
    LaunchedEffect(profile) {
        if (profile == null) return@LaunchedEffect
        load = container.metronSync.newThisWeek()
    }
    val items = (load as? HardcoverLoad.Ready)?.value.orEmpty()
    if (items.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("New this week", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            androidx.compose.material3.TextButton(onClick = onSeeAll) { Text("Pull list") }
        }
        CoverRow(items, SiteBrand.METRON, onOpenBook)
        Muted(Metron.CREDIT)
    }
}

/**
 * issue #585, board 9 — copy a collection to MyAnimeList as a tag: MAL has no named lists, so
 * each series found gets the collection's name as a tag (series not on your list go on as
 * Plan to read). With Keep it in step, series joining or leaving get or lose the tag.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MalCopySheet(
    container: AppContainer,
    serverId: String,
    groupId: String,
    groupName: String,
    groupKind: String,
    books: List<BookSummary>,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<HardcoverLoad<MalCopyPreview>>(HardcoverLoad.Loading) }
    var keep by remember { mutableStateOf(true) }
    var copying by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(groupId) { preview = container.malInfo.previewCopy(serverId, groupName, books) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SiteBadge(SiteBrand.MYANIMELIST, 36)
                Text("Copy to MyAnimeList", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            when (val p = preview) {
                HardcoverLoad.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                    Muted("Finding ${groupName}'s series on MyAnimeList…", Modifier.padding(start = 10.dp))
                }
                is HardcoverLoad.Failed -> HardcoverProblem("Couldn't look the series up", p.message) {
                    container.malInfo.retryNow()
                    preview = HardcoverLoad.Loading
                    scope.launch { preview = container.malInfo.previewCopy(serverId, groupName, books) }
                }
                is HardcoverLoad.Ready -> {
                    val v = p.value
                    Muted(
                        "MyAnimeList has no named lists, so each series gets the tag ${v.tag}. Series not on your list " +
                            "are added as Plan to read; the others keep their status and score.",
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Keep it in step", style = MaterialTheme.typography.bodyLarge)
                            Muted("Series joining or leaving $groupName get or lose the tag. Their status and score stay.")
                        }
                        Switch(checked = keep, onCheckedChange = { keep = it })
                    }
                    val total = v.found.size + v.notFound.size
                    Muted(
                        if (v.notFound.isEmpty()) "All $total series found on MyAnimeList."
                        else "${v.found.size} of $total series found on MyAnimeList. The rest are listed under Not found on MyAnimeList, to find by hand.",
                    )
                    done?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
                    Button(
                        enabled = v.found.isNotEmpty() && !copying && done == null,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            copying = true
                            scope.launch {
                                container.malInfo.copy(serverId, groupId, groupName, v, keep, groupKind)
                                    .onSuccess { n -> done = if (n == 1) "1 series tagged." else "$n series tagged." }
                                    .onFailure { done = net.dexxicon.reader.core.data.sites.SiteErrors.describe(it) }
                                copying = false
                            }
                        },
                    ) { Text(if (copying) "Tagging…" else "Tag ${v.found.size} series") }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** issue #585, board 9 — the round MyAnimeList button beside a collection's share button. */
@Composable
fun MalCopyButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.material3.FilledTonalIconButton(
        onClick = onClick,
        modifier = modifier.size(44.dp).semantics { contentDescription = "Copy to MyAnimeList" },
    ) {
        SiteBadge(SiteBrand.MYANIMELIST, 24)
    }
}
