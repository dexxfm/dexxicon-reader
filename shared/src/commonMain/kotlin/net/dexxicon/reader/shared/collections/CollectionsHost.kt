package net.dexxicon.reader.shared.collections

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CollectionsRepository
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.CollectionRights

/**
 * issues #731, #732, #743 — the app's one place for collection sheets, dialogs and their messages,
 * so a book's menu on any screen can open "Add to collection", and a collection's menu can rename
 * or delete it. `App` provides it as [LocalCollections].
 */
class CollectionsHost(
    val repository: CollectionsRepository,
    private val scope: CoroutineScope,
    private val snackbar: SnackbarHostState,
    private val isOffline: () -> Boolean,
    private val onOpenGroup: (BookGroup) -> Unit,
) {
    private var adding by mutableStateOf<BookCollectionsState?>(null)
    private var creating by mutableStateOf<NewCollectionState?>(null)
    private var renaming by mutableStateOf<RenameCollectionState?>(null)
    private var deleting by mutableStateOf<DeleteCollectionState?>(null)

    /** The servers whose books can go in collections from the app. */
    val serverIds: StateFlow<Set<String>> =
        repository.serverNames.map { it.keys }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** Opens "Add to collection" for a book with these `(serverId, bookId)` copies. */
    fun add(title: String, copies: List<Pair<String, String>>) {
        adding = BookCollectionsState(repository, title, copies, scope)
    }

    /** Opens "New collection" without a book. */
    fun create() {
        creating = NewCollectionState(repository, scope) { group, _, _ ->
            creating = null
            say("${group.name} created", "Open") { onOpenGroup(group) }
        }
    }

    /** issue #743 — opens "Rename collection"; [onRenamed] has it under its new name. */
    fun rename(group: BookGroup, onRenamed: (BookGroup) -> Unit = {}) {
        renaming = RenameCollectionState(repository, scope, group) { renamed ->
            renaming = null
            onRenamed(renamed)
        }
    }

    /**
     * issue #743 — asks before deleting [group], then deletes it. [onDeleted] leaves a screen
     * that showed it; the message comes wherever the app goes next.
     */
    fun delete(group: BookGroup, rights: CollectionRights, count: Int? = group.bookCount, onDeleted: () -> Unit = {}) {
        deleting = DeleteCollectionState(
            repository, scope, group, rights, count,
            onDeleted = {
                deleting = null
                onDeleted()
                say(CollectionTexts.deleted(group.name))
            },
            onFailed = { error ->
                deleting = null
                say(CollectionTexts.notDeleted(error, group.serverLabel))
            },
        )
    }

    /**
     * Takes a book out of [collection], with Undo. It leaves the list on screen first
     * ([onTakenOut]) and comes back ([onPutBack]) when the server refuses, or on Undo.
     */
    fun remove(
        collection: BookGroup,
        bookId: String,
        onTakenOut: () -> Unit,
        onPutBack: () -> Unit,
        /** Once the server has done it. */
        onRemoved: () -> Unit,
    ) {
        val server = collection.serverName ?: "your server"
        onTakenOut()
        scope.launch {
            when (val result = repository.setMember(collection, bookId, inIt = false)) {
                is Outcome.Failure -> {
                    onPutBack()
                    say(CollectionTexts.notRemoved(result.error, server))
                }
                is Outcome.Success -> {
                    onRemoved()
                    say("Removed from ${collection.name}", "Undo") { putBack(collection, bookId, server, onPutBack) }
                }
            }
        }
    }

    private suspend fun putBack(collection: BookGroup, bookId: String, server: String, onPutBack: () -> Unit) {
        when (val result = repository.setMember(collection, bookId, inIt = true)) {
            is Outcome.Success -> onPutBack()
            is Outcome.Failure -> say(CollectionTexts.notPutBack(result.error, server))
        }
    }

    private fun say(text: String, action: String? = null, onAction: suspend () -> Unit = {}) {
        scope.launch {
            // A newer message takes the place of one still showing, rather than waiting for it.
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(
                text,
                actionLabel = action,
                withDismissAction = true,
                duration = if (action == null) SnackbarDuration.Short else SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) onAction()
        }
    }

    @Composable
    fun Sheets() {
        adding?.let { state -> AddToCollectionSheet(repository, state, isOffline, onDismiss = { adding = null }) }
        creating?.let { state -> NewCollectionSheet(state, isOffline, onDismiss = { creating = null }) }
        renaming?.let { state -> RenameCollectionSheet(state, onDismiss = { renaming = null }) }
        deleting?.let { state -> DeleteCollectionDialog(state, onDismiss = { deleting = null }) }
    }
}

/** Null outside the app's own screens. */
val LocalCollections = staticCompositionLocalOf<CollectionsHost?> { null }
