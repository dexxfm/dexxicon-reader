package net.dexxicon.reader.shared.collections

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.isUnreachable
import net.dexxicon.reader.core.data.CollectionsRepository
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.CollectionHolds
import net.dexxicon.reader.core.model.CreatedCollection
import net.dexxicon.reader.core.model.NewCollectionRule

/** A server as a place for the new collection. */
data class CollectionPlace(
    val serverId: String,
    val serverName: String,
    /** What can be made there; the first is picked to start with. */
    val choices: List<CollectionHolds>,
    val sharedWithEveryone: Boolean = false,
    /** Why none can be made there; null where one can. */
    val problem: String? = null,
    /** The book to put in it, and how many its series has. */
    val bookId: String? = null,
    val seriesSize: Int? = null,
)

/**
 * issue #731 — the "New collection" form, from a book ([book] names it) or from Library, where it
 * first asks each server whether it takes one.
 */
class NewCollectionState(
    private val repository: CollectionsRepository,
    private val scope: CoroutineScope,
    /** The book's title, when it starts with one. */
    val book: String? = null,
    private val known: List<CollectionPlace>? = null,
    private val onCreated: (group: BookGroup, holds: CollectionHolds, hasBook: Boolean) -> Unit,
) {
    var places by mutableStateOf(known.orEmpty())
        private set
    var loading by mutableStateOf(known == null)
        private set

    /** No server answered at all. */
    var unreachable by mutableStateOf(false)
        private set
    var name by mutableStateOf("")
        private set
    var place by mutableStateOf(known?.firstOrNull { it.problem == null })
        private set
    var holds by mutableStateOf(place?.choices?.firstOrNull() ?: CollectionHolds.BOOKS)
        private set
    var saving by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    /** [problem] is about the name, not about reaching the server. */
    var nameTaken by mutableStateOf(false)
        private set

    val canCreate: Boolean get() = name.isNotBlank() && place != null && !saving

    init {
        if (known == null) load()
    }

    fun load() {
        loading = true
        scope.launch {
            val homes = repository.homes()
            unreachable = homes.isNotEmpty() && homes.all { (_, home) -> home is Outcome.Failure && home.error.isUnreachable }
            places = homes.map { (server, home) ->
                when (home) {
                    is Outcome.Success -> CollectionPlace(
                        serverId = server.id,
                        serverName = server.displayName,
                        choices = listOf(home.value.holds),
                        sharedWithEveryone = home.value.sharedWithEveryone,
                        problem = when (home.value.rule) {
                            NewCollectionRule.ALLOWED -> null
                            NewCollectionRule.NEEDS_BOOK -> "A collection here needs a first book. Open a book and choose Add to collection."
                            NewCollectionRule.NOT_ALLOWED -> "Your account may not create collections here."
                        },
                    )
                    is Outcome.Failure -> CollectionPlace(
                        server.id, server.displayName, emptyList(),
                        problem = if (home.error.isUnreachable) "Couldn't reach this server." else "This server had a problem.",
                    )
                }
            }
            places.firstOrNull { it.problem == null }?.let(::choosePlace)
            loading = false
        }
    }

    fun rename(to: String) {
        name = to.take(MAX_NAME)
        problem = null
        nameTaken = false
    }

    fun choosePlace(chosen: CollectionPlace) {
        if (chosen.problem != null) return
        place = chosen
        if (holds !in chosen.choices) holds = chosen.choices.first()
        problem = null
        nameTaken = false
    }

    fun chooseHolds(chosen: CollectionHolds) {
        holds = chosen
        problem = null
        nameTaken = false
    }

    fun create() {
        val at = place ?: return
        if (!canCreate) return
        saving = true
        problem = null
        nameTaken = false
        scope.launch {
            when (val result = repository.create(at.serverId, name, holds, at.bookId)) {
                is Outcome.Success -> when (val made = result.value) {
                    is CreatedCollection.Created -> onCreated(made.group, holds, made.hasBook)
                    CreatedCollection.NameTaken -> {
                        nameTaken = true
                        problem = CollectionTexts.nameTaken(at.serverName)
                    }
                }
                is Outcome.Failure -> problem = CollectionTexts.notCreated(result.error, at.serverName)
            }
            saving = false
        }
    }

    internal companion object {
        /** The shortest limit any of the servers has on a name. */
        const val MAX_NAME = 255

        /** "New collection" from [BookCollectionsState]: each server it can be made on, with the book. */
        fun placesFor(servers: List<ServerCollections>): List<CollectionPlace> = servers.mapNotNull { server ->
            val found = server.found?.takeIf { it.canCreate.isNotEmpty() } ?: return@mapNotNull null
            CollectionPlace(
                serverId = server.serverId,
                serverName = server.serverName,
                choices = found.canCreate,
                sharedWithEveryone = found.sharedWithEveryone,
                bookId = server.bookId,
                seriesSize = found.seriesSize,
            )
        }
    }
}
