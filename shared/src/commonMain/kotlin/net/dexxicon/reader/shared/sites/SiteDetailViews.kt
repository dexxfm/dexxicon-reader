package net.dexxicon.reader.shared.sites

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.data.sites.CvIssuePanel
import net.dexxicon.reader.core.data.sites.MalSeriesPanel
import net.dexxicon.reader.core.data.sites.MetronIssuePanel
import net.dexxicon.reader.core.data.sites.ReadingSite
import net.dexxicon.reader.core.data.sites.SiteCandidate
import net.dexxicon.reader.core.data.sites.SiteUnmatched
import net.dexxicon.reader.core.data.sites.AniListMangaFriends
import net.dexxicon.reader.core.designsystem.theme.passage
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.serverapi.anilist.AniListReview
import net.dexxicon.reader.core.serverapi.metron.Metron
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.hardcover.Avatar
import net.dexxicon.reader.shared.hardcover.HardcoverLoadingLine
import net.dexxicon.reader.shared.hardcover.HardcoverProblem
import net.dexxicon.reader.shared.hardcover.Muted

/** What the reading sites say about one book, each loaded on its own. */
private data class SitePanels(
    val mal: HardcoverLoad<MalSeriesPanel?> = HardcoverLoad.Ready(null),
    val comicVine: HardcoverLoad<CvIssuePanel?> = HardcoverLoad.Ready(null),
    val metron: HardcoverLoad<MetronIssuePanel?> = HardcoverLoad.Ready(null),
    /** issue #603 — people you follow on AniList with this series; quiet while it loads or fails. */
    val aniListFriends: AniListMangaFriends? = null,
)

/**
 * issues #585–#587, boards 4, 11 and 14 — book details' reading-site parts: a manga's
 * MyAnimeList entry and reviews, a comic issue's Comic Vine details and its Metron read date,
 * pull list and missing issues. Each part loads after the details have shown, so a slow site
 * never holds the screen up; opening details also sends what changed on the server.
 */
@Composable
fun ReadingSitesBookArea(container: AppContainer, serverId: String, detail: BookDetail, onOpenArc: (Int, String) -> Unit) {
    var panels by remember(serverId, detail.summary.id) { mutableStateOf(SitePanels()) }
    var attempt by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(serverId, detail.summary.id, attempt) {
        launch {
            if (container.malAccount.isConnected()) {
                panels = panels.copy(mal = HardcoverLoad.Loading)
                if (container.malSync.onDetails(serverId, detail)) container.malInfo.forget(serverId, detail)
                val loaded = container.malInfo.seriesPanel(serverId, detail)
                panels = panels.copy(mal = loaded)
            }
        }
        // issue #603 — AniList hears about the opened book like MyAnimeList, then who you follow has the series.
        launch {
            if (container.aniListAccount.usable()) {
                container.aniListSync.onDetails(serverId, detail)
                val friends = (container.aniListInfo.friendsOnSeries(serverId, detail) as? HardcoverLoad.Ready)?.value
                panels = panels.copy(aniListFriends = friends)
            }
        }
        launch {
            if (container.comicVineAccount.isConnected()) {
                panels = panels.copy(comicVine = HardcoverLoad.Loading)
                val loaded = container.comicVine.issuePanel(serverId, detail)
                panels = panels.copy(comicVine = loaded)
            }
            // Metron matches by Comic Vine id when Comic Vine found the issue, so it goes second.
            if (container.metronAccount.isConnected()) {
                panels = panels.copy(metron = HardcoverLoad.Loading)
                container.metronSync.onDetails(serverId, detail)
                val loaded = container.metronSync.issuePanel(serverId, detail)
                panels = panels.copy(metron = loaded)
            }
        }
    }
    val retry: () -> Unit = {
        container.malInfo.retryNow()
        container.comicVine.retryNow()
        container.metronSync.retryNow()
        attempt++
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when (val l = panels.mal) {
            HardcoverLoad.Loading -> HardcoverLoadingLine("Checking this series on MyAnimeList…")
            is HardcoverLoad.Failed -> HardcoverProblem("Couldn't load this series from MyAnimeList", l.message, retry)
            is HardcoverLoad.Ready -> l.value?.let { MalSeriesSection(it) }
        }
        panels.aniListFriends?.let { AniListFriendsPanel(it) }
        when (val l = panels.comicVine) {
            HardcoverLoad.Loading -> HardcoverLoadingLine("Checking this issue on Comic Vine…")
            is HardcoverLoad.Failed -> HardcoverProblem("Couldn't load this issue from Comic Vine", l.message, retry)
            is HardcoverLoad.Ready -> l.value?.let { ComicVineSection(it, onOpenArc) }
        }
        when (val l = panels.metron) {
            HardcoverLoad.Loading -> HardcoverLoadingLine("Checking this issue on Metron…")
            is HardcoverLoad.Failed -> HardcoverProblem("Couldn't load this issue from Metron", l.message, retry)
            is HardcoverLoad.Ready -> l.value?.let { panel ->
                MetronSection(panel) { on ->
                    val id = panel.seriesId ?: return@MetronSection
                    scope.launch { container.metronSync.setPullList(id, on); attempt++ }
                }
            }
        }
    }
}

