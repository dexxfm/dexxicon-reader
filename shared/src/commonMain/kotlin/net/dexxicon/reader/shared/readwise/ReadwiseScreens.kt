package net.dexxicon.reader.shared.readwise

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.currentTimeMillis
import net.dexxicon.reader.core.data.readwise.HighlightedBook
import net.dexxicon.reader.core.data.readwise.ReadwiseStatus
import net.dexxicon.reader.core.data.readwise.ReadwiseSwitch
import net.dexxicon.reader.core.data.readwise.ReadwiseTexts
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.serverapi.readwise.Readwise
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.hardcover.GroupTitle
import net.dexxicon.reader.shared.hardcover.Muted
import net.dexxicon.reader.shared.settings.DefaultsScaffold
import net.dexxicon.reader.shared.sites.Disconnect
import net.dexxicon.reader.shared.sites.KeyCard
import net.dexxicon.reader.shared.sites.SiteBadge
import net.dexxicon.reader.shared.sites.SiteBrand
import net.dexxicon.reader.shared.sites.SiteSwitchRow

/** The book a Readwise screen was opened from. */
data class ReadwiseBookRef(val serverId: String, val bookId: String, val title: String)

/** The small "NEW" mark the mockups put on new rows and sections. */
@Composable
internal fun NewMark() {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text(
            "NEW",
            style = MaterialTheme.typography.labelSmall,
            letterSpacing = 0.6.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

/**
 * issue #796, board 1 — Export highlights, from a book's Highlights and words. Readwise alone
 * for now; more ways out of the app become more rows here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportHighlightsSheet(
    container: AppContainer,
    book: ReadwiseBookRef,
    highlights: Int,
    notes: Int,
    onDismiss: () -> Unit,
    onConnectReadwise: () -> Unit,
) {
    val status by container.readwise.status.collectAsState()
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
            Text("Export highlights", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                ReadwiseTexts.sheetSubtitle(highlights, notes, book.title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            ExportRow(SiteBrand.READWISE, "Readwise", ReadwiseTexts.sheetRow(status), isNew = true) {
                if (!status.connected || status.rejectedAt != null) {
                    onConnectReadwise()
                } else {
                    container.readwise.sendBook(book.serverId, book.bookId)
                }
                onDismiss()
            }
        }
    }
}

@Composable
private fun ExportRow(brand: SiteBrand, title: String, subtitle: String, isNew: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SiteBadge(brand, 40)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (isNew) NewMark()
            }
            Muted(subtitle)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * issue #796, boards 2 and 3 — connecting Readwise: paste the token, check it, choose what goes,
 * and send. [book] is the book it was opened from (null from Settings). [changing] is Change or
 * Paste a new token on Settings › Readwise: only the token.
 */
@Composable
fun ReadwiseConnectScreen(
    container: AppContainer,
    book: ReadwiseBookRef?,
    changing: Boolean,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    DefaultsScaffold("Readwise", onBack) {
        ReadwiseConnectContent(container, book, changing, onDone)
    }
}

@Composable
private fun ReadwiseConnectContent(container: AppContainer, book: ReadwiseBookRef?, changing: Boolean, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val status by container.readwise.status.collectAsState()
    var accepted by remember { mutableStateOf(false) }
    var others by remember { mutableStateOf(true) }
    val books by produceState<List<HighlightedBook>?>(null) { value = container.readwise.highlightedBooks() }
    val rest = books.orEmpty().filter { book == null || it.serverId != book.serverId || it.bookId != book.bookId }
    val sending = (if (book != null) 1 else 0) + if (others) rest.size else 0

    Text(ReadwiseTexts.INTRO, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(12.dp))
    KeyCard(
        SiteBrand.READWISE, "Your Readwise token", ReadwiseTexts.TOKEN_TEXT,
        "Access token", status.tokenHint, "Get your token", Readwise.TOKEN_URL, "Check token", withName = false,
        savedLine = ReadwiseTexts.ACCEPTED, savedMark = true,
    ) { key, _ -> container.readwise.saveToken(key).onSuccess { accepted = true } }
    if (changing) {
        Spacer(Modifier.height(18.dp))
        Button(onClick = onDone, enabled = accepted, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Done") }
        Spacer(Modifier.height(24.dp))
        return
    }
    GroupTitle("Sending")
    SiteSwitchRow(container.readwiseStore, ReadwiseSwitch.KEEP_UP, ReadwiseTexts.KEEP_UP_TITLE, ReadwiseTexts.KEEP_UP_TEXT)
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(ReadwiseTexts.othersTitle(fromBook = book != null), style = MaterialTheme.typography.bodyLarge)
            books?.let { Muted(ReadwiseTexts.othersText(rest.size, rest.sumOf { it.highlights }, fromBook = book != null)) }
        }
        Switch(checked = others, onCheckedChange = { others = it })
    }
    Spacer(Modifier.height(8.dp))
    Button(
        onClick = {
            scope.launch {
                container.readwise.startSending(book?.let { it.serverId to it.bookId }, others)
                onDone()
            }
        },
        enabled = accepted,
        modifier = Modifier.fillMaxWidth().height(48.dp),
    ) { Text(ReadwiseTexts.sendLabel(accepted, sending)) }
    Text(
        ReadwiseTexts.LATER,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 24.dp),
    )
}

