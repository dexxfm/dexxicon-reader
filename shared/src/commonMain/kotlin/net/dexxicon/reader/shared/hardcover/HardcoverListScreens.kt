package net.dexxicon.reader.shared.hardcover

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.hardcover.HardcoverCopy
import net.dexxicon.reader.core.data.hardcover.HardcoverCopyPreview
import net.dexxicon.reader.core.data.hardcover.HardcoverErrors
import net.dexxicon.reader.core.data.hardcover.HardcoverListRules
import net.dexxicon.reader.core.data.hardcover.HardcoverLoad
import net.dexxicon.reader.core.model.BookSummary
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.home.relativeTime
import net.dexxicon.reader.shared.sites.SiteBadge
import net.dexxicon.reader.shared.sites.SiteBrand

/** issue #573 — the round Hardcover button beside a collection's share button. */
@Composable
fun HardcoverCopyButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledTonalIconButton(
        onClick = onClick,
        modifier = modifier.size(44.dp).semantics { contentDescription = "Copy to Hardcover" },
    ) {
        SiteBadge(SiteBrand.HARDCOVER, 24)
    }
}

/**
 * issue #573, boards "copy" and "copied" — a collection or smart shelf made into a list on
 * your Hardcover profile: its name, who can see it (Private to start) and Keep it in step (on).
 * Once copied, the same button shows where it went and what didn't match.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HardcoverCopySheet(
    container: AppContainer,
    serverId: String,
    groupId: String,
    groupName: String,
    groupKind: String,
    books: List<BookSummary>,
    /** The copy already made of this group, if any. */
    copied: HardcoverCopy?,
    onAllowLists: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNotFound: () -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var allowed by remember { mutableStateOf<Boolean?>(null) }
    var preview by remember { mutableStateOf<HardcoverLoad<HardcoverCopyPreview>>(HardcoverLoad.Loading) }
    var name by remember { mutableStateOf(groupName) }
    var privacy by remember { mutableStateOf(HardcoverListRules.PRIVATE) }
    var keep by remember { mutableStateOf(true) }
    var copying by remember { mutableStateOf(false) }
    var made by remember { mutableStateOf(copied) }
    var problem by remember { mutableStateOf<String?>(null) }
    // The screen may only have the first page of a big group: read all of it, as Sync now will.
    val load: suspend () -> HardcoverLoad<HardcoverCopyPreview> = {
        val all = container.copiedGroupBooks(serverId, groupKind, groupId, groupName) ?: books
        container.hardcoverLists.previewCopy(serverId, all)
    }
    LaunchedEffect(groupId) {
        allowed = container.hardcoverAccount.listsAllowed()
        if (allowed == true && made == null) preview = load()
    }
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val copy = made
            when {
                allowed == false -> {
                    Header("Copy to Hardcover")
                    Muted("Hardcover asks once before an app can read or make lists. Its page opens, you tap Allow, and you come back.")
                    Button(onClick = { onClose(); onAllowLists() }, modifier = Modifier.fillMaxWidth()) { Text("Allow lists") }
                }
                copy != null -> Copied(
                    copy = copy,
                    onOpenSettings = { onClose(); onOpenSettings() },
                    onOpenNotFound = { onClose(); onOpenNotFound() },
                    onOpenWeb = { runCatching { uri.openUri(container.hardcoverLists.webUrl(copy)) } },
                )
                else -> {
                    Header("Copy to Hardcover")
                    Muted("Makes a list on your Hardcover profile from this collection.")
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; problem = null },
                        label = { Text("List name") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Label("WHO CAN SEE IT")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(HardcoverListRules.PUBLIC, HardcoverListRules.FOLLOWERS, HardcoverListRules.PRIVATE).forEach { p ->
                            FilterChip(selected = privacy == p, onClick = { privacy = p }, label = { Text(HardcoverListRules.privacyLabel(p)) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Keep it in step", style = MaterialTheme.typography.bodyLarge)
                            Muted("When books join or leave $groupName, the list follows. Books you add on Hardcover yourself stay.")
                        }
                        Switch(checked = keep, onCheckedChange = { keep = it })
                    }
                    when (val p = preview) {
                        HardcoverLoad.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                            Muted("Finding $groupName's books on Hardcover…", Modifier.padding(start = 10.dp))
                        }
                        is HardcoverLoad.Failed -> HardcoverProblem("Couldn't look the books up", p.message) {
                            container.hardcoverLists.retryNow()
                            preview = HardcoverLoad.Loading
                            scope.launch { preview = load() }
                        }
                        is HardcoverLoad.Ready -> {
                            val v = p.value
                            Muted(HardcoverListRules.previewLine(v))
                            problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                            Button(
                                enabled = v.found.isNotEmpty() && name.isNotBlank() && !copying,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    copying = true
                                    scope.launch {
                                        container.hardcoverLists.copy(serverId, groupId, groupName, groupKind, name, privacy, keep, v)
                                            .onSuccess { made = it }
                                            .onFailure { problem = HardcoverErrors.describe(it) }
                                        copying = false
                                    }
                                },
                            ) { Text(if (copying) "Copying…" else "Copy ${HardcoverListRules.books(v.found.size)}") }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun Copied(copy: HardcoverCopy, onOpenSettings: () -> Unit, onOpenNotFound: () -> Unit, onOpenWeb: () -> Unit) {
    Header("On Hardcover as ${copy.listName}")
    Muted(HardcoverListRules.copiedLine(copy, copy.updatedAt.takeIf { it > 0 }?.let(::relativeTime)))
    Muted("${HardcoverListRules.books(copy.books.size)} on the list")
    HardcoverListRules.notFoundLine(copy.notFound)?.let { line ->
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onOpenNotFound) { Text("Find") }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = onOpenSettings, modifier = Modifier.weight(1f)) { Text("Settings") }
        Button(onClick = onOpenWeb, modifier = Modifier.weight(1f)) { Text("Open on Hardcover") }
    }
}

@Composable
private fun Header(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SiteBadge(SiteBrand.HARDCOVER, 36)
        Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
