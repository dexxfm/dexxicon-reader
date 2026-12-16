package net.dexxicon.reader.shared.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.common.isUnreachable
import net.dexxicon.reader.core.data.CollectionsRepository
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.model.BookCollection
import net.dexxicon.reader.core.model.CollectionHolds

/**
 * issue #732 — "Add to collection": every collection on the servers that have the book, ticked
 * where it's in. "New collection" (issue #731) takes the sheet over and comes back to the list.
 */
@Composable
fun AddToCollectionSheet(
    repository: CollectionsRepository,
    state: BookCollectionsState,
    /** The device has no connection at all, as opposed to a server that isn't answering. */
    isOffline: () -> Boolean,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf<NewCollectionState?>(null) }
    LaunchedEffect(state) { state.load() }
    CollectionSheet(onDismiss) {
        val form = creating
        if (form != null) {
            NewCollectionForm(form, isOffline, onClose = { creating = null })
        } else {
            CollectionList(
                state = state,
                isOffline = isOffline,
                onNew = {
                    creating = NewCollectionState(
                        repository = repository,
                        scope = scope,
                        book = state.title,
                        known = NewCollectionState.placesFor(state.servers),
                        onCreated = { group, holds, hasBook ->
                            state.created(group, holds, hasBook)
                            creating = null
                        },
                    )
                },
                onDone = onDismiss,
            )
        }
    }
}

