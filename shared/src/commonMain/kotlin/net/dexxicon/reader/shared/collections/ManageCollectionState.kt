package net.dexxicon.reader.shared.collections

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.data.CollectionsRepository
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.CollectionRights
import net.dexxicon.reader.core.model.RenamedCollection

/** The server a collection is on, by name, for the sheets' and messages' wording. */
internal val BookGroup.serverLabel: String get() = serverName ?: "your server"

/**
 * issue #743 — what a collection's menus offer besides pinning: Rename and Delete where this
 * account may, and otherwise a line saying why not. Smart shelves and servers that don't say
 * ([rights] null) get neither.
 */
internal data class CollectionMenu(val rename: Boolean, val delete: Boolean, val note: String?) {
    companion object {
        fun of(group: BookGroup, rights: CollectionRights?): CollectionMenu = when {
            group.kind != BookGroupKind.COLLECTION || rights == null -> CollectionMenu(rename = false, delete = false, note = null)
            !rights.canChange -> CollectionMenu(rename = false, delete = false, note = CollectionTexts.locked(rights.ownedByOther, group.serverLabel))
            else -> CollectionMenu(rights.canRename, rights.canDelete, note = null)
        }
    }
}

/** issue #743 — "Rename collection": the name, and what came of saving it. */
class RenameCollectionState(
    private val repository: CollectionsRepository,
    private val scope: CoroutineScope,
    val group: BookGroup,
    private val onRenamed: (BookGroup) -> Unit,
) {
    val serverName: String get() = group.serverLabel

    var name by mutableStateOf(group.name)
        private set
    var saving by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    /** [problem] is about the name, not about reaching the server. */
    var nameTaken by mutableStateOf(false)
        private set

    /** Something to save: not blank, and not the name it has (a change of capitals counts). */
    val canSave: Boolean get() = name.isNotBlank() && name.trim() != group.name && !saving

    fun edit(to: String) {
        name = to.take(NewCollectionState.MAX_NAME)
        problem = null
        nameTaken = false
    }

    fun save() {
        if (!canSave) return
        saving = true
        problem = null
        nameTaken = false
        scope.launch {
            when (val result = repository.rename(group, name)) {
                is Outcome.Success -> when (val done = result.value) {
                    is RenamedCollection.Renamed -> onRenamed(done.group)
                    RenamedCollection.NameTaken -> {
                        nameTaken = true
                        problem = CollectionTexts.nameTaken(serverName)
                    }
                }
                is Outcome.Failure -> problem = CollectionTexts.notRenamed(result.error, serverName)
            }
            saving = false
        }
    }
}

/** issue #743 — the question before a collection is deleted, then deleting it. */
class DeleteCollectionState(
    private val repository: CollectionsRepository,
    private val scope: CoroutineScope,
    val group: BookGroup,
    rights: CollectionRights,
    /** What it holds, where known: the page's own count can be better than the list's. */
    count: Int? = group.bookCount,
    private val onDeleted: () -> Unit,
    private val onFailed: (DexxiconError) -> Unit,
) {
    val title: String = CollectionTexts.deleteTitle(group.name)
    val text: String = CollectionTexts.deleteText(rights.sharedWithEveryone, group.serverLabel, rights.holds, count)

    var deleting by mutableStateOf(false)
        private set

    fun delete() {
        if (deleting) return
        deleting = true
        scope.launch {
            when (val result = repository.delete(group)) {
                is Outcome.Success -> onDeleted()
                is Outcome.Failure -> onFailed(result.error)
            }
            deleting = false
        }
    }
}
