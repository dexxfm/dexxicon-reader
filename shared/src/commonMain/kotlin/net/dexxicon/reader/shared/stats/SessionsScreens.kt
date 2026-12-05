package net.dexxicon.reader.shared.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import net.dexxicon.reader.core.data.stats.ReadingSessionsRepository
import net.dexxicon.reader.core.data.stats.SessionsEverywhere
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.model.stats.BookReading
import net.dexxicon.reader.core.model.stats.ReadingSession
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

// issue #535 — the session lists: one book's every sitting ("Book details · sessions" in the
// mockup), and every book's sittings of the last few weeks (Me's "See all sessions").

@OptIn(ExperimentalTime::class)
private fun localToday(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

/** The footnote under a book's session list, from the mockup. */
const val BOOK_SESSIONS_NOTE = "From the server, so sittings in its own reader, KOReader or Kobo show here too."

/** The footnote under every book's session list. */
const val ALL_SESSIONS_NOTE = "From your servers, so sittings in their own readers, KOReader or Kobo show here too."

/** A book's sessions, shared with its "Your reading" section through the repository's cache. */
class BookSessionsState(
    private val repository: ReadingSessionsRepository,
    private val serverId: String,
    private val bookId: String,
    private val scope: CoroutineScope,
) {
    var reading by mutableStateOf<Load<BookReading>>(Load.Loading)
        private set

    init {
        load(refresh = false)
    }

    fun retry() = load(refresh = true)

    private fun load(refresh: Boolean) {
        reading = Load.Loading
        scope.launch {
            reading = repository.forBook(serverId, bookId, refresh)?.let { Load.Ready(it) }
                ?: Load.Failed("Couldn't load this book's sessions")
        }
    }
}

@Composable
fun BookSessionsScreen(
    repository: ReadingSessionsRepository,
    serverId: String,
    bookId: String,
    bookTitle: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(serverId, bookId) { BookSessionsState(repository, serverId, bookId, scope) }
    BookSessionsContent(state.reading, bookTitle, onBack, onRetry = state::retry)
}

/** The screen itself, apart from loading, so a preview can feed it. */
@Composable
fun BookSessionsContent(
    reading: Load<BookReading>,
    bookTitle: String,
    onBack: () -> Unit,
    onRetry: () -> Unit = {},
    today: LocalDate = localToday(),
    zone: TimeZone = TimeZone.currentSystemDefault(),
) {
    val subtitle = (reading as? Load.Ready)?.value?.let { sessionsSubtitle(bookTitle, it) } ?: bookTitle
    SessionsFrame(title = "Sessions", subtitle = subtitle, onBack = onBack) {
        when (reading) {
            is Load.Loading -> Centered { CircularProgressIndicator() }
            is Load.Failed -> Centered {
                Text(reading.message, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                TextButton(onClick = onRetry) { Text("Try again") }
            }
            is Load.Ready -> {
                val sessions = reading.value.sessions
                if (sessions.isEmpty()) {
                    Centered { Text("No sessions yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else {
                    SessionListCard {
                        sessions.forEachIndexed { i, session ->
                            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            BookSessionRow(session, today, zone)
                        }
                    }
                    Footnote(BOOK_SESSIONS_NOTE)
                }
            }
        }
    }
}

/** One sitting in a book's list: when, the progress range and where, and how long. */
@Composable
private fun BookSessionRow(session: ReadingSession, today: LocalDate, zone: TimeZone) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(formatWhen(session.startedAt, today, zone), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            sessionDetail(session).takeIf { it.isNotEmpty() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(formatSessionLength(session.durationSeconds), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
    }
}

/**
 * Every book's sessions of the last [WINDOW_WEEKS] weeks, newest first; "Show earlier" reaches
 * back another [WINDOW_WEEKS] weeks each time.
 */
class AllSessionsState(
    private val repository: ReadingSessionsRepository,
    private val scope: CoroutineScope,
    private val today: () -> LocalDate = ::localToday,
) {
    var weeks by mutableStateOf(WINDOW_WEEKS)
        private set
    var sessions by mutableStateOf<Load<SessionsEverywhere>>(Load.Loading)
        private set
    var loadingMore by mutableStateOf(false)
        private set

    init {
        scope.launch { sessions = Load.Ready(load()) }
    }

    fun showEarlier() {
        if (loadingMore) return
        loadingMore = true
        weeks += WINDOW_WEEKS
        scope.launch {
            sessions = Load.Ready(load())
            loadingMore = false
        }
    }

    private suspend fun load(): SessionsEverywhere {
        val day = today()
        return repository.since(day.minus(DatePeriod(days = weeks * 7)), day, maxBooks = MAX_BOOKS)
    }

    companion object {
        const val WINDOW_WEEKS = 8
        const val MAX_BOOKS = 60
    }
}

@Composable
fun AllSessionsScreen(
    repository: ReadingSessionsRepository,
    onBack: () -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember { AllSessionsState(repository, scope) }
    AllSessionsContent(state.sessions, state.weeks, state.loadingMore, onBack, onOpenBook, state::showEarlier)
}

@Composable
fun AllSessionsContent(
    sessions: Load<SessionsEverywhere>,
    weeks: Int,
    loadingMore: Boolean,
    onBack: () -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
    onShowEarlier: () -> Unit,
    today: LocalDate = localToday(),
    zone: TimeZone = TimeZone.currentSystemDefault(),
) {
    val ready = (sessions as? Load.Ready)?.value
    val list = ready?.sessions.orEmpty()
    val subtitle = listOfNotNull(
        "Last $weeks weeks",
        ready?.let { plural(list.size, "sitting") },
        ready?.let { formatReadingTime(list.sumOf { it.durationSeconds }) },
    ).joinToString(" · ")
    SessionsFrame(title = "Sessions", subtitle = subtitle, onBack = onBack) {
        when {
            ready == null -> Centered { CircularProgressIndicator() }
            else -> {
                if (ready.noPermission.isNotEmpty()) MeLeftOutNote(ready.noPermission)
                if (ready.failed.isNotEmpty()) {
                    Text(
                        "Couldn't reach " + joinAnd(ready.failed.map { it.displayName }),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (list.isEmpty()) {
                    Centered {
                        Text(
                            "No sessions in the last $weeks weeks.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    SessionListCard {
                        list.forEachIndexed { i, session ->
                            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SessionBookRow(session, today, zone, onClick = { onOpenBook(session.serverId, session.bookId) }, detail = true)
                        }
                    }
                }
                OutlinedButton(onClick = onShowEarlier, enabled = !loadingMore, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    if (loadingMore) CircularProgressIndicator(Modifier.width(18.dp), strokeWidth = 2.dp) else Text("Show earlier")
                }
                Footnote(ALL_SESSIONS_NOTE)
            }
        }
    }
}

/** The session screens' frame: back pill, title and subtitle, then a scrolling column. */
@Composable
private fun SessionsFrame(title: String, subtitle: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BackPill(onBack)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.headlineSmall)
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                content()
            }
        }
    }
}

@Composable
private fun Centered(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun Footnote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}
