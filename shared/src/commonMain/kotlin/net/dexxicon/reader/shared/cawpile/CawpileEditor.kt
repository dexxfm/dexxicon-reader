package net.dexxicon.reader.shared.cawpile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.model.Cawpile
import net.dexxicon.reader.core.model.CawpileKind
import net.dexxicon.reader.core.model.CawpileRating
import net.dexxicon.reader.shared.detailForOpening
import net.dexxicon.reader.shared.di.AppContainer

/**
 * issue #783 — the scores being written in the CAWPILE editor. A book with saved scores starts
 * from them; a new one starts empty, as Fiction or Non-fiction by its genres.
 */
class CawpileDraft(saved: CawpileRating?, genres: List<String>) {
    var kind by mutableStateOf(saved?.kind ?: Cawpile.kindFromGenres(genres))
    val scores = mutableStateListOf<Int?>().apply { addAll(saved?.scores ?: List(Cawpile.SLOTS) { null }) }
    private val start = kind to scores.toList()

    val complete: Boolean get() = Cawpile.isComplete(scores)

    /** The average and stars once all seven are scored. */
    val rating: CawpileRating? get() = if (complete) CawpileRating(kind, scores.map { it!! }) else null

    val changed: Boolean get() = (kind to scores.toList()) != start

    fun set(index: Int, value: Int) {
        scores[index] = value.coerceIn(Cawpile.MIN, Cawpile.MAX)
    }
}

/**
 * What the CAWPILE editor shows and saves: a book's scores (#783), or one read's (#798). The
 * editor screen draws either the same way.
 */
interface CawpileEditorModel {
    val loading: Boolean
    val error: String?
    val title: String
    val authorLine: String
    val coverUrl: String?
    val serverName: String
    val saved: CawpileRating?
    val draft: CawpileDraft?
    val saving: Boolean
    val saveError: String?

    fun save(onDone: () -> Unit)

    fun remove(onDone: () -> Unit)
}

/**
 * issue #783 — the CAWPILE editor's book and saving. [fromEnd]: opened from the end-of-book
 * page, which sends the stars on to Hardcover and the reading sites itself when it's saved.
 */
class CawpileEditorState(
    private val container: AppContainer,
    val serverId: String,
    val bookId: String,
    private val fromEnd: Boolean,
    private val scope: CoroutineScope,
) : CawpileEditorModel {
    override var loading by mutableStateOf(true)
        private set
    override var error by mutableStateOf<String?>(null)
        private set
    override var title by mutableStateOf("")
        private set
    override var authorLine by mutableStateOf("")
        private set
    override var coverUrl by mutableStateOf<String?>(null)
        private set
    override var serverName by mutableStateOf("your server")
        private set
    override var saved by mutableStateOf<CawpileRating?>(null)
        private set
    override var draft by mutableStateOf<CawpileDraft?>(null)
        private set
    override var saving by mutableStateOf(false)
        private set
    override var saveError by mutableStateOf<String?>(null)
        private set
    private var stars: Int? = null

    init {
        scope.launch {
            container.serverRepository.get(serverId)?.displayName?.let { serverName = it }
            val (result, local) = container.detailForOpening(serverId, bookId)
            val detail = (result as? Outcome.Success)?.value ?: local
            if (detail == null) {
                error = "Couldn't load this book"
            } else {
                // The server's answer is current; without one (offline), what was saved here last.
                val edit = if (result is Outcome.Success) null else container.cawpile.edit(serverId, bookId).first()
                saved = if (edit != null) edit.cawpile else detail.cawpile
                stars = edit?.stars ?: detail.rating
                title = detail.summary.title
                authorLine = detail.summary.authorLine
                coverUrl = detail.summary.coverUrl
                draft = CawpileDraft(saved, detail.categories)
            }
            loading = false
        }
    }

    override fun save(onDone: () -> Unit) {
        val d = draft ?: return
        val rating = d.rating ?: return
        send(onDone) {
            container.cawpile.save(serverId, bookId, rating.kind, rating.scores).onSuccess { edit ->
                val s = edit.stars
                if (!fromEnd && s != null && s != stars) container.bookActions.ratedOnServer(listOf(serverId to bookId), s)
            }
        }
    }

    override fun remove(onDone: () -> Unit) = send(onDone) { container.cawpile.remove(serverId, bookId, stars) }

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

/** issue #783 — Rate with CAWPILE: a full screen like Write a review. */
@Composable
fun CawpileEditorScreen(
    container: AppContainer,
    serverId: String,
    bookId: String,
    fromEnd: Boolean,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(serverId, bookId) { CawpileEditorState(container, serverId, bookId, fromEnd, scope) }
    CawpileEditorScreen(state, onClose)
}

/** The CAWPILE editor for any [CawpileEditorModel]: a book's scores or one read's. */
@Composable
fun CawpileEditorScreen(state: CawpileEditorModel, onClose: () -> Unit) {
    val draft = state.draft
    if (draft == null) {
        Scaffold { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                BackPill(onClose)
                Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (state.loading) {
                        CircularProgressIndicator()
                    } else {
                        Text(state.error ?: "Couldn't load this book", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    }
                }
            }
        }
        return
    }
    CawpileEditorContent(
        state = state,
        draft = draft,
        onCancel = onClose,
        onSave = { state.save(onClose) },
        onRemove = { state.remove(onClose) },
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CawpileEditorContent(
    state: CawpileEditorModel,
    draft: CawpileDraft,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onRemove: () -> Unit,
) {
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val cancel = { if (draft.changed) confirmDiscard = true else onCancel() }
    BackHandler(enabled = draft.changed && !state.saving) { confirmDiscard = true }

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
                    FilledTonalButton(onClick = cancel, enabled = !state.saving, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text("Cancel", fontWeight = FontWeight.Bold)
                    }
                    Text(
                        CawpileTexts.TITLE,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                    )
                    Button(onClick = onSave, enabled = draft.complete && !state.saving, modifier = Modifier.heightIn(min = 44.dp)) {
                        if (state.saving) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        } else {
                            Text("Save", fontWeight = FontWeight.Bold)
                        }
                    }
                }
                BookLine(state.title, state.authorLine, state.serverName, state.coverUrl)
                KindDropdown(draft.kind, enabled = !state.saving) { draft.kind = it }
                StatusBox(draft)
                val slots = CawpileTexts.slots(draft.kind)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    slots.forEachIndexed { i, slot ->
                        SlotRow(slot, draft.scores[i], enabled = !state.saving) { draft.set(i, it) }
                    }
                }
                state.saveError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                if (state.saved != null) {
                    TextButton(onClick = { confirmRemove = true }, enabled = !state.saving) {
                        Text(CawpileTexts.REMOVE, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard your changes?") },
            text = { Text("What you've changed here won't be saved.") },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; onCancel() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } },
        )
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove your CAWPILE scores?") },
            text = { Text("They're removed from ${state.serverName}. Your stars stay.") },
            confirmButton = { TextButton(onClick = { confirmRemove = false; onRemove() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Keep them") } },
        )
    }
}

