package net.dexxicon.reader.shared.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.data.stats.CombinedReading
import net.dexxicon.reader.core.data.stats.StatsRepository
import net.dexxicon.reader.core.designsystem.nav.FloatingNavClearance
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.stats.FormatGroup
import net.dexxicon.reader.core.model.stats.LibraryStats
import net.dexxicon.reader.core.model.stats.NameCount
import net.dexxicon.reader.core.model.stats.MeMore
import net.dexxicon.reader.core.model.stats.ReadingStats
import net.dexxicon.reader.core.model.stats.HistoryRead
import net.dexxicon.reader.core.model.stats.StatsCard
import net.dexxicon.reader.core.model.stats.StatsCardTab
import net.dexxicon.reader.core.model.stats.twoColumns
import net.dexxicon.reader.core.data.stats.MeLimits
import net.dexxicon.reader.shared.nav.rememberFieldMenuWidth
import net.dexxicon.reader.shared.share.ShareButton
import kotlinx.datetime.TimeZone

/** Same breakpoint the app shell uses for its two-pane layouts. */
private val TWO_COLUMN_BREAKPOINT = 720.dp
internal val CARD_SHAPE = RoundedCornerShape(22.dp)
internal val TILE_SHAPE = RoundedCornerShape(18.dp)
private const val AUTHORS_SHOWN = 5
private const val GENRES_SHOWN = 8

/**
 * issue #455 — the Stats tab: "Me" (the user's own reading, added up across their servers) and
 * "My Server" (one server's library, picked from a menu). One column on a phone, two side by side
 * on an unfolded foldable or tablet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(
    state: StatsState,
    modifier: Modifier = Modifier,
    /** issue #535 — a book from Recent sessions or Page-turners. */
    onOpenBook: (serverId: String, bookId: String) -> Unit = { _, _ -> },
    /** issue #535 — Recent sessions' "See all sessions". */
    onOpenAllSessions: () -> Unit = {},
    /** issue #567 — share this month's (and last month's) reading; null hides the button. */
    onShareMonth: (() -> Unit)? = null,
    /** issue #568 — READING GOALS from Hardcover, at the top of Me. */
    goals: @Composable () -> Unit = {},
    /** issue #798 — Reading history's "See reading history", and one of its reads. */
    onOpenHistory: () -> Unit = {},
    onOpenRead: (HistoryRead) -> Unit = {},
    /** issue #799 — the CAWPILE card's "See scored reads". */
    onOpenScored: () -> Unit = {},
    /** issue #800 — Arrange cards, at the bottom of each tab. */
    onArrange: (StatsCardTab) -> Unit = {},
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= TWO_COLUMN_BREAKPOINT
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                TabSwitch(
                    current = state.tab,
                    onSelect = state::openTab,
                    modifier = if (wide) Modifier.width(300.dp) else Modifier.fillMaxWidth(),
                )
                if (wide && state.tab == StatsTab.SERVER && state.anyWithStats) {
                    ServerPicker(state, Modifier.widthIn(max = 340.dp))
                }
            }
            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = state::refresh,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = FloatingNavClearance),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    when {
                        !state.anyWithStats -> NoStatsYet()
                        state.tab == StatsTab.ME -> {
                            goals()
                            MeTab(state, wide, MeActions(onOpenBook, onOpenAllSessions, onOpenHistory, onOpenRead, onOpenScored), onShareMonth)
                            ArrangeCardsButton { onArrange(StatsCardTab.ME) }
                        }
                        else -> {
                            ServerTab(state, wide)
                            ArrangeCardsButton { onArrange(StatsCardTab.SERVER) }
                        }
                    }
                }
            }
        }
    }
}

// ---- Tabs -------------------------------------------------------------------------------------

