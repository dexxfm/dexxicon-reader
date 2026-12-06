package net.dexxicon.reader.shared.catalog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.REVIEW_MAX_CHARS
import net.dexxicon.reader.core.data.ReviewEdit
import net.dexxicon.reader.core.data.reviewToSave
import net.dexxicon.reader.core.data.withReviewEdit
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookReview
import net.dexxicon.reader.shared.detailForOpening
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.stats.formatCount
import net.dexxicon.reader.shared.stats.formatShortDate
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

// issue #551 — your own review of a book: the card on book details, the "Your review" screen and
// the full-screen editor. BookOrbit keeps it (its personal note); only you can see it.

@OptIn(ExperimentalTime::class)
private fun localToday(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

/** What the review card on book details says, with and without a review. */
fun reviewCardText(review: BookReview?, serverName: String, today: LocalDate, zone: TimeZone): String {
    val kept = "Your review is kept on $serverName, and only you can see it."
    if (review == null) return "What did you think? $kept"
    val on = review.updatedAt?.let { " on " + formatShortDate(it, today, zone) }.orEmpty()
    return "You reviewed this book$on. $kept"
}

/** The line under a review: who can see it and where it's kept. */
fun reviewPrivacyText(serverName: String): String = "Only you can see this. Saved on $serverName."

/** The editor's character count, e.g. `1,204 / 10,000`. */
fun reviewCounterText(length: Int): String = formatCount(length) + " / " + formatCount(REVIEW_MAX_CHARS)

/**
 * The rating the editor sends with Save: only a star that was picked and differs from what the
 * server has (null leaves the rating alone; there's no clearing it, as on book details).
 */
fun ratingToSave(picked: Int, current: Int?): Int? = picked.takeIf { it in 1..5 && it != current }

/** Book details' "Your review" section: what you've written, if anything, and a button. */
@Composable
fun YourReviewSection(
    review: BookReview?,
    serverName: String,
    onShow: () -> Unit,
    onWrite: () -> Unit,
    today: LocalDate = localToday(),
    zone: TimeZone = TimeZone.currentSystemDefault(),
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader("Your review")
        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    reviewCardText(review, serverName, today, zone),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = if (review != null) onShow else onWrite,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                ) {
                    Icon(
                        if (review != null) Icons.Filled.Visibility else Icons.Filled.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        if (review != null) "Show review" else "Write a review",
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}

/** The book and your review of it, for the "Your review" screen and the editor. */
class ReviewState(
    private val container: AppContainer,
    val serverId: String,
    val bookId: String,
    private val scope: CoroutineScope,
) {
    var detail by mutableStateOf<BookDetail?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var serverName by mutableStateOf("your server")
        private set
    var saving by mutableStateOf(false)
        private set
    var saveError by mutableStateOf<String?>(null)
        private set

    private var lastEdit: ReviewEdit? = null

    init {
        scope.launch {
            container.serverRepository.get(serverId)?.displayName?.let { serverName = it }
            val (result, local) = container.detailForOpening(serverId, bookId)
            val loaded = when (result) {
                is Outcome.Success -> result.value
                is Outcome.Failure -> local.also {
                    if (it == null) error = result.error.message ?: "Couldn't load this book"
                }
            }
            detail = lastEdit?.let { loaded?.withReviewEdit(it) } ?: loaded
            loading = false
        }
        scope.launch {
            container.bookActions.reviewEdit(serverId, bookId).collect { edit ->
                lastEdit = edit
                if (edit != null) detail = detail?.withReviewEdit(edit)
            }
        }
    }

    /** Saves [text] (empty deletes the review) and [rating] (null leaves it), then [onSaved]. */
    fun save(text: String, rating: Int?, onSaved: () -> Unit) = send(reviewToSave(text), rating, onSaved)

    fun delete(onDeleted: () -> Unit) = send(null, null, onDeleted)

    private fun send(text: String?, rating: Int?, onDone: () -> Unit) {
        if (saving) return
        saving = true
        saveError = null
        scope.launch {
            val result = container.bookActions.saveReview(serverId, bookId, text, rating)
            saving = false
            result
                .onSuccess { onDone() }
                .onFailure { saveError = "Couldn't save to $serverName. Check the connection and try again." }
        }
    }
}

/** Your review of one book, on its own screen, with Edit. */
@Composable
fun YourReviewScreen(
    container: AppContainer,
    serverId: String,
    bookId: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(serverId, bookId) { ReviewState(container, serverId, bookId, scope) }
    YourReviewContent(state.detail, state.serverName, state.loading, state.error, onBack, onEdit)
}

@Composable
fun YourReviewContent(
    detail: BookDetail?,
    serverName: String,
    loading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    today: LocalDate = localToday(),
    zone: TimeZone = TimeZone.currentSystemDefault(),
) {
    ReviewFrame {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BackPill(onBack)
            Text(
                "Your review",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(onClick = onEdit, enabled = detail != null, modifier = Modifier.heightIn(min = 44.dp)) {
                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("Edit", fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
            }
        }
        when {
            loading -> Centered { CircularProgressIndicator() }
            detail == null -> Centered {
                Text(error ?: "Couldn't load this book", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            else -> {
                BookLine(detail, serverName, stars = detail.rating ?: 0)
                val review = detail.review
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            review?.text ?: "You haven't written a review of this book yet. Edit to write one.",
                            style = MaterialTheme.typography.bodyLarge,
                            lineHeight = 26.sp,
                            color = if (review != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        PrivacyLine(serverName, trailing = review?.updatedAt?.let { formatShortDate(it, today, zone) })
                    }
                }
            }
        }
    }
}

/** The full-screen editor: your rating and your review, behind one Save. */
@Composable
fun ReviewEditorScreen(
    container: AppContainer,
    serverId: String,
    bookId: String,
    onClose: () -> Unit,
    onDeleted: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(serverId, bookId) { ReviewState(container, serverId, bookId, scope) }
    val detail = state.detail
    when {
        state.loading -> ReviewFrame { Centered { CircularProgressIndicator() } }
        detail == null -> ReviewFrame {
            BackPill(onClose)
            Centered {
                Text(state.error ?: "Couldn't load this book", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
        else -> ReviewEditorContent(
            detail = detail,
            serverName = state.serverName,
            saving = state.saving,
            saveError = state.saveError,
            onCancel = onClose,
            onSave = { text, rating -> state.save(text, ratingToSave(rating, detail.rating), onClose) },
            onDelete = { state.delete(onDeleted) },
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ReviewEditorContent(
    detail: BookDetail,
    serverName: String,
    saving: Boolean,
    saveError: String?,
    onCancel: () -> Unit,
    onSave: (text: String, rating: Int) -> Unit,
    onDelete: () -> Unit,
) {
    val original = detail.review?.text.orEmpty()
    var text by rememberSaveable { mutableStateOf(original) }
    var rating by rememberSaveable { mutableIntStateOf(detail.rating ?: 0) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val changed = text != original || rating != (detail.rating ?: 0)
    val cancel = { if (changed) confirmDiscard = true else onCancel() }
    BackHandler(enabled = changed && !saving) { confirmDiscard = true }

    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = cancel, enabled = !saving, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text("Cancel", fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "Your review",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { onSave(text, rating) }, enabled = !saving, modifier = Modifier.heightIn(min = 44.dp)) {
                        if (saving) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        } else {
                            Text("Save", fontWeight = FontWeight.Bold)
                        }
                    }
                }
                BookLine(detail, serverName, stars = null)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("Your rating")
                    StarPicker(rating, onPick = { rating = it })
                }
                SectionHeader("Your review")
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(REVIEW_MAX_CHARS) },
                    placeholder = { Text("What did you think?") },
                    shape = RoundedCornerShape(18.dp),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
                    modifier = Modifier.fillMaxWidth().weight(1f).semantics { contentDescription = "Your review" },
                )
                PrivacyLine(serverName, trailing = reviewCounterText(text.length))
                saveError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                if (detail.review != null) {
                    TextButton(onClick = { confirmDelete = true }, enabled = !saving) {
                        Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        Text("Delete review", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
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
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete your review?") },
            text = { Text("It's removed from $serverName. Your rating stays.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** Tap star N for N stars. */
@Composable
private fun StarPicker(rating: Int, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (star in 1..5) {
            val filled = star <= rating
            Icon(
                if (filled) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = "Rate $star star${if (star == 1) "" else "s"}",
                tint = if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { onPick(star) }.padding(5.dp).size(34.dp),
            )
        }
    }
}

/** The small cover, title and "author · server" at the top of both screens. */
@Composable
private fun BookLine(detail: BookDetail, serverName: String, stars: Int?) {
    val s = detail.summary
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val context = LocalPlatformContext.current
        val cover = s.coverUrl
        if (cover != null) {
            AsyncImage(
                model = remember(cover) { ImageRequest.Builder(context).data(cover).build() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.width(44.dp).heightIn(min = 66.dp, max = 66.dp).clip(RoundedCornerShape(5.dp)),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(s.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(s.authorLine, serverName).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (stars != null) Stars(stars, size = 16.dp)
        }
    }
}

@Composable
private fun Stars(rating: Int, size: Dp) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = if (rating > 0) "Your rating: $rating of 5 stars" else "Not rated yet"
        },
    ) {
        for (star in 1..5) {
            Icon(
                if (star <= rating) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = null,
                tint = if (star <= rating) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size),
            )
        }
    }
}

@Composable
private fun PrivacyLine(serverName: String, trailing: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(13.dp))
        Text(
            reviewPrivacyText(serverName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        trailing?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** The review screens' frame: a scrolling column, as wide as book details at most. */
@Composable
private fun ReviewFrame(content: @Composable ColumnScope.() -> Unit) {
    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun Centered(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