/** issue #743 — "Rename collection": the name, prefilled, and Save once it's a new one. */
@Composable
fun RenameCollectionSheet(state: RenameCollectionState, onDismiss: () -> Unit) {
    CollectionSheet(onDismiss) {
        SheetTitle("Rename collection", state.serverName)
        OutlinedTextField(
            value = state.name,
            onValueChange = state::edit,
            label = { Text("Name") },
            singleLine = true,
            // Not switched off: that would take the cursor away from a name to be corrected.
            readOnly = state.saving,
            isError = state.nameTaken,
            supportingText = state.problem?.let { text ->
                { Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { state.save() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
        )
        SheetButton(
            when {
                state.saving -> "Saving…"
                state.problem != null && !state.nameTaken -> "Try again"
                else -> "Save"
            },
            enabled = state.canSave,
            onClick = state::save,
        )
    }
}

/** issue #743 — "Delete …?": what goes and what stays, Cancel or Delete. */
@Composable
fun DeleteCollectionDialog(state: DeleteCollectionState, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (!state.deleting) onDismiss() },
        title = { Text(state.title) },
        text = { Text(state.text) },
        confirmButton = {
            TextButton(onClick = state::delete, enabled = !state.deleting) {
                Text(if (state.deleting) "Deleting…" else "Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !state.deleting) { Text("Cancel") } },
    )
}

/** issue #731 — "New collection" from Library. */
@Composable
fun NewCollectionSheet(state: NewCollectionState, isOffline: () -> Boolean, onDismiss: () -> Unit) {
    CollectionSheet(onDismiss) { NewCollectionForm(state, isOffline, onClose = onDismiss) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CollectionSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        scrimColor = einkSheetScrim(),
        dragHandle = EinkAwareSheetHandle,
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(bottom = 16.dp), content = content)
    }
}

@Composable
private fun ColumnScope.CollectionList(
    state: BookCollectionsState,
    isOffline: () -> Boolean,
    onNew: () -> Unit,
    onDone: () -> Unit,
) {
    val servers = state.servers
    SheetTitle("Add to collection", listOfNotNull(state.title, servers.singleOrNull()?.serverName).joinToString(" · "))
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        when {
            servers.none { it.found != null } && !state.loaded -> Waiting()
            servers.all { it.error != null } -> Unreachable(
                offline = isOffline(),
                names = servers.filter { it.error?.isUnreachable == true }.joinToString(" or ") { it.serverName },
                offlineText = "Collections are kept on your server. Connect to the internet and try again.",
                onRetry = state::load,
            )
            servers.all { it.found?.canChange == false } -> SheetMessage(
                Icons.Filled.Lock,
                "You can't change collections here",
                "Your account on ${servers.joinToString(" and ") { it.serverName }} can look at collections but not change them. " +
                    "Ask the person who runs the server to allow it.",
            )
            else -> {
                val empty = servers.all { it.found?.collections?.isEmpty() == true }
                if (empty) {
                    SheetMessage(
                        Icons.Filled.CollectionsBookmark,
                        "No collections yet",
                        "${servers.singleOrNull()?.let { "${it.serverName} has" } ?: "Your servers have"} no collections. " +
                            "Create the first one, and the book goes straight into it.",
                    )
                }
                if (servers.any { it.found?.canCreate.orEmpty().isNotEmpty() }) NewCollectionRow(onNew)
                if (!empty) {
                    servers.forEach { server ->
                        ServerSection(server, named = servers.size > 1, notes = state.notes, onToggle = state::toggle, onRetry = state::load)
                    }
                    Text(
                        if (servers.any { s -> s.found?.collections.orEmpty().any { it.holds != CollectionHolds.BOOKS } }) {
                            "Tap one to add to it, or tap it again to take out. The comics themselves stay in your library."
                        } else {
                            "Tap a collection to add the book, or tap it again to take the book out. The book itself stays in your library."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
    SheetButton("Done", onClick = onDone)
}

@Composable
private fun ServerSection(
    server: ServerCollections,
    named: Boolean,
    notes: Map<String, RowNote>,
    onToggle: (BookCollection) -> Unit,
    onRetry: () -> Unit,
) {
    val found = server.found
    val error = server.error
    if (named) SectionHeading(server.serverName)
    when {
        error != null -> Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = "Try again", onClick = onRetry).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Text(
                if (error.isUnreachable) "Couldn't reach ${server.serverName}. Tap to try again." else "${server.serverName} had a problem. Tap to try again.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 14.dp),
            )
        }
        found == null -> Waiting()
        found.collections.isEmpty() -> Text(
            "No collections yet",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
        else -> {
            // A comic server has two kinds, which add different amounts: each says what.
            val split = found.collections.any { it.holds != CollectionHolds.BOOKS }
            found.collections.groupBy { it.holds }.forEach { (holds, rows) ->
                if (split) SectionHeading(CollectionTexts.heading(holds), CollectionTexts.adds(holds, found.seriesSize))
                rows.forEach { row -> CollectionRow(row, notes[row.group.key], onToggle = { onToggle(row) }) }
            }
        }
    }
}

@Composable
private fun NewCollectionRow(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, TileShape), Alignment.Center) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
        }
        Text(
            "New collection",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 14.dp),
        )
    }
}

@Composable
private fun CollectionRow(row: BookCollection, note: RowNote?, onToggle: () -> Unit) {
    val saving = note?.saving == true
    val problem = note?.problem
    val under = when {
        saving -> if (note.adding) "Adding…" else "Removing…"
        problem != null -> problem
        !row.editable -> "${if (row.hasBook) "Already in this one" else "Shared with you"}. Only its owner can change it."
        else -> row.group.bookCount?.let { CollectionTexts.count(row.holds, it) }
    }
    val tap = if (row.editable) {
        Modifier.toggleable(value = row.hasBook, enabled = !saving, role = Role.Checkbox, onValueChange = { onToggle() })
    } else {
        Modifier.semantics(mergeDescendants = true) {}
    }
    Row(
        Modifier.fillMaxWidth().then(tap).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.secondaryContainer, TileShape), Alignment.Center) {
            Icon(
                if (row.holds == CollectionHolds.ISSUES) Icons.AutoMirrored.Filled.FormatListBulleted else Icons.Filled.CollectionsBookmark,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(
                row.group.name,
                style = MaterialTheme.typography.titleMedium,
                color = if (row.editable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            under?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Box(Modifier.size(32.dp), Alignment.Center) {
            when {
                saving -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                !row.editable -> Icon(
                    Icons.Filled.Lock,
                    contentDescription = if (row.hasBook) "Locked. The book is in it" else "Locked",
                    modifier = Modifier.size(20.dp),
                )
                else -> Checkbox(checked = row.hasBook, onCheckedChange = null)
            }
        }
    }
}

@Composable
private fun ColumnScope.NewCollectionForm(state: NewCollectionState, isOffline: () -> Boolean, onClose: () -> Unit) {
    val only = state.places.singleOrNull()
    SheetTitle(
        "New collection",
        when {
            state.book != null -> listOfNotNull(state.book, only?.serverName).joinToString(" · ")
            else -> only?.serverName ?: "A list of books you put together yourself."
        },
    )
    when {
        state.loading -> Waiting()
        state.unreachable -> {
            Unreachable(
                offline = isOffline(),
                names = state.places.joinToString(" or ") { it.serverName },
                offlineText = "Collections are kept on your server. Connect to the internet to create one.",
                onRetry = state::load,
            )
            SheetButton("Close", onClick = onClose)
        }
        only?.problem != null -> {
            SheetMessage(Icons.Filled.Lock, "You can't create one from here", only.problem)
            SheetButton("Close", onClick = onClose)
        }
        else -> {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = state.name,
                    onValueChange = state::rename,
                    label = { Text("Name") },
                    singleLine = true,
                    // Not switched off: that would take the cursor away from a name to be corrected.
                    readOnly = state.saving,
                    isError = state.nameTaken,
                    supportingText = state.problem?.let { text ->
                        { Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                    },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { state.create() }),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                )
                if (state.places.size > 1) {
                    SectionHeading("Where to keep it")
                    Column(Modifier.selectableGroup()) {
                        state.places.forEach { place ->
                            Choice(
                                title = place.serverName,
                                text = place.problem ?: whereText(place, fromBook = state.book != null),
                                selected = state.place?.serverId == place.serverId,
                                locked = place.problem != null,
                                onClick = { state.choosePlace(place) },
                            )
                        }
                    }
                }
                state.place?.takeIf { it.choices.size > 1 }?.let { place ->
                    SectionHeading("What to make")
                    Column(Modifier.selectableGroup()) {
                        place.choices.forEach { holds ->
                            Choice(
                                title = CollectionTexts.kind(holds),
                                text = CollectionTexts.kindAdds(holds, place.seriesSize),
                                selected = state.holds == holds,
                                locked = false,
                                onClick = { state.chooseHolds(holds) },
                            )
                        }
                    }
                }
                // With several servers to pick from, each says it for itself.
                if (only != null) WhoSeesIt(whereText(only, fromBook = state.book != null))
            }
            SheetButton(
                when {
                    state.saving -> "Creating…"
                    state.problem != null && !state.nameTaken -> "Try again"
                    state.book != null -> "Create and add"
                    else -> "Create"
                },
                enabled = state.canCreate,
                onClick = state::create,
            )
        }
    }
}

/** From Library a comic server makes a reading list; from a book, "What to make" says so instead. */
private fun whereText(place: CollectionPlace, fromBook: Boolean): String =
    (if (!fromBook && place.choices == listOf(CollectionHolds.ISSUES)) "Made as a reading list. " else "") +
        CollectionTexts.seenBy(place.sharedWithEveryone)

@Composable
private fun WhoSeesIt(text: String) {
    Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.Filled.Visibility,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

@Composable
private fun Choice(title: String, text: String, selected: Boolean, locked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = !locked, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), Alignment.Center) {
            if (locked) {
                Icon(Icons.Filled.Lock, contentDescription = "Not available", modifier = Modifier.size(20.dp))
            } else {
                RadioButton(selected = selected, onClick = null)
            }
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = if (locked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---- the sheets' parts ----

private val TileShape = RoundedCornerShape(12.dp)

@Composable
private fun Waiting() {
    Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun SheetTitle(title: String, under: String) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            under,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SectionHeading(text: String, under: String? = null) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        under?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** No server gave its collections: the device is offline, none answered, or they had a problem. */
@Composable
private fun Unreachable(offline: Boolean, names: String, offlineText: String, onRetry: () -> Unit) {
    when {
        offline -> SheetMessage(Icons.Filled.WifiOff, "You're offline", offlineText, onRetry)
        names.isNotEmpty() ->
            SheetMessage(Icons.Filled.CloudOff, "Couldn't reach $names", "Collections are kept on your server, and it isn't answering.", onRetry)
        else -> SheetMessage(Icons.Filled.CloudOff, "Couldn't load your collections", "Your server answered, but had a problem.", onRetry)
    }
}

/** A picture, a line and what to do about it, where there's no list to show. */
@Composable
internal fun SheetMessage(icon: ImageVector, title: String, text: String, onRetry: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(60.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), Alignment.Center) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        onRetry?.let { FilledTonalButton(onClick = it) { Text("Try again") } }
    }
}

@Composable
private fun SheetButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Spacer(Modifier.height(8.dp))
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(min = 52.dp),
    ) { Text(text, style = MaterialTheme.typography.titleMedium) }
}
