package net.dexxicon.reader.shared.social

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Group
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import net.dexxicon.reader.core.data.social.SocialEntry
import net.dexxicon.reader.core.data.social.SocialKind
import net.dexxicon.reader.core.data.social.SocialLoad
import net.dexxicon.reader.core.data.social.SocialRules
import net.dexxicon.reader.core.data.social.SocialSource
import net.dexxicon.reader.core.data.sites.MalTrendingBook
import net.dexxicon.reader.core.data.social.TrendingBook
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.designsystem.nav.FloatingNavClearance
import net.dexxicon.reader.core.designsystem.theme.passage
import net.dexxicon.reader.shared.hardcover.Avatar
import net.dexxicon.reader.shared.hardcover.HardcoverLoadingLine
import net.dexxicon.reader.shared.hardcover.HardcoverProblem
import net.dexxicon.reader.shared.hardcover.Muted
import net.dexxicon.reader.shared.hardcover.Stars
import net.dexxicon.reader.shared.nav.rememberFieldMenuWidth
import net.dexxicon.reader.shared.sites.SiteBadge
import net.dexxicon.reader.shared.sites.SiteBrand

private val CARD = RoundedCornerShape(16.dp)

/**
 * issue #569 — the Social tab: one feed of what the people you follow read and review, newest
 * first, with a dropdown to show one source. Each source loads on its own ([SocialFeedState]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SocialScreen(
    state: SocialFeedState,
    onOpenEntry: (SocialEntry) -> Unit,
    onOpenFriends: () -> Unit,
    /** issue #576 */
    trending: TrendingState,
    onOpenTrending: (TrendingBook) -> Unit,
    /** issue #595 */
    onOpenManga: (MalTrendingBook) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(Unit) { state.opened() }
    Column(modifier.fillMaxSize()) {
        SocialViewSwitch(
            trending = state.trendingShown,
            onPick = { state.trendingShown = it },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).widthIn(max = 520.dp),
        )
        if (state.trendingShown) {
            TrendingPane(trending, onOpenTrending, onOpenManga, Modifier.weight(1f))
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SourcePicker(state, Modifier.weight(1f).widthIn(max = 420.dp))
            FilledTonalButton(onClick = onOpenFriends, contentPadding = PaddingValues(horizontal = 16.dp)) {
                Icon(Icons.Filled.Group, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Friends", modifier = Modifier.padding(start = 8.dp))
            }
        }
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = state::refresh,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            val entries = state.entries
            val shown = state.shownSources
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = FloatingNavClearance),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Problems and loading lines first, so they're seen; each is one source's.
                shown.forEach { source ->
                    when (val load = state.loads[source.id]) {
                        is SocialLoad.Failed -> item(key = "problem:${source.id}") {
                            HardcoverProblem("Couldn't load ${source.label}", load.message) { state.retry(source) }
                        }
                        SocialLoad.Loading -> item(key = "loading:${source.id}") {
                            HardcoverLoadingLine("Loading ${source.label}…")
                        }
                        else -> Unit
                    }
                }
                val settled = shown.isNotEmpty() && shown.none { state.loads[it.id] == null || state.loads[it.id] == SocialLoad.Loading }
                when {
                    state.sources?.isEmpty() == true -> item(key = "none") { NoSources() }
                    entries.isEmpty() && settled -> item(key = "empty") { NothingYet(onOpenFriends) }
                }
                items(entries, key = { it.key }) { entry -> FeedCard(entry, onClick = { onOpenEntry(entry) }) }
            }
        }
    }
}

@Composable
private fun SourcePicker(state: SocialFeedState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val sources = state.sources.orEmpty()
    var open by remember { mutableStateOf(false) }
    val picked = sources.firstOrNull { it.id == state.filter }
    val menuWidth = rememberFieldMenuWidth()
    Box(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(menuWidth.field)
                .heightIn(min = 48.dp)
                .clip(CARD)
                .background(colors.surfaceContainer)
                .border(1.dp, colors.outlineVariant, CARD)
                .clickable(enabled = sources.size > 1, role = Role.DropdownList, onClickLabel = "Choose a source") { open = true }
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    picked?.label ?: "All sources",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (sources.size > 1) Icon(Icons.Filled.ExpandMore, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = menuWidth.menu) {
            PickerItem("All sources", "Everyone you follow", selected = state.filter == null) { state.pick(null); open = false }
            sources.forEach { source ->
                PickerItem(source.label, sourceLine(state, source), selected = state.filter == source.id) {
                    state.pick(source.id)
                    open = false
                }
            }
        }
    }
}