@Composable
private fun TabSwitch(current: StatsTab, onSelect: (StatsTab) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .clip(RoundedCornerShape(26.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(26.dp))
            .padding(4.dp)
            .selectableGroup(),
    ) {
        StatsTab.entries.forEach { tab ->
            val selected = tab == current
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 42.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(if (selected) colors.primary else Color.Transparent)
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(tab) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    tab.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun NoStatsYet() {
    Text(
        "Stats come from BookOrbit and Grimmory servers. Add one in Settings › Servers to see yours here.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 16.dp),
    )
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().padding(vertical = 64.dp), Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun Problem(message: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        TextButton(onClick = onRetry) { Text("Try again") }
    }
}

/**
 * issue #800 — a tab's cards in the reader's order: one column on a phone; on a wide screen two,
 * filled in order, left then right. Nothing switched on: a line saying how to bring them back.
 */
@Composable
private fun ArrangedCards(cards: List<@Composable () -> Unit>, wide: Boolean) {
    if (cards.isEmpty()) {
        Text(
            "Every card on this tab is switched off. Use Arrange cards to show them again.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 16.dp),
        )
        return
    }
    if (wide) {
        val (left, right) = twoColumns(cards)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) { left.forEach { it() } }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) { right.forEach { it() } }
        }
    } else {
        cards.forEach { it() }
    }
}

