package net.dexxicon.reader.shared.catalog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.data.pairing.PairMatch
import net.dexxicon.reader.core.data.pairing.PairedTitle
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.core.designsystem.component.clearSearchIcon
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingProgress

/**
 * issue #617 — "Also an audiobook" under a book's Read and Listen (or "Also a book" under an
 * audiobook's Play): where the other half is, how far each has got, and its options.
 */
@Composable
internal fun PairCard(
    other: BookDetail,
    serverName: String,
    line: String?,
    byHand: Boolean,
    onOptions: () -> Unit,
    onReadBook: (() -> Unit)?,
) {
    val audio = other.summary.format == ContentFormat.AUDIOBOOK
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CoverImage(
                    coverUrl = other.summary.coverUrl,
                    contentDescription = null,
                    modifier = Modifier.width(44.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            if (audio) Icons.Filled.Headphones else Icons.AutoMirrored.Filled.MenuBook,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            if (audio) "Also an audiobook" else "Also a book",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    val facts = listOfNotNull(
                        serverName.takeIf { it.isNotBlank() },
                        if (audio) audiobookFacts(other).takeIf { it.isNotBlank() } else null,
                        "paired by hand".takeIf { byHand },
                    ).joinToString(" · ")
                    if (facts.isNotEmpty()) {
                        Text(facts, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    line?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            ButtonLines(spacing = 8.dp) {
                onReadBook?.let {
                    FilledTonalButton(onClick = it, shape = Pill, modifier = Modifier.heightIn(min = 44.dp)) {
                        ButtonLabel({ Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null) }, "Read the book")
                    }
                }
                OutlinedButton(onClick = onOptions, shape = Pill, modifier = Modifier.heightIn(min = 44.dp)) {
                    Text(if (audio) "Audiobook options" else "Book options", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** issue #617 — the switch question, as a sheet; the answer is kept as the setting. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PairSwitchSheet(question: PairSwitchQuestion, onAnswer: (current: Boolean) -> Unit, onDismiss: () -> Unit) {
    var current by remember(question) { mutableStateOf(true) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (question.toAudio) "Pick up where you're reading?" else "Pick up where you're listening?",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    if (question.toAudio) {
                        "You've listened further than you've read. The ${question.audioNoun} can start at the chapter you're on in the book."
                    } else {
                        "You've read further than you've listened. The book can open at the chapter you're on in the ${question.audioNoun}."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DownloadChoice(question.currentLabel, question.currentHint, null, selected = current, onSelect = { current = true })
                DownloadChoice(question.furtherLabel, question.furtherHint, null, selected = !current, onSelect = { current = false })
            }
            Text(
                "Your answer is kept for every book: the chapter you're on, or whichever is further on. " +
                    "Change it in Settings › Audiobooks.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Button(
                onClick = { onAnswer(current) },
                shape = Pill,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                Text(
                    when {
                        question.toAudio && current -> "Listen from ${question.currentLabel.substringBefore(',')}"
                        question.toAudio -> "Listen from ${question.furtherLabel.substringBefore(',')}"
                        current -> "Read from ${question.currentLabel.substringBefore(',')}"
                        else -> "Read from ${question.furtherLabel.substringBefore(',')}"
                    },
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** issue #617 — "Download both together?", the first time; the answer is kept as the setting. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadBothSheet(title: String, isAudiobook: Boolean, onAnswer: (both: Boolean) -> Unit, onDismiss: () -> Unit) {
    var both by remember { mutableStateOf(true) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Download $title", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                Text(
                    if (isAudiobook) "This audiobook is also a book." else "This book is also an audiobook.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DownloadChoice("Book and audiobook", "Read and listen with no connection.", null, selected = both, onSelect = { both = true })
                DownloadChoice(
                    if (isAudiobook) "Audiobook only" else "Book only",
                    if (isAudiobook) "The book opens from its server." else "The audiobook plays from its server.",
                    null,
                    selected = !both,
                    onSelect = { both = false },
                )
            }
            Text(
                "Your answer is kept for every paired book and audiobook. Change it in Settings › Audiobooks.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onDismiss, shape = Pill, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Cancel") }
                Button(onClick = { onAnswer(both) }, shape = Pill, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) {
                    Text("Download", fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }
}

/** issue #617 — "Audiobook for this book": the one paired, others found, search, unpair. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PairSheet(pairing: BookPairing, detail: BookDetail, onDismiss: () -> Unit) {
    val lookup = pairing.lookup
    val forBook = detail.summary.format == ContentFormat.EPUB
    var query by remember { mutableStateOf(pairing.searchStart) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (forBook) "Audiobook for this book" else "Book for this audiobook",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    listOfNotNull(detail.summary.title, detail.summary.authors.firstOrNull()).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                // Back to what was found for this title, too.
                trailingIcon = clearSearchIcon(query) {
                    query = ""
                    pairing.search("")
                },
                placeholder = { Text("Search all servers") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { pairing.search(query) }),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                if (forBook) "Audiobooks found" else "Books found",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            // issue #617 — a title alone is never offered; searching shows whatever you asked for.
            val found = pairing.searchResults ?: lookup?.found.orEmpty().filter { it.match != null }
            when {
                pairing.searching || lookup == null -> Box(Modifier.fillMaxWidth().padding(12.dp), Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                }
                found.isEmpty() -> Text(
                    if (forBook) "No audiobook of this book on your servers." else "No book of this audiobook on your servers.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                else -> found.forEach { title ->
                    FoundRow(title, paired = lookup.paired?.key == title.key, onPair = { pairing.pairByHand(title) })
                }
            }
            Text(
                "Matched by ISBN, then by title and author, never by the title alone. " +
                    "The paired one is picked for you; pick another or unpair it here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            if (lookup?.byHand == true) {
                TextButton(onClick = { pairing.pairAutomatically() }) { Text("Pair automatically again") }
            }
            if (lookup?.paired != null) {
                OutlinedButton(
                    onClick = {
                        pairing.pairByHand(null)
                        onDismiss()
                    },
                    shape = Pill,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(if (forBook) "Unpair the audiobook" else "Unpair the book") }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun FoundRow(title: PairedTitle, paired: Boolean, onPair: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = !paired, onClick = onPair).padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CoverImage(coverUrl = title.coverUrl, contentDescription = null, modifier = Modifier.width(40.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    title.serverName.takeIf { it.isNotBlank() },
                    title.authorLine.takeIf { it.isNotBlank() },
                    when (title.match) {
                        PairMatch.SAME_BOOK -> "same book on the server"
                        PairMatch.ISBN -> "same ISBN"
                        PairMatch.TITLE_AND_AUTHOR -> "title and author"
                        null -> "found by search"
                    },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (paired) {
            FilledTonalButton(onClick = {}, enabled = false, shape = Pill) { Text("Paired") }
        } else {
            OutlinedButton(onClick = onPair, shape = Pill) { Text("Pair") }
        }
    }
}

/** issue #617 — what the action buttons need for a paired book or audiobook. */
internal class PairingSlot(
    /** Listen: the paired audiobook. Null for no paired audiobook. */
    val onListen: (() -> Unit)?,
    /** The card under the buttons, or nothing. */
    val card: (@Composable () -> Unit)?,
)

/** issue #617 — the card and the sheets for a book's pair, from [BookDetailState]. */
@Composable
internal fun rememberPairingSlot(
    state: BookDetailState,
    detail: BookDetail,
    progress: ReadingProgress?,
    onOpenReader: net.dexxicon.reader.shared.OnOpenReader,
): PairingSlot {
    val pairing = state.pairing
    var showSheet by remember { mutableStateOf(false) }
    val other = pairing.other
    val paired = pairing.lookup?.paired
    pairing.question?.let { q ->
        PairSwitchSheet(q, onAnswer = pairing::answer, onDismiss = pairing::dismissQuestion)
    }
    if (pairing.askingDownload) {
        DownloadBothSheet(
            detail.summary.title,
            isAudiobook = detail.summary.format == ContentFormat.AUDIOBOOK,
            onAnswer = { both -> pairing.answerDownload(both, state::onDownload) },
            onDismiss = pairing::dismissDownload,
        )
    }
    if (showSheet) PairSheet(pairing, detail, onDismiss = { showSheet = false })
    val card: (@Composable () -> Unit)? = if (other != null && paired != null) {
        {
            PairCard(
                other = other,
                serverName = paired.serverName,
                line = if (pairing.pairedAudiobook != null) {
                    pairedPlacesLine(progress, other, pairing.otherProgress)
                } else {
                    pairedBookLine(pairing.otherProgress)
                },
                byHand = pairing.lookup?.byHand == true,
                onOptions = { showSheet = true },
                onReadBook = pairing.pairedBook?.let { { pairing.readBook(progress, detail, onOpenReader) } },
            )
        }
    } else if (pairing.lookup?.found?.any { it.match != null } == true) {
        // Nothing paired, but something like it was found: a quiet way to pair it by hand.
        {
            TextButton(onClick = { showSheet = true }) {
                Icon(Icons.Filled.Headphones, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (detail.summary.format == ContentFormat.EPUB) "Pair with an audiobook" else "Pair with a book")
            }
        }
    } else {
        null
    }
    return PairingSlot(
        onListen = if (pairing.canListen) ({ pairing.listen(progress, onOpenReader) }) else null,
        card = card,
    )
}
