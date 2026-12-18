package net.dexxicon.reader.shared.stats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.stats.HistoryLoad
import net.dexxicon.reader.core.data.stats.ReadingHistoryRepository
import net.dexxicon.reader.core.model.CawpileRating
import net.dexxicon.reader.core.model.stats.HistoryMarks
import net.dexxicon.reader.core.model.stats.HistoryRead
import net.dexxicon.reader.core.model.stats.ReadOutcome
import net.dexxicon.reader.shared.cawpile.CawpileDraft
import net.dexxicon.reader.shared.cawpile.CawpileEditorModel
import net.dexxicon.reader.shared.cawpile.CawpileTexts
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.endofbook.StarPicker

// issue #798 — one read's page (canvas page history798, screen 4): how long it took, its own
// stars and CAWPILE scores, what was highlighted during it, and Remove this read.

/** issue #798 — a read's page: its marks, the book's other reads, CAWPILE, and changing them. */
class ReadPageState(
    private val container: AppContainer,
    private val repository: ReadingHistoryRepository,
    val serverId: String,
    val readId: Long,
    private val scope: CoroutineScope,
) {
    val key = "$serverId::$readId"
    var marks by mutableStateOf<HistoryMarks?>(null)
        private set
    var otherReads by mutableStateOf<List<HistoryRead>>(emptyList())
        private set
    var cawpileOn by mutableStateOf(false)
        private set
    var serverName by mutableStateOf("your server")
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    init {
        scope.launch {
            val server = repository.historyServer(serverId) ?: return@launch
            serverName = server.displayName
            cawpileOn = runCatching { container.cawpile.load(serverId).on }.getOrDefault(false)
            (repository.marks(server, readId) as? HistoryLoad.Ready)?.let { marks = it.value }
            repository.reads.value[key]?.bookId?.let { bookId ->
                otherReads = repository.readsOfBook(server, bookId).filter { it.id != readId && it.outcome == ReadOutcome.COMPLETED }
            }
        }
    }

    fun rate(read: HistoryRead, stars: Int) = send {
        repository.setRating(read, stars).onSuccess { change ->
            if (change.bookRatingChanged) read.bookId?.let { container.bookActions.ratedOnServer(listOf(serverId to it), stars) }
        }
    }

    fun remove(read: HistoryRead, onDone: () -> Unit) = send {
        repository.remove(read).onSuccess { onDone() }
    }

    private fun send(block: suspend () -> Result<*>) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            block().onFailure { error = "Couldn't save to $serverName. Check the connection and try again." }
            busy = false
        }
    }
}

/** A highlight's colour from the server (`#FACC15`), or the theme's when it isn't one. */
internal fun markColor(raw: String, fallback: Color): Color {
    val hex = raw.trim().removePrefix("#")
    val value = hex.toLongOrNull(16) ?: return fallback
    return when (hex.length) {
        6 -> Color(0xFF000000 or value)
        8 -> Color(value)
        else -> fallback
    }
}

/** issue #798 — one read: its figures, its own rating, what was made during it, and removing it. */
@Composable
fun ReadPageScreen(
    container: AppContainer,
    repository: ReadingHistoryRepository,
    serverId: String,
    readId: Long,
    thisYear: Int,
    onBack: () -> Unit,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
    onOpenHighlights: (serverId: String, bookId: String, title: String) -> Unit,
    onEditCawpile: (serverId: String, readId: Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(serverId, readId) { ReadPageState(container, repository, serverId, readId, scope) }
    val known by repository.reads.collectAsState()
    val read = known[state.key]
    var confirmRemove by remember { mutableStateOf(false) }
    var removed by remember { mutableStateOf(false) }
    LaunchedEffect(removed) { if (removed) onBack() }

    HistoryFrame("This read", onBack) {
        if (read == null) {
            Muted(if (removed) "This read was removed." else "This read isn't loaded. Go back and open it from the list again.")
            return@HistoryFrame
        }
        ReadHeader(read)
        ReadFigures(read)
        readStartedLine(read, thisYear)?.let { Muted(it) }

        SectionLabel("THIS READ'S RATING", Modifier.padding(top = 6.dp).semantics { heading() })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                StarPicker(rating = read.rating?.toInt() ?: 0) { stars -> state.rate(read, stars) }
            }
        }
        state.otherReads.filter { it.rating != null }.forEach { other ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Muted("Your ${other.readNumber?.let(::ordinal) ?: "other"} read:")
                HalfStars(other.rating)
            }
        }
        if (state.cawpileOn) CawpileRow(read.cawpile) { onEditCawpile(read.serverId, read.id) }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }

        val marks = state.marks
        if (marks != null && (marks.highlights.isNotEmpty() || marks.journal.isNotEmpty())) {
            SectionLabel("MADE DURING THIS READ", Modifier.padding(top = 6.dp).semantics { heading() })
            val fallback = MaterialTheme.colorScheme.primary
            marks.highlights.forEach { MarkRow(it.text, markColor(it.color, fallback)) }
            marks.journal.forEach { MarkRow(it, MaterialTheme.colorScheme.outline) }
            val bookId = read.bookId
            if (bookId != null && marks.highlightCount > 0) {
                val journal = if (marks.journalCount > 0) " and ${plural(marks.journalCount, "journal entry", "journal entries")}" else ""
                TextButton(onClick = { onOpenHighlights(read.serverId, bookId, read.title) }, modifier = Modifier.padding(start = 0.dp)) {
                    Text("See all ${plural(marks.highlightCount, "highlight")}$journal", fontWeight = FontWeight.Bold)
                }
            }
        }

        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val bookId = read.bookId
            if (bookId != null) {
                Button(onClick = { onOpenBook(read.serverId, bookId) }, modifier = Modifier.weight(1f).heightIn(min = 44.dp)) {
                    Text("Open book", fontWeight = FontWeight.Bold)
                }
            }
            OutlinedButton(
                onClick = { confirmRemove = true },
                enabled = !state.busy,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
            ) {
                Text("Remove this read", fontWeight = FontWeight.Bold)
            }
        }
    }

    if (confirmRemove && read != null) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove this read?") },
            text = {
                Text(
                    "This read of “${read.title}” is removed from ${state.serverName} for good, with its stars and " +
                        "CAWPILE scores. The book and its other reads stay.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    state.remove(read) { removed = true }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Keep it") } },
        )
    }
}