/** "On MyAnimeList: Reading, vol. 6, ch. 48. Your score of 9 is there too." */
@Composable
private fun LeadCard(brand: SiteBrand, site: String, bold: String?, tail: String) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            SiteBadge(brand, 24)
            Text(
                buildAnnotatedString {
                    append("On $site: ")
                    if (bold != null) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }
                    append(tail)
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}

@Composable
private fun SectionHead(text: String, end: String? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            letterSpacing = 1.2.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        end?.let { Muted(it) }
    }
}

@Composable
private fun LinkButton(text: String, url: String) {
    val uri = LocalUriHandler.current
    TextButton(onClick = { runCatching { uri.openUri(url) } }) { Text(text) }
}

/**
 * Board 4 — your MyAnimeList entry for the series, then the most helpful reviews. MyAnimeList's
 * API has no reviews, so they come from AniList (issue #602), with a link to MyAnimeList's own.
 */
@Composable
private fun MalSeriesSection(panel: MalSeriesPanel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LeadCard(
            SiteBrand.MYANIMELIST, "MyAnimeList", panel.yourStatus,
            when {
                panel.yourStatus == null -> "not on your list yet."
                panel.yourScore != null -> ". Your score of ${panel.yourScore} is there too."
                else -> "."
            },
        )
        if (panel.reviews.isNotEmpty()) {
            SectionHead("MOST HELPFUL ON ANILIST", panel.stats)
            val shown = remember(panel) { mutableStateMapOf<Int, Boolean>() }
            panel.reviews.forEach { r -> AniListReviewCard(r, shown[r.id] == true) { shown[r.id] = true } }
            panel.aniListUrl?.let { LinkButton("More reviews on AniList", it) }
            LinkButton("Reviews on MyAnimeList", panel.reviewsUrl)
        } else {
            panel.stats?.let { Muted(it) }
            panel.reviewsProblem?.let { Muted(it) }
            LinkButton("Reviews on MyAnimeList", panel.reviewsUrl)
            LinkButton("Open on MyAnimeList", panel.url)
        }
    }
}

