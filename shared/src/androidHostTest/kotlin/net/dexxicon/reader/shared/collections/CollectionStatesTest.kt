package net.dexxicon.reader.shared.collections

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.data.CollectionsRepository
import net.dexxicon.reader.core.data.catalog.CollectionEditor
import net.dexxicon.reader.core.model.BookCollection
import net.dexxicon.reader.core.model.BookCollections
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.CollectionHolds
import net.dexxicon.reader.core.model.CreatedCollection
import net.dexxicon.reader.core.model.NewCollectionRule
import net.dexxicon.reader.core.model.Server
import org.junit.Test

/** issues #731, #732 — the "Add to collection" list and the "New collection" form, without their screens. */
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
    }

    private fun repository(vararg editors: FakeEditor) = CollectionsRepository(
        servers = flowOf(editors.map { it.server } + plain),
        editorOf = { server -> editors.firstOrNull { it.server.id == server.id } },
        io = Dispatchers.Unconfined,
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
}