/** issue #800 — Arrange cards, under a tab's last card. */
@Composable
private fun ArrangeCardsButton(onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FilledTonalButton(onClick = onClick, modifier = Modifier.heightIn(min = 44.dp)) {
            Icon(Icons.Filled.DragHandle, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Arrange cards", fontWeight = FontWeight.Bold)
        }
        Text(
            "Show, hide and reorder the cards on this tab.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

// ---- Me ---------------------------------------------------------------------------------------

/** What the Me tab's cards open. */
private class MeActions(
    val onOpenBook: (serverId: String, bookId: String) -> Unit,
    val onOpenAllSessions: () -> Unit,
    val onOpenHistory: () -> Unit,
    val onOpenRead: (HistoryRead) -> Unit,
    val onOpenScored: () -> Unit,
)

@Composable
private fun MeTab(
    state: StatsState,
    wide: Boolean,
    actions: MeActions,
    onShareMonth: (() -> Unit)?,
) {
    // issue #506 — Year in Review, from 20 December to 20 January.
    val storyYear = state.storyYear
    val review = state.review
    if (storyYear != null && review != null) {
        YearBanner(storyYear, review, onOpen = state::showStory)
        YearLeftOutNote(review)
    }
    when (val me = state.me) {
        is Load.Loading -> Loading()
        is Load.Failed -> Problem(me.message, state::refresh)
        is Load.Ready -> {
            val reading = me.value
            // issue #567 — the month's share sits beside where the numbers come from.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SourceLine(reading) }
                onShareMonth?.let { ShareButton(onClick = it) }
            }
            val extra = (state.more as? Load.Ready)?.value
            // Year in Review's own note already names the servers the account can't see.
            if (extra != null && storyYear == null) MeLeftOutNote(extra.noPermission)
            val userTypes = reading.servers.map { it.type }.toSet()
            val cards = meCards(reading, extra?.more ?: MeMore.EMPTY, userTypes, state, actions)
            ArrangedCards(state.meOrder.shown.mapNotNull { cards[it] }, wide)
        }
    }
}

/**
 * issues #535, #798, #799, #800 — Me's cards by name. A card with nothing to show is left out,
 * whatever Arrange Stats says.
 */
private fun meCards(
    reading: CombinedReading,
    more: MeMore,
    userTypes: Set<ServerType>,
    state: StatsState,
    actions: MeActions,
): Map<StatsCard, @Composable () -> Unit> {
    val zone = TimeZone.currentSystemDefault()
    val today = state.todayDate
    val cards = LinkedHashMap<StatsCard, @Composable () -> Unit>()
    cards[StatsCard.PROGRESS] = { ProgressCard(reading.stats) }
    cards[StatsCard.YEAR_TILES] = { MeTiles(reading.stats, state.year) }
    cards[StatsCard.FINISHED_PER_MONTH] = { MonthChart(reading.stats, state.year) }
    val history = state.historyOverview
    // The history cards come from BookOrbit alone: named when other servers add to Me too.
    val bookOrbitLabel = if (userTypes.size > 1) "BookOrbit" else null
    if (history != null && history.anyReads) {
        cards[StatsCard.READING_HISTORY] = { ReadingHistoryCard(history, bookOrbitLabel, actions.onOpenHistory, actions.onOpenRead) }
    }
    if (history != null && history.cawpile.isNotEmpty()) {
        cards[StatsCard.CAWPILE] = { CawpileCard(history.cawpile, bookOrbitLabel, today.year, actions.onOpenRead, actions.onOpenScored) }
    }
    more.goal?.let { cards[StatsCard.GOAL] = { GoalCard(it.value, sourceLabel(it, userTypes)) } }
    more.time?.let { cards[StatsCard.READING_TIME] = { ReadingTimeCard(it.value, sourceLabel(it, userTypes), readingTimeNote(state.timeSince, today.year)) } }
    more.recent?.let {
        cards[StatsCard.RECENT_SESSIONS] = {
            RecentSessionsCard(it.value, sourceLabel(it, userTypes), today, zone, actions.onOpenBook, actions.onOpenAllSessions)
        }
    }
    more.rhythm?.let { cards[StatsCard.RHYTHM] = { RhythmCard(it.value, sourceLabel(it, userTypes)) } }
    more.funnel?.let { cards[StatsCard.FUNNEL] = { FunnelCard(it.value, sourceLabel(it, userTypes)) } }
    more.latency?.let { cards[StatsCard.LATENCY] = { LatencyCard(it.value, sourceLabel(it, userTypes)) } }
    more.genres?.let { cards[StatsCard.GENRE_TIME] = { GenresTimeCard(it.value.take(MeLimits.GENRES), sourceLabel(it, userTypes)) } }
    more.ratings?.takeIf { it.value.average != null }?.let { cards[StatsCard.RATINGS] = { RatingsCard(it.value, sourceLabel(it, userTypes)) } }
    more.pageTurners?.let { cards[StatsCard.PAGE_TURNERS] = { PageTurnersCard(it.value, sourceLabel(it, userTypes), actions.onOpenBook) } }
    return cards
}

@Composable
private fun SourceLine(reading: CombinedReading) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val text = when (reading.servers.size) {
            0 -> "No server answered"
            1 -> "From ${reading.servers.single().displayName}"
            else -> "Across your ${reading.servers.size} servers"
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        if (reading.failed.isNotEmpty()) {
            Text(
                "Couldn't reach " + reading.failed.joinToString { it.first.displayName } + " · pull down to retry",
                style = MaterialTheme.typography.labelMedium,
                color = colors.error,
            )
        }
    }
}

@Composable
private fun ProgressCard(stats: ReadingStats) {
    val colors = MaterialTheme.colorScheme
    StatCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            val average = stats.averageProgress
            Box(
                Modifier.size(112.dp).clearAndSetSemantics {
                    contentDescription = if (average == null) "No progress yet" else "Average progress ${formatPercent(average)}"
                },
                contentAlignment = Alignment.Center,
            ) {
                val track = colors.surfaceContainerHighest
                val accent = colors.primary
                Canvas(Modifier.fillMaxSize().padding(5.dp)) {
                    val stroke = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(track, 0f, 360f, useCenter = false, style = stroke)
                    if (average != null && average > 0) {
                        drawArc(accent, -90f, (360 * average / 100).toFloat().coerceAtMost(360f), useCenter = false, style = stroke)
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        average?.let(::formatPercent) ?: "–",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text("avg progress", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                FigureRow("Started", stats.started)
                FigureRow("In progress", stats.inProgress)
                FigureRow("Finished", stats.finished, accent = true)
            }
        }
    }
}

@Composable
private fun FigureRow(label: String, value: Int, accent: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
        Text(
            formatCount(value),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
            color = if (accent) colors.primary else colors.onSurface,
        )
    }
}

@Composable
private fun MeTiles(stats: ReadingStats, year: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatTile(formatCount(stats.finishedIn(year)), "Finished in $year", Modifier.weight(1f))
        val best = stats.bestMonth
        StatTile(
            value = best?.let { if (it.year == year) monthName(it.month) else "${monthName(it.month)} ${it.year}" } ?: "–",
            label = best?.let { "Best month · ${it.count} ${if (it.count == 1) "book" else "books"}" } ?: "Best month",
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MonthChart(stats: ReadingStats, year: Int) {
    val colors = MaterialTheme.colorScheme
    val bars = monthBars(stats, year)
    val max = bars.max().coerceAtLeast(1)
    StatCard {
        CardTitle("Finished per month", trailing = year.toString())
        val summary = bars.withIndex().filter { it.value > 0 }
            .joinToString { "${monthName(it.index + 1)} ${it.value}" }
            .ifEmpty { "none yet" }
        Column(
            Modifier.clearAndSetSemantics { contentDescription = "Books finished per month in $year: $summary" },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                bars.forEach { count ->
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (count > 0) {
                            Text(count.toString(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(if (count > 0) 88.dp * count / max else 4.dp)
                                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 3.dp, bottomEnd = 3.dp))
                                .background(if (count > 0) colors.primary else colors.surfaceContainerHighest),
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..12).forEach { month ->
                    Text(
                        monthName(month).take(1),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

// ---- My Server --------------------------------------------------------------------------------

@Composable
private fun ServerTab(state: StatsState, wide: Boolean) {
    if (!wide) ServerPicker(state, Modifier.fillMaxWidth())
    val server = state.selected ?: return
    when (val library = state.library(server.id)) {
        is Load.Loading -> Loading()
        is Load.Failed -> Problem(library.message, state::refresh)
        is Load.Ready -> {
            val cards = serverCards(library.value)
            ArrangedCards(state.serverOrder.shown.mapNotNull { cards[it] }, wide)
        }
    }
}

/** issue #800 — My Server's cards by name; one with nothing to show is left out. */
private fun serverCards(stats: LibraryStats): Map<StatsCard, @Composable () -> Unit> {
    val cards = LinkedHashMap<StatsCard, @Composable () -> Unit>()
    cards[StatsCard.LIBRARY_TOTALS] = {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { LibraryTotals(stats) }
    }
    if (stats.formatGroups.isNotEmpty()) cards[StatsCard.FORMATS] = { FormatsCard(stats) }
    if (stats.topAuthors.isNotEmpty()) cards[StatsCard.TOP_AUTHORS] = { TopAuthorsCard(stats.topAuthors) }
    if (stats.genres.isNotEmpty()) cards[StatsCard.GENRES] = { GenresCard(stats.genres) }
    if (stats.peakYear != null) cards[StatsCard.PUBLICATION_YEARS] = { YearsCard(stats) }
    return cards
}

private fun typeLabel(type: ServerType): String = when (type) {
    ServerType.BOOKORBIT -> "BookOrbit"
    ServerType.GRIMMORY -> "Grimmory"
    ServerType.KOMGA -> "Komga"
    ServerType.KAVITA -> "Kavita"
    ServerType.AUDIOBOOKSHELF -> "Audiobookshelf"
    ServerType.CALIBRE -> "Calibre"
    ServerType.STUMP -> "Stump"
    ServerType.CODEX -> "Codex"
    ServerType.WEBDAV -> "WebDAV"
    ServerType.STORYTELLER -> "Storyteller"
    ServerType.GENERIC -> "OPDS"
}

@Composable
private fun ServerBadge(server: Server, enabled: Boolean) {
    val colors = MaterialTheme.colorScheme
    val letters = typeLabel(server.type).take(2).uppercase()
    Box(
        Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .then(
                if (enabled) {
                    Modifier.background(colors.primary)
                } else {
                    Modifier.border(1.5.dp, colors.outlineVariant, RoundedCornerShape(8.dp))
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            letters,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (enabled) colors.onPrimary else colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun ServerPicker(state: StatsState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val selected = state.selected ?: return
    var open by remember { mutableStateOf(false) }
    val menuWidth = rememberFieldMenuWidth()
    Box(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(menuWidth.field)
                .heightIn(min = 52.dp)
                .clip(TILE_SHAPE)
                .background(colors.surfaceContainer)
                .border(1.dp, colors.outlineVariant, TILE_SHAPE)
                .clickable(role = Role.DropdownList, onClickLabel = "Choose a server") { open = true }
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ServerBadge(selected, enabled = true)
            Column(Modifier.weight(1f)) {
                Text(
                    selected.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(typeLabel(selected.type), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            Icon(Icons.Filled.ExpandMore, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = menuWidth.menu) {
            state.servers.forEach { server ->
                val hasStats = StatsRepository.hasStats(server)
                DropdownMenuItem(
                    enabled = hasStats,
                    leadingIcon = { ServerBadge(server, enabled = hasStats) },
                    text = {
                        Column {
                            Text(server.displayName, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (hasStats) typeLabel(server.type) else "${typeLabel(server.type)} · no server stats yet",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    },
                    trailingIcon = if (server.id == selected.id) {
                        { Icon(Icons.Filled.Check, contentDescription = "Selected", tint = colors.primary) }
                    } else {
                        null
                    },
                    onClick = {
                        open = false
                        state.select(server)
                    },
                )
            }
        }
    }
}

@Composable
private fun LibraryTotals(stats: LibraryStats) {
    val colors = MaterialTheme.colorScheme
    StatCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("BOOKS", style = MaterialTheme.typography.labelMedium, letterSpacing = 0.8.sp, color = colors.onSurfaceVariant)
                Text(formatCount(stats.books), fontSize = 52.sp, lineHeight = 52.sp, fontWeight = FontWeight.ExtraBold)
            }
            stats.storageBytes?.let { bytes ->
                Column(horizontalAlignment = Alignment.End) {
                    Text(formatBytes(bytes), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("on the server", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatTile(formatCount(stats.authors), "Authors", Modifier.weight(1f))
        StatTile(formatCount(stats.series), "Series", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatTile(formatCount(stats.publishers), "Publishers", Modifier.weight(1f))
        StatTile(formatCount(stats.languages), "Languages", Modifier.weight(1f))
    }
}

@Composable
private fun groupColor(group: FormatGroup): Color {
    // The theme's own secondary and tertiary are too close to its primary to tell apart in a
    // bar, so comics and audiobooks get hues of their own, lighter on a dark background.
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return when (group) {
        FormatGroup.EBOOKS -> MaterialTheme.colorScheme.primary
        FormatGroup.COMICS -> if (dark) Color(0xFFF0A24B) else Color(0xFFC46A12)
        FormatGroup.AUDIOBOOKS -> if (dark) Color(0xFF8FB4FF) else Color(0xFF3F63C4)
        FormatGroup.OTHER -> MaterialTheme.colorScheme.outline
    }
}

@Composable
private fun FormatsCard(stats: LibraryStats) {
    val groups = stats.formatGroups
    if (groups.isEmpty()) return
    StatCard {
        CardTitle("Formats")
        Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            groups.forEach { Box(Modifier.weight(it.count.toFloat().coerceAtLeast(1f)).fillMaxHeight().background(groupColor(it.group))) }
        }
        groups.forEach { group ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(groupColor(group.group)))
                Column(Modifier.weight(1f)) {
                    Text(group.group.label, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        group.formats.joinToString(" · ") { "${it.name.uppercase()} ${it.count}" },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(formatCount(group.count), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun TopAuthorsCard(authors: List<NameCount>) {
    if (authors.isEmpty()) return
    var all by remember(authors) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val top = authors.first().count.coerceAtLeast(1)
    StatCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Top authors", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (authors.size > AUTHORS_SHOWN) {
                TextButton(onClick = { all = !all }) { Text(if (all) "Show fewer" else "See all (${authors.size})") }
            }
        }
        (if (all) authors else authors.take(AUTHORS_SHOWN)).forEach { author ->
            Column(
                Modifier.semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(author.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(author.count.toString(), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                }
                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(colors.surfaceContainerHighest)) {
                    Box(Modifier.fillMaxWidth(author.count.toFloat() / top).fillMaxHeight().clip(CircleShape).background(colors.primary))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenresCard(genres: List<NameCount>) {
    if (genres.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    StatCard {
        CardTitle("Genres")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            genres.take(GENRES_SHOWN).forEach { genre ->
                Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceContainerHighest) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(genre.name, style = MaterialTheme.typography.bodyMedium)
                        Text(genre.count.toString(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = colors.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun YearsCard(stats: LibraryStats) {
    val peak = stats.peakYear ?: return
    StatCard {
        CardTitle("Publication years")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            YearFigure(peak.year.toString(), "Peak year (${peak.count})", Modifier.weight(1f))
            YearFigure(stats.oldestYear.toString(), "Oldest", Modifier.weight(1f))
            YearFigure(stats.newestYear.toString(), "Newest", Modifier.weight(1f))
        }
    }
}

@Composable
private fun YearFigure(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---- Building blocks --------------------------------------------------------------------------

@Composable
internal fun StatCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = CARD_SHAPE, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun CardTitle(title: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (trailing != null) {
            Text(trailing, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun StatTile(value: String, label: String, modifier: Modifier = Modifier) {
    Surface(shape = TILE_SHAPE, color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.semantics(mergeDescendants = true) {}) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }
}
