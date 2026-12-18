package net.dexxicon.reader.shared.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.data.catalog.BookOrbitMagazines
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.designsystem.nav.FloatingNavClearance
import net.dexxicon.reader.core.model.IssueEntry
import net.dexxicon.reader.core.model.IssueText
import net.dexxicon.reader.core.model.MagazineYear
import net.dexxicon.reader.shared.di.AppContainer

/** issue #784 — which magazine to open: from an issue, where only its server, id and name are known. */
data class MagazineRef(val serverId: String, val id: String, val name: String)

/** The magazine of [issue] on [serverId], or null when the issue doesn't name one. */
fun magazineRefOf(serverId: String, issue: net.dexxicon.reader.core.model.MagazineIssue?): MagazineRef? {
    val id = issue?.magazineId ?: return null
    return MagazineRef(serverId, id, issue.magazineName ?: "Magazine")
}

private val STRIP_COVER = 54.dp
private val STRIP_GAP = 8.dp

/** issue #784 — how many covers of [cover] wide, [gap] apart, fit in [width]; at least one. */
internal fun coversThatFit(width: Dp, cover: Dp, gap: Dp): Int =
    (((width + gap) / (cover + gap)).toInt()).coerceAtLeast(1)

/** issue #784 — a year row's name: "2024", or "No date" for the issues without one. */
internal fun yearName(year: Int?): String = year?.toString() ?: "No date"

/** issue #784 — under a magazine's name: "34 issues · 2019 to 2025 · Home Library". */
internal fun magazineHeaderLine(years: List<MagazineYear>, serverName: String?): String {
    val dated = years.mapNotNull { it.year }
    val span = when {
        dated.isEmpty() -> null
        dated.min() == dated.max() -> dated.min().toString()
        else -> "${dated.min()} to ${dated.max()}"
    }
    return listOfNotNull(IssueText.count(years.sumOf { it.issueCount }), span, serverName).joinToString(" · ")
}

/** A screen's back header, as a collection's: BACK, the name and a line under it. */
@Composable
private fun BackHeader(title: String, subtitle: String?, onBack: () -> Unit) {
    Row(
        Modifier.padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackPill(onBack)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A result still loading (null), failed, or here. */
private sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data object Failed : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

/**
 * issue #784 — a magazine: a row per year, newest first, each with its newest covers, and the
 * issues without a date last. A row opens that year.
 */
@Composable
fun MagazineScreen(
    container: AppContainer,
    serverId: String,
    magazineId: String,
    name: String,
    serverName: String?,
    onBack: () -> Unit,
    onOpenYear: (year: Int?) -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var load by remember { mutableStateOf<Load<List<MagazineYear>>>(Load.Loading) }
    LaunchedEffect(serverId, magazineId, attempt) {
        load = Load.Loading
        load = container.magazines.years(serverId, magazineId).fold({ Load.Ready(it) }, { Load.Failed })
    }
    val years = (load as? Load.Ready)?.value
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            BackHeader(name, years?.let { magazineHeaderLine(it, serverName) } ?: serverName, onBack)
            when (val l = load) {
                Load.Loading -> PaneMessage { CircularProgressIndicator() }
                Load.Failed -> PaneMessage { LoadFailed("Couldn't load this magazine") { attempt++ } }
                is Load.Ready -> if (l.value.isEmpty()) {
                    PaneMessage { Text("No issues yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = FloatingNavClearance),
                    ) {
                        items(l.value, key = { it.year ?: Int.MIN_VALUE }) { year ->
                            YearRow(year) { onOpenYear(year.year) }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YearRow(year: MagazineYear, onClick: () -> Unit) {
    val count = IssueText.count(year.issueCount)
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "${yearName(year.year)}, $count" }
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(yearName(year.year), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
            Text(
                count,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        if (year.coverUrls.isNotEmpty()) {
            // As many of the newest covers as fit the width, up to five.
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val fit = coversThatFit(maxWidth, STRIP_COVER, STRIP_GAP)
                Row(horizontalArrangement = Arrangement.spacedBy(STRIP_GAP)) {
                    year.coverUrls.take(fit).forEach { url ->
                        Box(Modifier.width(STRIP_COVER)) { CoverImage(url, contentDescription = null, aspectRatio = 3f / 4f) }
                    }
                }
            }
        }
    }
}

/**
 * issue #784 — one year of a magazine (or its undated issues, [year] null): its issues newest
 * first, named by month or by the name on the cover, the read ones marked.
 */
@Composable
fun MagazineYearScreen(
    container: AppContainer,
    serverId: String,
    magazineId: String,
    name: String,
    year: Int?,
    onBack: () -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var load by remember { mutableStateOf<Load<List<IssueEntry>>>(Load.Loading) }
    LaunchedEffect(serverId, magazineId, year, attempt) {
        load = Load.Loading
        load = container.magazines.issues(serverId, magazineId, year, newestFirst = true)
            .fold({ Load.Ready(it) }, { Load.Failed })
    }
    val issues = (load as? Load.Ready)?.value
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            BackHeader(
                yearName(year),
                listOfNotNull(name, issues?.let { IssueText.count(it.size) }).joinToString(" · "),
                onBack,
            )
            when (val l = load) {
                Load.Loading -> PaneMessage { CircularProgressIndicator() }
                Load.Failed -> PaneMessage { LoadFailed("Couldn't load these issues") { attempt++ } }
                is Load.Ready -> if (l.value.isEmpty()) {
                    PaneMessage { Text("No issues here.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(104.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = FloatingNavClearance),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        val usualMonths = IssueText.usualMonths(l.value.map { it.issue })
                        items(l.value, key = { it.bookId }) { issue ->
                            IssueCard(issue, withYear = year == null, usualMonths) { onOpenBook(issue.serverId, issue.bookId) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IssueCard(issue: IssueEntry, withYear: Boolean, usualMonths: Int?, onClick: () -> Unit) {
    val label = if (withYear) issue.name else IssueText.shortTitle(issue.issue, issue.title)
    val note = IssueText.note(issue.issue, usualMonths)
    Column(
        Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(label, note, if (issue.read) "finished" else null).joinToString(", ")
            },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CoverImage(
            coverUrl = issue.coverUrl,
            contentDescription = null,
            // Read issues show a full bar; one being read, how far.
            progress = if (issue.read) 1f else issue.progress,
            aspectRatio = issue.coverAspect ?: (3f / 4f),
        )
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
        note?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** issue #784 — [BookOrbitMagazines.issues]' year for a whole magazine. */
internal const val ALL_ISSUES = BookOrbitMagazines.ALL
