package net.dexxicon.reader.shared.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.stats.HistoryLoad
import net.dexxicon.reader.core.data.stats.ReadingHistoryRepository
import net.dexxicon.reader.core.data.stats.ReadsQuery
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.stats.HistoryMonth
import net.dexxicon.reader.core.model.stats.HistoryPeriod
import net.dexxicon.reader.core.model.stats.HistoryRead
import net.dexxicon.reader.core.model.stats.HistoryRecordKind
import net.dexxicon.reader.core.model.stats.HistorySummary
import net.dexxicon.reader.core.model.stats.ReadOutcome
import net.dexxicon.reader.shared.library.LibrarySearchField

// issue #798 — Reading history: the summary of a year or part of one, its reads month by month,
// and one read's page (canvas page history798, screens 2 to 4).

/** A screen under Stats: the back pill and a title, then what scrolls. */
@Composable
internal fun HistoryFrame(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HistoryHeader(title, onBack)
                content()
            }
        }
    }
}

@Composable
private fun HistoryHeader(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        BackPill(onBack)
        Spacer(Modifier.width(12.dp))
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
    }
}

@Composable
private fun CenteredNote(text: String, onRetry: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (onRetry != null) TextButton(onClick = onRetry) { Text("Try again") }
    }
}

@Composable
private fun Spinner() {
    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), Alignment.Center) { CircularProgressIndicator() }
}

/** A labelled dropdown as wide as its field, the app's pattern for a choice of several. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> FieldDropdown(
    label: String,
    value: String,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val open = expanded && enabled
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { if (enabled) expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

// ---- The summary ------------------------------------------------------------------------------

/** issue #798 — Reading history's servers, period and summary. */
class ReadingHistoryState(
    private val repository: ReadingHistoryRepository,
    initialServerId: String?,
    private val scope: CoroutineScope,
    private val thisYear: Int,
) {
    var servers by mutableStateOf<List<Server>>(emptyList())
        private set
    var server by mutableStateOf<Server?>(null)
        private set
    var period by mutableStateOf(HistoryPeriod(thisYear))
        private set
    var summary by mutableStateOf<HistoryLoad<HistorySummary>?>(null)
        private set
    var noServers by mutableStateOf(false)
        private set

    /** The years the Year dropdown lists: only years with reads, newest first. */
    var years by mutableStateOf(listOf(thisYear))
        private set
    private var job: Job? = null

    init {
        scope.launch {
            servers = repository.historyServers()
            server = servers.firstOrNull { it.id == initialServerId } ?: servers.firstOrNull()
            if (server == null) noServers = true else load(pickYear = true)
        }
        // A read changed or removed on its page counts again here.
        scope.launch { repository.version.drop(1).collect { load(pickYear = false) } }
    }

    fun select(server: Server) {
        if (server.id == this.server?.id) return
        this.server = server
        period = HistoryPeriod(thisYear)
        load(pickYear = true)
    }

    /** A year, or null for every year (which has no quarters). */
    fun chooseYear(year: Int?) {
        period = HistoryPeriod(year, if (year == null) null else period.quarter)
        load(pickYear = false)
    }

    fun chooseQuarter(quarter: Int?) {
        if (period.year == null) return
        period = HistoryPeriod(period.year, quarter)
        load(pickYear = false)
    }

    fun retry() = load(pickYear = false)

    /** [pickYear]: when this year has no reads, the newest year that has some. */
    private fun load(pickYear: Boolean) {
        val s = server ?: return
        job?.cancel()
        if (summary !is HistoryLoad.Ready) summary = null
        job = scope.launch {
            var result = repository.summary(s, period)
            val ready = (result as? HistoryLoad.Ready)?.value
            if (ready != null && ready.years.isNotEmpty()) {
                years = ready.years.map { it.first }
                val newest = ready.years.first().first
                if (pickYear && period.year != null && period.year !in years) {
                    period = HistoryPeriod(newest)
                    result = repository.summary(s, period)
                }
            }
            summary = result
        }
    }
}

