package net.dexxicon.reader.shared.collections

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.data.CollectionEdit
import net.dexxicon.reader.core.data.CollectionsRepository
import net.dexxicon.reader.core.data.catalog.CollectionEditor
import net.dexxicon.reader.core.model.BookCollection
import net.dexxicon.reader.core.model.BookCollections
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.CollectionHolds
import net.dexxicon.reader.core.model.CollectionRights
import net.dexxicon.reader.core.model.CreatedCollection
import net.dexxicon.reader.core.model.HomeLayout
import net.dexxicon.reader.core.model.NewCollectionRule
import net.dexxicon.reader.core.model.RenamedCollection
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.shared.library.CollectionsUiState
import net.dexxicon.reader.shared.library.after
import org.junit.Test

/**
 * issues #731, #732, #743 — the "Add to collection" list, the "New collection" form, and renaming and
 * deleting a collection, without their screens.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CollectionStatesTest {

    private val home = Server(id = "home", displayName = "Home library", baseUrl = "https://home.test")
    private val comics = Server(id = "comics", displayName = "Comics server", baseUrl = "https://comics.test")
    private val plain = Server(id = "plain", displayName = "Catalog", baseUrl = "https://plain.test")

    private fun group(server: Server, id: String, count: Int? = null) =
        BookGroup(server.id, BookGroupKind.COLLECTION, id, "List $id", bookCount = count, serverName = server.displayName)

    private fun row(server: Server, id: String, hasBook: Boolean, count: Int = 5, editable: Boolean = true) =
        BookCollection(group(server, id, count), CollectionHolds.BOOKS, hasBook, editable)

    /** A server's collections in memory; [failure] is what every change throws while it's set. */
    private inner class FakeEditor(
        val server: Server,
        var rows: List<BookCollection>,
        val rule: NewCollectionRule = NewCollectionRule.ALLOWED,
        val canCreate: List<CollectionHolds> = listOf(CollectionHolds.BOOKS),
        override val holds: CollectionHolds = CollectionHolds.BOOKS,
    ) : CollectionEditor {
        var failure: Exception? = null
        var wait: CompletableDeferred<Unit>? = null
        val log = mutableListOf<String>()
        var asked = 0
        var createsWithBook = false

        override suspend fun forBook(server: Server, bookId: String): BookCollections {
            asked++
            failure?.let { throw it }
            return BookCollections(rows, canCreate)
        }

        override suspend fun setMember(server: Server, collection: BookGroup, bookId: String, inIt: Boolean) {
            wait?.await()
            failure?.let { throw it }
            log += "${if (inIt) "+" else "-"}${collection.id}:$bookId"
        }

        override suspend fun changeable(server: Server, collection: BookGroup): CollectionHolds? = null

        override suspend fun newCollectionRule(server: Server): NewCollectionRule {
            failure?.let { throw it }
            return rule
        }

        override suspend fun create(server: Server, name: String, holds: CollectionHolds, bookId: String?): CreatedCollection {
            failure?.let { throw it }
            if (name == "Taken") return CreatedCollection.NameTaken
            log += "create $name $holds $bookId"
            return CreatedCollection.Created(group(server, "new").copy(name = name), hasBook = createsWithBook)
        }

        /** issue #743 — by id; one missing here is one the server didn't list. */
        var rights: Map<String, CollectionRights> = emptyMap()

        override suspend fun rights(server: Server, collections: List<BookGroup>): Map<String, CollectionRights> {
            failure?.let { throw it }
            return rights.filterKeys { id -> collections.any { it.id == id } }
        }

        override suspend fun rename(server: Server, collection: BookGroup, name: String): RenamedCollection {
            failure?.let { throw it }
            if (name == "Taken") return RenamedCollection.NameTaken
            log += "rename ${collection.id} $name"
            return RenamedCollection.Renamed(collection.copy(name = name))
        }

        override suspend fun delete(server: Server, collection: BookGroup) {
            wait?.await()
            failure?.let { throw it }
            log += "delete ${collection.id}"
        }
    }

    /** issue #743 — Home's layout, as the repository changes it. */
    private var layout = HomeLayout()

    private fun repository(vararg editors: FakeEditor) = CollectionsRepository(
        servers = flowOf(editors.map { it.server } + plain),
        editorOf = { server -> editors.firstOrNull { it.server.id == server.id } },
        io = Dispatchers.Unconfined,
        updateHomeLayout = { change -> layout = change(layout) },
    )

    private fun TestScope.onePage(editor: FakeEditor, vararg copies: Pair<String, String> = arrayOf("home" to "7")) =
        BookCollectionsState(repository(editor), "The Glass Orchard", copies.toList(), backgroundScope).also { it.load() }

    @Test
    fun `a tick is saved at once, and the count goes up`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, listOf(row(home, "1", hasBook = false, count = 9), row(home, "2", hasBook = true)))
        val state = onePage(editor)
        assertThat(state.count).isEqualTo(1)

        state.toggle(state.servers.single().found!!.collections.first())

        assertThat(editor.log).containsExactly("+1:7")
        val after = state.servers.single().found!!.collections.first()
        assertThat(after.hasBook).isTrue()
        assertThat(after.group.bookCount).isEqualTo(10)
        assertThat(state.count).isEqualTo(2)
        assertThat(state.notes).isEmpty()

        state.toggle(after)
        assertThat(editor.log).containsExactly("+1:7", "-1:7").inOrder()
        assertThat(state.servers.single().found!!.collections.first().group.bookCount).isEqualTo(9)
    }

    @Test
    fun `while a tick is being saved, tapping again does nothing`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, listOf(row(home, "1", hasBook = false)))
        val state = onePage(editor)
        editor.wait = CompletableDeferred()
        val row = state.servers.single().found!!.collections.single()

        state.toggle(row)
        state.toggle(row)
        assertThat(state.notes.values.single()).isEqualTo(RowNote(saving = true, adding = true))

        editor.wait!!.complete(Unit)
        assertThat(editor.log).containsExactly("+1:7")
    }

    @Test
    fun `a change that failed says why and leaves the tick as it was`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, listOf(row(home, "1", hasBook = false)))
        val state = onePage(editor)
        editor.failure = IOException("refused")

        state.toggle(state.servers.single().found!!.collections.single())

        assertThat(state.servers.single().found!!.collections.single().hasBook).isFalse()
        assertThat(state.notes.values.single().problem).isEqualTo("Not added: couldn't reach Home library. Tap to try again.")
    }

    @Test
    fun `a locked collection can't be ticked`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, listOf(row(home, "1", hasBook = false, editable = false)))
        val state = onePage(editor)
        state.toggle(state.servers.single().found!!.collections.single())
        assertThat(editor.log).isEmpty()
        assertThat(state.notes).isEmpty()
    }

    @Test
    fun `taking out the last book asks the server again, which may have dropped the list`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, listOf(row(home, "1", hasBook = true, count = 1)))
        val state = onePage(editor)
        editor.rows = emptyList()

        state.toggle(state.servers.single().found!!.collections.single())

        assertThat(editor.asked).isEqualTo(2)
        assertThat(state.servers.single().found!!.collections).isEmpty()
    }

    @Test
    fun `a book on two servers shows both, and one not answering doesn't hide the other`() = runTest(UnconfinedTestDispatcher()) {
        val one = FakeEditor(home, listOf(row(home, "1", hasBook = true)))
        val two = FakeEditor(comics, emptyList()).apply { failure = IOException("refused") }
        val state = BookCollectionsState(
            repository(one, two), "Night Signals", listOf("home" to "7", "plain" to "x", "comics" to "c9"), backgroundScope,
        )
        state.load()

        assertThat(state.servers.map { it.serverName }).containsExactly("Home library", "Comics server").inOrder()
        assertThat(state.loaded).isTrue()
        assertThat(state.servers.last().error).isInstanceOf(DexxiconError.Network::class.java)

        two.failure = null
        state.load()
        assertThat(state.servers.last().error).isNull()
        assertThat(state.servers.last().found).isNotNull()
    }

    @Test
    fun `a new collection comes first, ticked`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, listOf(row(home, "1", hasBook = false)))
        val state = onePage(editor)
        val form = NewCollectionState(
            repository(editor), backgroundScope, book = state.title, known = NewCollectionState.placesFor(state.servers), onCreated = state::created,
        )
        assertThat(form.canCreate).isFalse()

        form.rename("Winter reading")
        form.create()

        assertThat(editor.log).containsExactly("create Winter reading BOOKS 7", "+new:7").inOrder()
        val first = state.servers.single().found!!.collections.first()
        assertThat(first.group.name).isEqualTo("Winter reading")
        assertThat(first.hasBook).isTrue()
        assertThat(first.group.bookCount).isEqualTo(1)
    }

    @Test
    fun `a server that starts the collection with the book isn't asked to add it again`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, emptyList()).apply { createsWithBook = true }
        repository(editor).create("home", "  Winter reading ", CollectionHolds.BOOKS, "7")
        assertThat(editor.log).containsExactly("create Winter reading BOOKS 7")
    }

    @Test
    fun `a name that's taken keeps the form open and says so`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, emptyList())
        var created = false
        val form = NewCollectionState(repository(editor), backgroundScope) { _, _, _ -> created = true }

        form.rename("Taken")
        form.create()
        assertThat(form.problem).isEqualTo("Home library already has a collection with this name. Choose another one.")
        assertThat(form.nameTaken).isTrue()
        assertThat(created).isFalse()

        form.rename("Winter reading")
        assertThat(form.problem).isNull()
        form.create()
        assertThat(created).isTrue()
    }

    @Test
    fun `from Library each server says whether it takes one, and the first that does is chosen`() = runTest(UnconfinedTestDispatcher()) {
        val needsBook = FakeEditor(home, emptyList(), rule = NewCollectionRule.NEEDS_BOOK)
        val lists = FakeEditor(comics, emptyList(), holds = CollectionHolds.ISSUES)
        val form = NewCollectionState(repository(needsBook, lists), backgroundScope) { _, _, _ -> }

        assertThat(form.places.map { it.serverName }).containsExactly("Home library", "Comics server").inOrder()
        assertThat(form.places.first().problem).startsWith("A collection here needs a first book.")
        assertThat(form.place?.serverId).isEqualTo("comics")
        assertThat(form.holds).isEqualTo(CollectionHolds.ISSUES)
        form.choosePlace(form.places.first())
        assertThat(form.place?.serverId).isEqualTo("comics")
    }

    @Test
    fun `with no server answering the form offers to try again`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, emptyList()).apply { failure = IOException("refused") }
        val form = NewCollectionState(repository(editor), backgroundScope) { _, _, _ -> }
        assertThat(form.unreachable).isTrue()

        editor.failure = null
        form.load()
        assertThat(form.unreachable).isFalse()
        assertThat(form.place?.serverId).isEqualTo("home")
    }

    @Test
    fun `losing the server while creating is told apart from a refusal`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, emptyList())
        val form = NewCollectionState(repository(editor), backgroundScope) { _, _, _ -> }
        form.rename("Winter reading")
        editor.failure = IOException("refused")
        form.create()
        assertThat(form.problem).isEqualTo("Couldn't reach Home library, so the collection wasn't created.")
        assertThat(form.nameTaken).isFalse()
        assertThat(form.canCreate).isTrue()
    }

    @Test
    fun `the words count what each kind holds`() {
        assertThat(CollectionTexts.chip(0)).isEqualTo("Add to collection")
        assertThat(CollectionTexts.chip(1)).isEqualTo("In 1 collection")
        assertThat(CollectionTexts.chip(3)).isEqualTo("In 3 collections")
        assertThat(CollectionTexts.count(CollectionHolds.BOOKS, 1)).isEqualTo("1 book")
        assertThat(CollectionTexts.count(CollectionHolds.ISSUES, 14)).isEqualTo("14 issues")
        assertThat(CollectionTexts.count(CollectionHolds.SERIES, 1)).isEqualTo("1 series")
        assertThat(CollectionTexts.adds(CollectionHolds.SERIES, 24)).isEqualTo("Adds the whole series, all 24 issues.")
        assertThat(CollectionTexts.adds(CollectionHolds.SERIES, 1)).isEqualTo("Adds the whole series.")
        assertThat(CollectionTexts.notRemoved(DexxiconError.Unsupported("Comics server doesn't keep empty lists."), "Comics server"))
            .isEqualTo("Not removed: Comics server doesn't keep empty lists.")
    }

    // --- issue #743: renaming and deleting a collection -----------------------------------

    private val summer = group(home, "1", count = 6).copy(name = "Summer reading")

    @Test
    fun `Save waits for a new name, and a change of capitals is one`() = runTest(UnconfinedTestDispatcher()) {
        val form = RenameCollectionState(repository(FakeEditor(home, emptyList())), backgroundScope, summer) {}
        assertThat(form.name).isEqualTo("Summer reading")
        assertThat(form.canSave).isFalse()
        form.edit("   ")
        assertThat(form.canSave).isFalse()
        form.edit("Summer reading ")
        assertThat(form.canSave).isFalse()
        form.edit("Summer Reading")
        assertThat(form.canSave).isTrue()
        form.edit("x".repeat(300))
        assertThat(form.name).hasLength(NewCollectionState.MAX_NAME)
    }

    @Test
    fun `a rename is saved trimmed, the pin follows, and the screens are told`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, emptyList())
        val repository = repository(editor)
        layout = HomeLayout().pinned(summer)
        val edits = mutableListOf<CollectionEdit>()
        backgroundScope.launch { repository.edits.collect { edits += it } }
        var renamed: BookGroup? = null
        val form = RenameCollectionState(repository, backgroundScope, summer) { renamed = it }

        form.edit("  Summer reading 2027 ")
        form.save()

        assertThat(editor.log).containsExactly("rename 1 Summer reading 2027")
        assertThat(renamed?.name).isEqualTo("Summer reading 2027")
        assertThat(layout.pinned.single().name).isEqualTo("Summer reading 2027")
        assertThat(edits).containsExactly(CollectionEdit.Renamed(summer, "Summer reading 2027"))
        assertThat(form.saving).isFalse()
    }

    @Test
    fun `a taken name keeps the sheet open and says so in the server's name`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, emptyList())
        layout = HomeLayout().pinned(summer)
        var renamed = false
        val form = RenameCollectionState(repository(editor), backgroundScope, summer) { renamed = true }

        form.edit("Taken")
        form.save()

        assertThat(renamed).isFalse()
        assertThat(form.nameTaken).isTrue()
        assertThat(form.problem).isEqualTo("Home library already has a collection with this name. Choose another one.")
        assertThat(layout.pinned.single().name).isEqualTo("Summer reading")
        form.edit("Taken, 2")
        assertThat(form.problem).isNull()
        assertThat(form.nameTaken).isFalse()
    }

    @Test
    fun `a rename that couldn't reach the server says so, and can be tried again`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, emptyList())
        val form = RenameCollectionState(repository(editor), backgroundScope, summer) {}
        editor.failure = IOException("refused")
        form.edit("Winter reading")
        form.save()
        assertThat(form.problem).isEqualTo("Couldn't reach Home library, so the name wasn't changed.")
        assertThat(form.nameTaken).isFalse()
        assertThat(form.canSave).isTrue()
    }

    @Test
    fun `a delete takes the pin, tells the screens, and only then closes`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, emptyList())
        val repository = repository(editor)
        layout = HomeLayout().pinned(summer).pinned(group(home, "2"))
        val edits = mutableListOf<CollectionEdit>()
        backgroundScope.launch { repository.edits.collect { edits += it } }
        var deleted = false
        editor.wait = CompletableDeferred()
        val ask = DeleteCollectionState(repository, backgroundScope, summer, CollectionRights(true, true), onDeleted = { deleted = true }, onFailed = {})

        ask.delete()
        ask.delete()
        assertThat(ask.deleting).isTrue()
        assertThat(deleted).isFalse()
        editor.wait!!.complete(Unit)

        assertThat(editor.log).containsExactly("delete 1")
        assertThat(deleted).isTrue()
        assertThat(layout.pinned.map { it.id }).containsExactly("2")
        assertThat(edits).containsExactly(CollectionEdit.Deleted(summer))
    }

    @Test
    fun `a delete the server refused keeps the pin and says why`() = runTest(UnconfinedTestDispatcher()) {
        val editor = FakeEditor(home, emptyList())
        layout = HomeLayout().pinned(summer)
        var why: DexxiconError? = null
        editor.failure = IOException("refused")
        DeleteCollectionState(repository(editor), backgroundScope, summer, CollectionRights(true, true), onDeleted = {}, onFailed = { why = it }).delete()
        assertThat(why).isNotNull()
        assertThat(CollectionTexts.notDeleted(why!!, "Home library")).isEqualTo("Not deleted: couldn't reach Home library.")
        assertThat(layout.isPinned(summer)).isTrue()
    }

    @Test
    fun `the question says what stays, and who else loses it`() = runTest(UnconfinedTestDispatcher()) {
        val repository = repository(FakeEditor(home, emptyList()))
        fun ask(rights: CollectionRights, count: Int?) =
            DeleteCollectionState(repository, backgroundScope, summer, rights, count, onDeleted = {}, onFailed = {})

        val own = ask(CollectionRights(true, true), 6)
        assertThat(own.title).isEqualTo("Delete \u201cSummer reading\u201d?")
        assertThat(own.text).isEqualTo("The 6 books in it stay in your library. This can't be undone.")
        assertThat(ask(CollectionRights(true, true), 1).text).isEqualTo("The 1 book in it stays in your library. This can't be undone.")
        assertThat(ask(CollectionRights(true, true), null).text).isEqualTo("The books in it stay in your library. This can't be undone.")
        assertThat(ask(CollectionRights(true, true), 0).text).isEqualTo("This can't be undone.")
        assertThat(ask(CollectionRights(true, true, sharedWithEveryone = true), 31).text)
            .isEqualTo("Everyone on Home library will lose this collection. The 31 books in it stay on the server. This can't be undone.")
        assertThat(ask(CollectionRights(true, true, sharedWithEveryone = true, holds = CollectionHolds.SERIES), null).text)
            .isEqualTo("Everyone on Home library will lose this collection. The series in it stay on the server. This can't be undone.")
        assertThat(ask(CollectionRights(true, true, holds = CollectionHolds.ISSUES), 14).text)
            .isEqualTo("The 14 issues in it stay in your library. This can't be undone.")
        assertThat(CollectionTexts.deleted("Summer reading")).isEqualTo("\u201cSummer reading\u201d was deleted")
    }

    @Test
    fun `the menus offer what the account may do, and say why not`() {
        assertThat(CollectionMenu.of(summer, CollectionRights(canRename = true, canDelete = true)))
            .isEqualTo(CollectionMenu(rename = true, delete = true, note = null))
        // Audiobookshelf: updating and deleting are separate permissions.
        assertThat(CollectionMenu.of(summer, CollectionRights(canRename = true, canDelete = false)))
            .isEqualTo(CollectionMenu(rename = true, delete = false, note = null))
        assertThat(CollectionMenu.of(summer, CollectionRights(ownedByOther = true)).note)
            .isEqualTo("Shared with you. Only its owner can rename or delete it.")
        assertThat(CollectionMenu.of(summer, CollectionRights()).note)
            .isEqualTo("Your account on Home library can't rename or delete collections.")
        // A server that can't say, and a smart shelf: pinning only, with nothing to explain.
        assertThat(CollectionMenu.of(summer, null)).isEqualTo(CollectionMenu(rename = false, delete = false, note = null))
        val smart = summer.copy(kind = BookGroupKind.SMART)
        assertThat(CollectionMenu.of(smart, CollectionRights(true, true))).isEqualTo(CollectionMenu(rename = false, delete = false, note = null))
    }

    @Test
    fun `rights are asked once a server, and one that can't say is left out`() = runTest(UnconfinedTestDispatcher()) {
        val homeEditor = FakeEditor(home, emptyList()).apply {
            rights = mapOf("1" to CollectionRights(true, true), "2" to CollectionRights(ownedByOther = true))
        }
        val comicsEditor = FakeEditor(comics, emptyList()).apply { failure = IOException("refused") }
        val repository = repository(homeEditor, comicsEditor)

        val found = repository.rights(listOf(summer, group(home, "2"), group(comics, "9"), group(plain, "4")))

        assertThat(found.keys).containsExactly(summer.key, group(home, "2").key)
        assertThat(found.getValue(summer.key).canDelete).isTrue()
        assertThat(found.getValue(group(home, "2").key).ownedByOther).isTrue()
    }

    @Test
    fun `the Collections list shows a rename or a delete at once`() {
        val other = group(home, "2")
        val list = CollectionsUiState(collections = listOf(summer, other), loading = false)
        assertThat(list.after(CollectionEdit.Renamed(summer, "Summer reading 2027")).collections.map { it.name })
            .containsExactly("Summer reading 2027", "List 2").inOrder()
        assertThat(list.after(CollectionEdit.Deleted(summer.copy(name = "Old name"))).collections).containsExactly(other)
    }
}