/** issue #602 — a review from AniList: who, their score, its headline and words, how helpful. */
@Composable
internal fun AniListReviewCard(review: AniListReview, spoilerShown: Boolean, onShowSpoiler: () -> Unit) {
    var expanded by remember(review.id) { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val profile = review.profileUrl
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .clickable(enabled = profile != null, role = Role.Button, onClickLabel = "Open ${review.username}’s profile on AniList") {
                            profile?.let { runCatching { uri.openUri(it) } }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(review.avatarUrl, review.username, 28)
                    Text(
                        review.username,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp).weight(1f, fill = false),
                    )
                }
                review.scoreLabel?.let { Text(it, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 8.dp)) }
            }
            review.summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
            val text = review.text
            if (review.spoiler && !spoilerShown) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "This review gives away the plot.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onShowSpoiler) { Text("Show") }
                }
            } else if (text.isNotEmpty()) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium.passage(),
                    maxLines = if (expanded) Int.MAX_VALUE else 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(role = Role.Button, onClickLabel = if (expanded) "Show less" else "Show all") { expanded = !expanded },
                )
            }
            if (review.votes > 0) Muted("${review.helpful} of ${review.votes} found it helpful")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FactRow(label: String, chips: List<String>, onChip: ((Int) -> Unit)? = null) {
    if (chips.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            chips.forEachIndexed { i, chip ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = if (onChip != null) Modifier.clip(RoundedCornerShape(10.dp)).clickable { onChip(i) } else Modifier,
                ) {
                    Text(chip, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
        }
    }
}

/** Board 11 — the issue's arc, creators, characters and first appearances from Comic Vine. */
@Composable
private fun ComicVineSection(panel: CvIssuePanel, onOpenArc: (Int, String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LeadCard(
            SiteBrand.COMIC_VINE, "Comic Vine", panel.arcLine,
            if (panel.arcLine == null) "in no story arc." else ". The arc is in Collections.",
        )
        panel.arcId?.let { id -> TextButton(onClick = { onOpenArc(id, panel.arcName ?: "Story arc") }) { Text("Open ${panel.arcName ?: "the story arc"}") } }
        FactRow("CREATORS", panel.creators)
        FactRow("CHARACTERS", panel.characters)
        FactRow("FIRST APPEARANCE", panel.firstAppearances)
        SectionHead("RATINGS AND REVIEWS")
        Muted(
            "Comic Vine doesn't share reader ratings or reviews with apps." +
                if (panel.hasStaffReview) " This issue has a staff review on its site." else "",
        )
        LinkButton("Open on Comic Vine", panel.url)
        Muted("Comic data from Comic Vine")
    }
}

/** Board 14 — your Metron read date and stars, the pull list, missing issues. */
@Composable
private fun MetronSection(panel: MetronIssuePanel, onPullList: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LeadCard(
            SiteBrand.METRON, "Metron", panel.yours,
            when {
                panel.yours == null -> "not in your collection yet."
                panel.inCollection -> ". It's in your collection."
                else -> "."
            },
        )
        val series = panel.seriesName ?: "This series"
        FactRow(
            "PULL LIST",
            listOfNotNull(if (panel.onPullList) "$series is on it" else "Add $series", panel.nextOut),
            onChip = { i -> if (i == 0) onPullList(!panel.onPullList) },
        )
        FactRow("MISSING FROM YOUR COLLECTION", panel.missing)
        SectionHead("RATINGS AND REVIEWS")
        Muted("Metron has no reader reviews or friends. Ratings there are your own, plus averages on reading lists.")
        LinkButton("Open on Metron", panel.url)
        Muted(Metron.CREDIT)
    }
}

// ---- Find (Not found screens) ----------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFindSheet(container: AppContainer, site: ReadingSite, row: SiteUnmatched, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var text by remember(row) { mutableStateOf(row.match.title.let { if (site == ReadingSite.MYANIMELIST || site == ReadingSite.ANILIST) it else it.substringBefore(" #") }) }
    var results by remember { mutableStateOf<HardcoverLoad<List<SiteCandidate>>?>(null) }
    val search = {
        results = HardcoverLoad.Loading
        scope.launch {
            results = when (site) {
                ReadingSite.MYANIMELIST -> container.malInfo.search(text)
                ReadingSite.COMIC_VINE -> container.comicVine.search(text)
                ReadingSite.METRON -> container.metronSync.search(row.key, text)
                ReadingSite.ANILIST -> container.aniListInfo.search(text)
            }
        }
    }
    LaunchedEffect(row) { search() }
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding()) {
            Text(
                "Find: ${row.match.title}".uppercase(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
                trailingIcon = { TextButton(onClick = { search() }) { Text("Search") } },
            )
            Spacer(Modifier.height(8.dp))
            when (val r = results) {
                HardcoverLoad.Loading -> Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() }
                is HardcoverLoad.Failed -> Text(r.message, color = MaterialTheme.colorScheme.error)
                is HardcoverLoad.Ready -> {
                    if (r.value.isEmpty()) Muted("Nothing on ${site.label} by that name.")
                    r.value.take(10).forEach { c ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(width = 40.dp, height = 60.dp).clip(RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            ) { c.coverUrl?.let { AsyncImage(model = it, contentDescription = null, modifier = Modifier.fillMaxSize()) } }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (c.subtitle.isNotBlank()) Muted(c.subtitle)
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    when (site) {
                                        ReadingSite.MYANIMELIST -> container.malInfo.pick(row.key, c)
                                        ReadingSite.COMIC_VINE -> container.comicVine.pick(row.key, c)
                                        ReadingSite.METRON -> container.metronSync.pick(row.key, c)
                                        ReadingSite.ANILIST -> container.aniListInfo.pick(row.key, c)
                                    }
                                    onClose()
                                }
                            }) { Text("This one") }
                        }
                    }
                }
                null -> {}
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
