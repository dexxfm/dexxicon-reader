package net.dexxicon.reader.shared.catalog

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Group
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
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.REVIEW_MAX_CHARS
import net.dexxicon.reader.core.data.SeriesReview
import net.dexxicon.reader.core.data.ReviewEdit
import net.dexxicon.reader.core.data.reviewToSave
import net.dexxicon.reader.core.data.withReviewEdit
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.BookReview
import net.dexxicon.reader.shared.cawpile.CAWPILE_NOT_OPENED
import net.dexxicon.reader.shared.cawpile.CawpileSaves
import net.dexxicon.reader.shared.cawpile.RateWithCawpileButton
import net.dexxicon.reader.shared.cawpile.cawpileStarsOnReturn
import net.dexxicon.reader.shared.detailForOpening
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.stats.formatCount
import net.dexxicon.reader.shared.stats.formatShortDate
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

// issue #551 — your own review of a book: the card on book details, the "Your review" screen and
// the full-screen editor. BookOrbit keeps it (its personal note); only you can see it.
// issue #553 — the same for a whole series on Kavita, where the server's other readers see it too.

@OptIn(ExperimentalTime::class)
private fun localToday(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

/**
 * What the review card says, with and without a review: on book details, or on a [series]
 * screen. [shared] reviews are seen by the server's other readers (Kavita).
 */
fun reviewCardText(
    review: BookReview?,
    serverName: String,
    today: LocalDate,
    zone: TimeZone,
    series: Boolean = false,
    shared: Boolean = false,
): String {
    val who = if (shared) "other readers on this server can see it" else "only you can see it"
    val kept = "Your review is kept on $serverName, and $who."
    if (review == null) return "What did you think? $kept"
    val on = review.updatedAt?.let { " on " + formatShortDate(it, today, zone) }.orEmpty()
    return "You reviewed this ${if (series) "series" else "book"}$on. $kept"
}

/** The line under a review: who can see it and where it's kept. */
fun reviewPrivacyText(serverName: String, shared: Boolean = false): String =
    if (shared) "Other readers on $serverName can see this." else "Only you can see this. Saved on $serverName."

/** The editor's character count, e.g. `1,204 / 10,000`. */
fun reviewCounterText(length: Int): String = formatCount(length) + " / " + formatCount(REVIEW_MAX_CHARS)

/**
 * The rating the editor sends with Save: only a star that was picked and differs from what the
 * server has (null leaves the rating alone; there's no clearing it, as on book details).
 */
fun ratingToSave(picked: Int, current: Int?): Int? = picked.takeIf { it in 1..5 && it != current }

/** The "Your review" section of book details or a series: whether you've written one, and a button. */
@Composable
fun YourReviewSection(
    review: BookReview?,
    serverName: String,
    onShow: () -> Unit,
    onWrite: () -> Unit,
    series: Boolean = false,
    shared: Boolean = false,
    today: LocalDate = localToday(),
    zone: TimeZone = TimeZone.currentSystemDefault(),
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader("Your review")
        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    reviewCardText(review, serverName, today, zone, series, shared),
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

/** What the review screens are about: one book (BookOrbit) or a whole series (Kavita). */
sealed interface ReviewTarget {
    val serverId: String

    data class Book(override val serverId: String, val bookId: String) : ReviewTarget

    data class Series(override val serverId: String, val seriesId: String, val name: String, val coverUrl: String?) : ReviewTarget
}

/** What the review screens show: the book or series, your rating and your review. */
data class ReviewSubject(
    val title: String,
    val authorLine: String,
    val coverUrl: String?,
    val rating: Int?,
    val review: BookReview?,
    val series: Boolean = false,
    /** Seen by the server's other readers (Kavita), not just you. */
    val shared: Boolean = false,
)

private fun BookDetail.reviewSubject() =
    ReviewSubject(summary.title, summary.authorLine, summary.coverUrl, rating, review)

private fun ReviewTarget.Series.subject(r: SeriesReview) =
    ReviewSubject(name, "Series", coverUrl, r.rating, r.review, series = true, shared = true)

/** The book or series and your review of it, for the "Your review" screen and the editor. */
class ReviewState(
    private val container: AppContainer,
    val target: ReviewTarget,
    private val scope: CoroutineScope,
) {
    var subject by mutableStateOf<ReviewSubject?>(null)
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

    /**
     * issue #802 — "Rate with CAWPILE" under the stars: a book on a BookOrbit server with CAWPILE,
     * with the reader's own setting on (never a series).
     */
    var cawpileOn by mutableStateOf(false)
        private set

    /** issue #802 — CAWPILE's save count and this book's last save; null until read. */
    var cawpile by mutableStateOf<CawpileSaves?>(null)
        private set

    init {
        scope.launch {
            container.serverRepository.get(target.serverId)?.displayName?.let { serverName = it }
        }
        when (target) {
            is ReviewTarget.Book -> loadBook(target)
            is ReviewTarget.Series -> loadSeries(target)
        }
    }

    private fun loadBook(target: ReviewTarget.Book) {
        var detail: BookDetail? = null
        var lastEdit: ReviewEdit? = null
        scope.launch {
            val (result, local) = container.detailForOpening(target.serverId, target.bookId)
            val loaded = when (result) {
                is Outcome.Success -> result.value
                is Outcome.Failure -> local.also {
                    if (it == null) error = result.error.message ?: "Couldn't load this book"
                }
            }
            detail = lastEdit?.let { loaded?.withReviewEdit(it) } ?: loaded
            subject = detail?.reviewSubject()
            loading = false
        }
        scope.launch {
            container.bookActions.reviewEdit(target.serverId, target.bookId).collect { edit ->
                lastEdit = edit
                if (edit != null) {
                    detail = detail?.withReviewEdit(edit)
                    subject = detail?.reviewSubject()
                }
            }
        }
        scope.launch { cawpileOn = container.cawpile.load(target.serverId).on }
        scope.launch {
            container.cawpile.saveCount
                .combine(container.cawpile.edit(target.serverId, target.bookId)) { count, edit -> CawpileSaves(count, edit) }
                .collect { cawpile = it }
        }
    }

    private fun loadSeries(target: ReviewTarget.Series) {
        scope.launch {
            container.seriesReviews.load(target.serverId, target.seriesId)
                .onSuccess { r ->
                    if (r == null) error = "This account can't review series on $serverName." else subject = target.subject(r)
                }
                .onFailure { error = "Couldn't load your review" }
            loading = false
        }
        scope.launch {
            container.seriesReviews.edit(target.serverId, target.seriesId).collect { r ->
                if (r != null && !loading) subject = target.subject(r)
            }
        }
    }

    /** Saves [text] (empty deletes the review) and [stars] (only if changed), then [onSaved]. */
    fun save(text: String, stars: Int, onSaved: () -> Unit) =
        send(reviewToSave(text), ratingToSave(stars, subject?.rating), onSaved)

    fun delete(onDeleted: () -> Unit) = send(null, null, onDeleted)

    private fun send(text: String?, rating: Int?, onDone: () -> Unit) {
        if (saving) return
        saving = true
        saveError = null
        scope.launch {
            val result = when (val t = target) {
                is ReviewTarget.Book -> container.bookActions.saveReview(t.serverId, t.bookId, text, rating)
                is ReviewTarget.Series -> {
                    val before = subject.let { SeriesReview(it?.review, it?.rating) }
                    container.seriesReviews.save(t.serverId, t.seriesId, text, rating, before)
                }
            }
            saving = false
            result
                .onSuccess { onDone() }
                .onFailure { saveError = "Couldn't save to $serverName. Check the connection and try again." }
        }
    }
}

/** Your review of one book or series, on its own screen, with Edit. */
@Composable
fun YourReviewScreen(
    container: AppContainer,
    target: ReviewTarget,
    onBack: () -> Unit,
    onEdit: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember(target) { ReviewState(container, target, scope) }
    YourReviewContent(state.subject, state.serverName, state.loading, state.error, onBack, onEdit)
}

@Composable
fun YourReviewContent(
    subject: ReviewSubject?,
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
            FilledTonalButton(onClick = onEdit, enabled = subject != null, modifier = Modifier.heightIn(min = 44.dp)) {
                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("Edit", fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
            }
        }
        when {
            loading -> Centered { CircularProgressIndicator() }
            subject == null -> Centered {
                Text(error ?: "Couldn't load this book", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            else -> {
                BookLine(subject, serverName, stars = subject.rating ?: 0)
                val review = subject.review
                val what = if (subject.series) "series" else "book"
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            review?.text ?: "You haven't written a review of this $what yet. Edit to write one.",
                            style = MaterialTheme.typography.bodyLarge,
                            lineHeight = 26.sp,
                            color = if (review != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        PrivacyLine(serverName, subject.shared, trailing = review?.updatedAt?.let { formatShortDate(it, today, zone) })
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
    target: ReviewTarget,
    onClose: () -> Unit,
    onDeleted: () -> Unit,
    /** issue #802 — the CAWPILE editor for this book, from "Rate with CAWPILE" under the stars. */
    onOpenCawpile: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val state = remember(target) { ReviewState(container, target, scope) }
    val subject = state.subject
    // issue #802 — this screen is rebuilt once the CAWPILE editor closes: what was saved there is
    // told by the save count it opened at, kept across that.
    var cawpileOpenedAt by rememberSaveable { mutableIntStateOf(CAWPILE_NOT_OPENED) }
    when {
        state.loading -> ReviewFrame { Centered { CircularProgressIndicator() } }
        subject == null -> ReviewFrame {
            BackPill(onClose)
            Centered {
                Text(state.error ?: "Couldn't load this book", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
        else -> ReviewEditorContent(
            subject = subject,
            serverName = state.serverName,
            saving = state.saving,
            saveError = state.saveError,
            onCancel = onClose,
            onSave = { text, rating -> state.save(text, rating, onClose) },
            onDelete = { state.delete(onDeleted) },
            onOpenCawpile = state.cawpile?.takeIf { state.cawpileOn }?.let { saves ->
                {
                    cawpileOpenedAt = saves.count
                    onOpenCawpile()
                }
            },
            cawpileStars = cawpileStarsOnReturn(cawpileOpenedAt, state.cawpile),
            onCawpileStarsShown = { cawpileOpenedAt = CAWPILE_NOT_OPENED },
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ReviewEditorContent(
    subject: ReviewSubject,
    serverName: String,
    saving: Boolean,
    saveError: String?,
    onCancel: () -> Unit,
    onSave: (text: String, rating: Int) -> Unit,
    onDelete: () -> Unit,
    /** issue #802 — opens the CAWPILE editor; null leaves "Rate with CAWPILE" off. */
    onOpenCawpile: (() -> Unit)? = null,
    /** issue #802 — stars a CAWPILE save just set: they replace the picked ones, then [onCawpileStarsShown]. */
    cawpileStars: Int? = null,
    onCawpileStarsShown: () -> Unit = {},
) {
    val original = subject.review?.text.orEmpty()
    var text by rememberSaveable { mutableStateOf(original) }
    var rating by rememberSaveable { mutableIntStateOf(subject.rating ?: 0) }
    LaunchedEffect(cawpileStars) {
        cawpileStars?.let {
            rating = it
            onCawpileStarsShown()
        }
    }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val changed = text != original || rating != (subject.rating ?: 0)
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
                BookLine(subject, serverName, stars = null)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("Your rating")
                    StarPicker(rating, onPick = { rating = it })
                    onOpenCawpile?.let { RateWithCawpileButton(it) }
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
                PrivacyLine(serverName, subject.shared, trailing = reviewCounterText(text.length))
                saveError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                if (subject.review != null) {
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
private fun BookLine(s: ReviewSubject, serverName: String, stars: Int?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val context = LocalPlatformContext.current
        val cover = s.coverUrl
        if (cover != null) {
            AsyncImage(
                model = remember(cover) { ImageRequest.Builder(context).data(cover).build() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(44.dp)
                    .heightIn(min = 66.dp, max = 66.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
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
private fun PrivacyLine(serverName: String, shared: Boolean, trailing: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(
            if (shared) Icons.Filled.Group else Icons.Filled.Lock,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(13.dp),
        )
        Text(
            reviewPrivacyText(serverName, shared),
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