@Composable
private fun ReadHeader(read: HistoryRead) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        SmallCover(read.coverUrl, Modifier.size(width = 64.dp, height = 94.dp).clip(RoundedCornerShape(6.dp)))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(read.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (read.authors.isNotEmpty()) Muted(read.authors.joinToString(", "))
            Text(readHeadline(read), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** The read's CAWPILE scores and Change, or Rate with CAWPILE before any. */
@Composable
private fun CawpileRow(rating: CawpileRating?, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clickable(onClickLabel = if (rating == null) "Rate with CAWPILE" else "Change the CAWPILE scores", onClick = onClick),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp).heightIn(min = 36.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (rating != null) ScoreChip(rating.score, large = true)
            Column(Modifier.weight(1f)) {
                if (rating != null) {
                    Text("CAWPILE · ${CawpileTexts.kindName(rating.kind)}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Muted(cawpileLetters(rating))
                } else {
                    Text(CawpileTexts.TITLE, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Muted("Score this read on seven counts out of 10.")
                }
            }
            Text(if (rating == null) "Rate" else "Change", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** issue #798 — the CAWPILE editor for one read: its own scores, saved to that read. */
class ReadCawpileEditorState(
    private val container: AppContainer,
    private val repository: ReadingHistoryRepository,
    private val read: HistoryRead,
    private val scope: CoroutineScope,
) : CawpileEditorModel {
    override var loading by mutableStateOf(true)
        private set
    override val error: String? = null
    override val title: String = read.title
    override val authorLine: String = read.authors.joinToString(", ")
    override val coverUrl: String? = read.coverUrl
    override var serverName by mutableStateOf("your server")
        private set
    override val saved: CawpileRating? = read.cawpile
    override var draft by mutableStateOf<CawpileDraft?>(null)
        private set
    override var saving by mutableStateOf(false)
        private set
    override var saveError by mutableStateOf<String?>(null)
        private set

    init {
        scope.launch {
            container.serverRepository.get(read.serverId)?.displayName?.let { serverName = it }
            // A new score starts as Fiction or Non-fiction by the book's genres, as for a book.
            val genres = if (saved != null) emptyList() else read.bookId?.let { bookId ->
                (runCatching { container.catalogRepository.detail(read.serverId, bookId) }.getOrNull() as? Outcome.Success)?.value?.categories
            }.orEmpty()
            draft = CawpileDraft(saved, genres)
            loading = false
        }
    }

    override fun save(onDone: () -> Unit) {
        val rating = draft?.rating ?: return
        send(onDone) {
            repository.saveCawpile(read, rating.kind, rating.scores).onSuccess { change ->
                val stars = rating.stars
                if (change.bookRatingChanged && stars != read.rating?.toInt()) {
                    read.bookId?.let { container.bookActions.ratedOnServer(listOf(read.serverId to it), stars) }
                }
            }
        }
    }

    override fun remove(onDone: () -> Unit) = send(onDone) { repository.removeCawpile(read) }

    private fun send(onDone: () -> Unit, block: suspend () -> Result<*>) {
        if (saving) return
        saving = true
        saveError = null
        scope.launch {
            val result = block()
            saving = false
            result
                .onSuccess { onDone() }
                .onFailure { saveError = "Couldn't save to $serverName. Check the connection and try again." }
        }
    }
}

/** issue #798 — Rate with CAWPILE for one read. */
@Composable
fun ReadCawpileScreen(
    container: AppContainer,
    repository: ReadingHistoryRepository,
    serverId: String,
    readId: Long,
    onClose: () -> Unit,
) {
    val read = repository.reads.value["$serverId::$readId"]
    if (read == null) {
        HistoryFrame("Rate with CAWPILE", onClose) { Muted("This read isn't loaded. Go back and open it again.") }
        return
    }
    val scope = rememberCoroutineScope()
    val state = remember(serverId, readId) { ReadCawpileEditorState(container, repository, read, scope) }
    net.dexxicon.reader.shared.cawpile.CawpileEditorScreen(state, onClose)
}