/** "People you follow" for Hardcover; "2 readers you follow" for a Kavita server. */
private fun sourceLine(state: SocialFeedState, source: SocialSource): String {
    val people = (state.loads[source.id] as? SocialLoad.Ready)?.value?.map { it.person.id }?.distinct()?.size
    return when (source.kind) {
        SocialKind.HARDCOVER -> "People you follow on Hardcover"
        SocialKind.ANILIST -> "People you follow on AniList"
        SocialKind.KAVITA -> when (people) {
            null -> "Readers on this server"
            1 -> "1 reader on this server"
            else -> "$people readers on this server"
        }
    }
}

@Composable
private fun PickerItem(title: String, line: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Column {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(line, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        trailingIcon = { if (selected) Icon(Icons.Filled.Check, contentDescription = "Selected") },
        onClick = onClick,
    )
}

/** One line of the feed: who, what they did, the book, and their review. */
@Composable
internal fun FeedCard(entry: SocialEntry, onClick: () -> Unit) {
    var spoilerShown by remember(entry.key) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(shape = CARD, color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.clickable(role = Role.Button, onClickLabel = "Open", onClick = onClick).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(entry.person.avatarUrl, entry.person.name, 32)
                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(entry.person.name) }
                            append(" ")
                            append(entry.verbText ?: entry.verb.phrase)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Muted(listOfNotNull(entry.source.kind.label, whenLabel(entry.at)).joinToString(" · "))
                }
                // issue #595 — where it came from, at a glance, now that the feed mixes sources.
                Box(Modifier.padding(start = 8.dp).clearAndSetSemantics { }) {
                    SiteBadge(entry.source.kind.brand(), 20)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(52.dp)) {
                    CoverImage(coverUrl = entry.coverUrl, contentDescription = null, aspectRatio = 2f / 3f)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    entry.author?.let { Muted(it) }
                    entry.rating?.let { Stars(it) }
                    entry.progress?.let { Muted("$it% through") }
                    entry.detail?.let { Muted(it) }
                    if (entry.library != null) InLibraryMark()
                }
            }
            ReviewText(entry, spoilerShown, onShow = { spoilerShown = true }, maxLines = 5)
        }
    }
}

/** A review's words, behind "This review gives away the plot." when it says it does. */
@Composable
internal fun ReviewText(entry: SocialEntry, spoilerShown: Boolean, onShow: () -> Unit, maxLines: Int) {
    val text = entry.text?.trim().orEmpty()
    if (text.isEmpty()) return
    if (entry.spoilers && !spoilerShown) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "This review gives away the plot.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onShow) { Text("Show") }
        }
    } else {
        Text(text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium.passage(), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun InLibraryMark() {
    Text(
        "In your library",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun NoSources() {
    Message(
        "Nothing to show yet",
        "Social shows what people you follow read and review. Sign in to Hardcover or AniList in Settings, " +
            "or add a Kavita server, to start.",
    )
}

@Composable
private fun NothingYet(onOpenFriends: () -> Unit) {
    Message(
        "No one to show yet",
        "Follow readers on Hardcover or AniList, or readers on your Kavita server in Friends, and what they read and review shows here.",
        action = "Open Friends" to onOpenFriends,
    )
}

@Composable
internal fun Message(title: String, text: String, action: Pair<String, () -> Unit>? = null) {
    Surface(shape = CARD, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            action?.let { (label, onClick) -> TextButton(onClick = onClick, modifier = Modifier.align(Alignment.End)) { Text(label) } }
        }
    }
}

internal fun whenLabel(at: String?): String? = SocialRules.whenLabel(at, Clock.System.now(), TimeZone.currentSystemDefault())

/** issue #595 — a feed source's badge. */
internal fun SocialKind.brand(): SiteBrand = when (this) {
    SocialKind.HARDCOVER -> SiteBrand.HARDCOVER
    SocialKind.KAVITA -> SiteBrand.KAVITA
    SocialKind.ANILIST -> SiteBrand.ANILIST
}