/** issue #798 — Reading history: a year or part of one, in figures, by month, and its records. */
@Composable
fun ReadingHistoryScreen(
    repository: ReadingHistoryRepository,
    serverId: String?,
    thisYear: Int,
    onBack: () -> Unit,
    onOpenReads: (serverId: String, period: HistoryPeriod) -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(serverId) { ReadingHistoryState(repository, serverId, scope, thisYear) }
    HistoryFrame("Reading history", onBack) {
        if (state.noServers) {
            CenteredNote("Reading history comes from BookOrbit 3.13.0 and later. None of your servers has it.")
            return@HistoryFrame
        }
        val server = state.server
        if (state.servers.size > 1 && server != null) {
            FieldDropdown(
                label = "Server",
                value = server.displayName,
                options = state.servers,
                optionLabel = { it.displayName },
                onSelect = state::select,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        PeriodDropdowns(state)
        when (val load = state.summary) {
            null -> Spinner()
            is HistoryLoad.Failed -> CenteredNote(load.message, onRetry = state::retry)
            is HistoryLoad.Ready -> {
                if (load.offline) Muted("Offline: showing what was last loaded.")
                SummaryBody(load.value, onOpenBook = { bookId -> server?.let { onOpenBook(it.id, bookId) } })
                val all = load.value.allReads
                if (all > 0 && server != null) {
                    androidx.compose.material3.Button(
                        onClick = { onOpenReads(server.id, state.period) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                    ) {
                        Text(if (all == 1) "See the 1 read" else "See all ${formatCount(all)} reads", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun PeriodDropdowns(state: ReadingHistoryState) {
    val years: List<Int?> = state.years + listOf(null)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FieldDropdown(
            label = "Year",
            value = state.period.year?.toString() ?: "All years",
            options = years,
            optionLabel = { it?.toString() ?: "All years" },
            onSelect = state::chooseYear,
            modifier = Modifier.weight(1f),
        )
        val quarters: List<Int?> = listOf(null, 1, 2, 3, 4)
        FieldDropdown(
            label = "Part of the year",
            value = state.period.quarter?.let(HistoryPeriod::quarterName) ?: "Whole year",
            options = quarters,
            optionLabel = { it?.let(HistoryPeriod::quarterName) ?: "Whole year" },
            onSelect = state::chooseQuarter,
            enabled = state.period.year != null,
            modifier = Modifier.weight(1.4f),
        )
    }
}

@Composable
private fun SummaryBody(summary: HistorySummary, onOpenBook: (String) -> Unit) {
    val figures = listOf(
        Triple(formatCount(summary.books), "Books read", true),
        Triple(formatCount(summary.rereads), "Re-reads", false),
        Triple(formatCount(summary.pages.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()), "Pages", false),
        Triple(hoursShort(summary.seconds), "Reading time", false),
        Triple(formatCount(summary.daysRead), "Days read", false),
        Triple(
            summary.averageRating?.let { "${formatRating(it)} ★" } ?: "–",
            if (summary.averageRating == null) "Average rating" else "Average, ${formatCount(summary.ratedReads)} rated",
            false,
        ),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        figures.chunked(3).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (value, label, accent) -> SummaryFigure(value, label, accent, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
    if (summary.monthReads.isNotEmpty()) MonthReads(summary)
    if (summary.records.isNotEmpty()) Records(summary, onOpenBook)
    listOfNotNull(notCountedLine(summary), devicesLine(summary)).joinToString(" ").takeIf { it.isNotEmpty() }?.let { Muted(it) }
}

@Composable
private fun SummaryFigure(value: String, label: String, accent: Boolean, modifier: Modifier) {
    Surface(shape = TILE_SHAPE, color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.semantics(mergeDescendants = true) {}) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }
}

@Composable
private fun MonthReads(summary: HistorySummary) {
    val colors = MaterialTheme.colorScheme
    val counts = summary.monthReads
    val max = counts.max().coerceAtLeast(1)
    val inPeriod = summary.period.months
    StatCard {
        val goal = summary.goal
        CardTitle("Reads by month", trailing = goal?.let { "Goal: ${formatCount(it.reached)} of ${plural(it.target, "book")}" })
        val spoken = counts.withIndex().filter { it.value > 0 }.joinToString { "${monthName(it.index + 1)} ${it.value}" }.ifEmpty { "none" }
        Column(Modifier.clearAndSetSemantics { contentDescription = "Reads by month: $spoken" }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth().height(80.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                counts.forEachIndexed { i, count ->
                    val shown = (i + 1) in inPeriod
                    Box(
                        Modifier
                            .weight(1f)
                            .height(if (count > 0) 72.dp * count / max else 4.dp)
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
                            .background(
                                when {
                                    !shown || count == 0 -> colors.surfaceContainerHighest
                                    count == max -> colors.primary
                                    else -> colors.primary.copy(alpha = 0.5f)
                                },
                            ),
                    )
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

@Composable
private fun Records(summary: HistorySummary, onOpenBook: (String) -> Unit) {
    StatCard {
        Text("Records", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        HistoryRecordKind.entries.forEach { kind ->
            val record = summary.records[kind] ?: return@forEach
            val bookId = record.bookId
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(if (bookId != null) Modifier.clickable(onClickLabel = "Open ${record.title}") { onOpenBook(bookId) } else Modifier)
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SmallCover(record.coverUrl, Modifier.size(width = 30.dp, height = 44.dp).clip(RoundedCornerShape(4.dp)))
                Column(Modifier.weight(1f)) {
                    SectionLabel(recordLabel(kind))
                    Text(record.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(recordValue(kind, record.value), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
            }
        }
    }
}

// ---- The reads --------------------------------------------------------------------------------

/** issue #798 — one period's reads, a page at a time, with search, Show and Order. */
class ReadsListState(
    private val repository: ReadingHistoryRepository,
    private val serverId: String,
    val period: HistoryPeriod,
    private val scope: CoroutineScope,
) {
    var show by mutableStateOf(ReadsShow.ALL)
        private set
    var newestFirst by mutableStateOf(true)
        private set
    var search by mutableStateOf("")
        private set

    /** The reads loaded so far, by [HistoryRead.key], in the list's order. */
    val keys = mutableStateListOf<String>()
    var months by mutableStateOf<List<HistoryMonth>>(emptyList())
        private set
    var total by mutableStateOf(0)
        private set
    var loading by mutableStateOf(true)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var offline by mutableStateOf(false)
        private set
    private var server: Server? = null
    private var job: Job? = null

    init {
        reload(debounce = false)
        // A removed read leaves the list.
        scope.launch {
            repository.reads.collect { known -> keys.retainAll { it in known } }
        }
    }

    fun chooseShow(value: ReadsShow) {
        if (value == show) return
        show = value
        reload(debounce = false)
    }

    fun chooseOrder(newest: Boolean) {
        if (newest == newestFirst) return
        newestFirst = newest
        reload(debounce = false)
    }

    fun searchFor(text: String) {
        search = text
        reload(debounce = true)
    }

    fun retry() = reload(debounce = false)

    private fun query() = ReadsQuery(period, show.outcomes, search, newestFirst)

    private fun reload(debounce: Boolean) {
        job?.cancel()
        loading = true
        error = null
        job = scope.launch {
            if (debounce) delay(SEARCH_PAUSE_MS)
            val s = server ?: repository.historyServer(serverId).also { server = it }
            if (s == null) {
                error = "This server has no reading history."
                loading = false
                return@launch
            }
            when (val load = repository.page(s, query(), 0)) {
                is HistoryLoad.Failed -> error = load.message
                is HistoryLoad.Ready -> {
                    keys.clear()
                    keys += load.value.items.map { it.key }
                    months = load.value.months.orEmpty()
                    total = load.value.total
                    offline = load.offline
                }
            }
            loading = false
        }
    }

    /** The next page, once the list nears its end. */
    fun loadMore() {
        val s = server ?: return
        if (loading || loadingMore || keys.size >= total) return
        loadingMore = true
        val from = keys.size
        val q = query()
        scope.launch {
            val load = repository.page(s, q, from)
            if (load is HistoryLoad.Ready && q == query() && keys.size == from) {
                keys += load.value.items.map { it.key }.filterNot { it in keys }
                // A short page means the server has no more, whatever the total said.
                if (load.value.items.isEmpty()) total = keys.size
            }
            loadingMore = false
        }
    }

    private companion object {
        const val SEARCH_PAUSE_MS = 350L
    }
}

/** issue #798 — a period's reads by month, newest first unless Order says otherwise. */
@Composable
fun ReadsScreen(
    repository: ReadingHistoryRepository,
    serverId: String,
    period: HistoryPeriod,
    thisYear: Int,
    onBack: () -> Unit,
    onOpenRead: (HistoryRead) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(serverId, period) { ReadsListState(repository, serverId, period, scope) }
    val known by repository.reads.collectAsState()
    val reads = state.keys.mapNotNull { known[it] }
    val listState = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 6
        }
    }
    LaunchedEffect(nearEnd, state.keys.size, state.loading) { if (nearEnd) state.loadMore() }

    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                state = listState,
                modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "head") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HistoryHeader(periodTitle(period), onBack)
                        LibrarySearchField(
                            query = state.search,
                            placeholder = "Search titles and authors",
                            onQueryChange = state::searchFor,
                            modifier = Modifier.padding(start = 0.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FieldDropdown(
                                label = "Show",
                                value = state.show.label,
                                options = ReadsShow.entries,
                                optionLabel = { it.label },
                                onSelect = state::chooseShow,
                                modifier = Modifier.weight(1f),
                            )
                            FieldDropdown(
                                label = "Order",
                                value = if (state.newestFirst) "Newest first" else "Oldest first",
                                options = listOf(true, false),
                                optionLabel = { if (it) "Newest first" else "Oldest first" },
                                onSelect = state::chooseOrder,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (state.offline) Muted("Offline: showing what was last loaded.")
                    }
                }
                val error = state.error
                when {
                    state.loading && reads.isEmpty() -> item(key = "loading") { Spinner() }
                    error != null -> item(key = "error") { CenteredNote(error, onRetry = state::retry) }
                    reads.isEmpty() -> item(key = "empty") {
                        CenteredNote(if (state.search.isBlank()) "No reads here." else "No reads match “${state.search.trim()}”.")
                    }
                    else -> readGroups(reads, state.months, withYear = period.year == null, thisYear = thisYear, onOpenRead = onOpenRead)
                }
                if (state.loadingMore) item(key = "more") { Spinner() }
            }
        }
    }
}

/** The reads under month headings, in the order given. */
private fun androidx.compose.foundation.lazy.LazyListScope.readGroups(
    reads: List<HistoryRead>,
    months: List<HistoryMonth>,
    withYear: Boolean,
    thisYear: Int,
    onOpenRead: (HistoryRead) -> Unit,
) {
    val groups = reads.groupBy(::monthKey)
    groups.forEach { (key, rows) ->
        item(key = "month-$key") {
            val month = months.firstOrNull { it.key == key }
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 2.dp).semantics(mergeDescendants = true) { heading() },
                verticalAlignment = Alignment.Bottom,
            ) {
                SectionLabel(monthHeading(key, withYear), Modifier.weight(1f))
                month?.let { Text(monthSum(it), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        items(rows, key = { it.key }) { read -> ReadListRow(read, thisYear) { onOpenRead(read) } }
    }
}

/** A read in the reads list: cover, title and its tag, author, when and how long; stars and score. */
@Composable
private fun ReadListRow(read: HistoryRead, thisYear: Int, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Open this read", onClick = onClick)
            .padding(vertical = 6.dp)
            .alpha(if (read.outcome == ReadOutcome.ABANDONED) 0.62f else 1f)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SmallCover(read.coverUrl, Modifier.size(width = 40.dp, height = 58.dp).clip(RoundedCornerShape(5.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    read.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                readTag(read)?.let { Tag(it) }
            }
            if (read.authors.isNotEmpty()) {
                Text(read.authors.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(readLine(read, thisYear), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            HalfStars(read.rating, size = 13.dp)
            read.cawpile?.let { ScoreChip(it.score) }
        }
    }
}

@Composable
private fun Tag(text: String) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 7.dp, vertical = 1.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** issue #799 — every scored read behind the CAWPILE card, newest first. */
@Composable
fun ScoredReadsScreen(
    repository: ReadingHistoryRepository,
    thisYear: Int,
    onBack: () -> Unit,
    onOpenRead: (HistoryRead) -> Unit,
) {
    val scored by repository.scored.collectAsState()
    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "head") { HistoryHeader("Scored reads", onBack) }
                if (scored.isEmpty()) {
                    item(key = "empty") { CenteredNote("No read has CAWPILE scores yet.") }
                } else {
                    readGroups(scored, emptyList(), withYear = true, thisYear = thisYear, onOpenRead = onOpenRead)
                }
            }
        }
    }
}

// ---- One read ---------------------------------------------------------------------------------

@Composable
internal fun ReadFigures(read: HistoryRead) {
    val figures = listOf(
        (readDays(read)?.let { formatDays(it) } ?: "–") to "Took",
        (read.seconds.takeIf { it > 0 }?.let { formatSessionLength(it) } ?: "–") to "Reading",
        formatCount(read.sessions) to "Sittings",
        (read.pageCount?.let { formatCount(it) } ?: "–") to "Pages",
    )
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        figures.forEach { (value, label) ->
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Column(Modifier.padding(horizontal = 6.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** A highlight or journal entry made during a read, with its colour down the side. */
@Composable
internal fun MarkRow(text: String, color: androidx.compose.ui.graphics.Color) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(color))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
    }
}