@Composable
private fun BookLine(title: String, authorLine: String, serverName: String, coverUrl: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (coverUrl != null) {
            val context = LocalPlatformContext.current
            AsyncImage(
                model = remember(coverUrl) { ImageRequest.Builder(context).data(coverUrl).build() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(36.dp)
                    .heightIn(min = 54.dp, max = 54.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(authorLine, "on $serverName").filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KindDropdown(kind: CawpileKind, enabled: Boolean, onSelect: (CawpileKind) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { if (enabled) expanded = it }) {
        OutlinedTextField(
            value = CawpileTexts.kindName(kind),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(CawpileTexts.KIND_LABEL) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            CawpileKind.entries.forEach { k ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(CawpileTexts.kindName(k))
                            Text(CawpileTexts.kindNote(k), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    onClick = {
                        onSelect(k)
                        expanded = false
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

/** "4 of 7 scored · Score all seven to save." or the average and the stars it sets. */
@Composable
private fun StatusBox(draft: CawpileDraft) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp).heightIn(min = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val rating = draft.rating
            if (rating == null) {
                Text(CawpileTexts.progress(draft.scores), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(CawpileTexts.SCORE_ALL, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(Cawpile.format(rating.score), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
                Text("out of 10", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                CawpileStars(rating.stars, Modifier.semantics(mergeDescendants = true) { contentDescription = CawpileTexts.starsLine(rating.stars) })
            }
        }
    }
}

/** Five small stars, [filled] of them filled. */
@Composable
internal fun CawpileStars(filled: Int, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(1.dp)) {
        for (star in 1..5) {
            Icon(
                if (star <= filled) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = null,
                tint = if (star <= filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** One count: its letter, name, question and value, over a 1–10 slider (no thumb until scored). */
@Composable
private fun SlotRow(slot: CawpileSlot, value: Int?, enabled: Boolean, onChange: (Int) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                slot.letter.toString(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(18.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(slot.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(slot.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                if (value == null) "–" else "$value/10",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.ExtraBold,
                color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
        }
        val unset = value == null
        Slider(
            value = (value ?: Cawpile.MIN).toFloat(),
            onValueChange = { onChange(kotlin.math.round(it).toInt()) },
            valueRange = Cawpile.MIN.toFloat()..Cawpile.MAX.toFloat(),
            steps = Cawpile.MAX - Cawpile.MIN - 1,
            enabled = enabled,
            colors = if (unset) {
                SliderDefaults.colors(
                    thumbColor = Color.Transparent,
                    activeTrackColor = Color.Transparent,
                    activeTickColor = Color.Transparent,
                )
            } else {
                SliderDefaults.colors()
            },
            modifier = Modifier
                .padding(start = 26.dp)
                .semantics {
                    contentDescription = slot.name
                    stateDescription = if (value == null) "Not scored" else "$value out of 10"
                },
        )
    }
}