/**
 * issue #796, boards 6 and 7 — Settings › Readwise: the token, the two switches, Send all books
 * now and Remove token; a warning card when Readwise turned the token down. Before a token is
 * added it's the connect screen.
 */
@Composable
fun ReadwiseSettingsScreen(container: AppContainer, onBack: () -> Unit, onChangeToken: () -> Unit) {
    val scope = rememberCoroutineScope()
    val status by container.readwise.status.collectAsState()
    // Connecting here stays on the connect screen until its button, even once the token works.
    var connecting by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(status.connected) { if (connecting == null && !status.connected) connecting = true }
    DefaultsScaffold("Readwise", onBack) {
        if (connecting == true || !status.connected) {
            ReadwiseConnectContent(container, book = null, changing = false, onDone = { connecting = false })
            return@DefaultsScaffold
        }
        ReadwiseSettingsContent(container, status, onChangeToken) { scope.launch { container.readwise.removeToken() } }
    }
}

@Composable
private fun ReadwiseSettingsContent(container: AppContainer, status: ReadwiseStatus, onChangeToken: () -> Unit, onRemove: () -> Unit) {
    val scope = rememberCoroutineScope()
    val now = currentTimeMillis()
    val rejected = status.rejectedAt != null
    if (rejected) RejectedCard(status.waiting, onChangeToken)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SiteBadge(SiteBrand.READWISE, 40)
        Column(Modifier.weight(1f)) {
            Text(ReadwiseTexts.tokenTitle(status), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Muted(ReadwiseTexts.tokenText(status, now))
        }
        TextButton(onClick = onChangeToken) { Text("Change", fontWeight = FontWeight.Bold) }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    GroupTitle("Sending")
    SiteSwitchRow(container.readwiseStore, ReadwiseSwitch.KEEP_UP, ReadwiseTexts.KEEP_UP_TITLE, ReadwiseTexts.KEEP_UP_TEXT)
    SiteSwitchRow(container.readwiseStore, ReadwiseSwitch.EDITS, ReadwiseTexts.EDITS_TITLE, ReadwiseTexts.EDITS_TEXT)
    HorizontalDivider(Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Muted(ReadwiseTexts.lastLine(status, now), Modifier.padding(top = 10.dp))
    Spacer(Modifier.height(12.dp))
    Button(
        onClick = { scope.launch { container.readwise.sendAll() } },
        enabled = !rejected && !status.sending,
        modifier = Modifier.fillMaxWidth().height(44.dp),
    ) { Text("Send all books now") }
    Disconnect("Remove token", "Remove", "Remove your Readwise token?", ReadwiseTexts.REMOVE_NOTE, onRemove)
    Text(
        ReadwiseTexts.REMOVE_NOTE,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
    )
}

/** Board 7: Readwise turned the token down. */
@Composable
private fun RejectedCard(waiting: Int, onPaste: () -> Unit) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (dark) Color(0xFF4A2C10) else Color(0xFFFFE3C7),
        contentColor = if (dark) Color(0xFFFFE9D2) else Color(0xFF4A2500),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(ReadwiseTexts.REJECTED_TITLE, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(ReadwiseTexts.rejectedText(waiting), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onPaste) { Text("Paste a new token") }
        }
    }
}

/** issue #796, board 5 — Settings › Export highlights › Readwise's row. */
@Composable
fun readwiseSettingsLine(container: AppContainer): String {
    val status by container.readwise.status.collectAsState()
    return ReadwiseTexts.settingsRow(status, currentTimeMillis())
}

/** The Export button in a book's Highlights and words header (board 1). */
@Composable
fun ExportButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        contentPadding = PaddingValues(start = 12.dp, end = 14.dp),
        modifier = Modifier.height(38.dp),
    ) {
        Icon(Icons.Outlined.IosShare, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.size(7.dp))
        Text("Export")
    }
}
