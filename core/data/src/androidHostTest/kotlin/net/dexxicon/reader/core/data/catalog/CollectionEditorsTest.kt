package net.dexxicon.reader.core.data.catalog

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.BookCollection
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.CollectionHolds
import net.dexxicon.reader.core.model.CreatedCollection
import net.dexxicon.reader.core.model.NewCollectionRule
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.AudiobookshelfBrowseApi
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBrowseApi
import net.dexxicon.reader.core.serverapi.browse.KavitaBrowseApi
import net.dexxicon.reader.core.serverapi.browse.KomgaBrowseApi
import net.dexxicon.reader.core.serverapi.browse.StorytellerApi
import org.junit.Test
import java.util.Collections

/**
 * issues #731, #732 — putting a book in a collection, taking it out and making a collection, on
 * each server that has them. The shapes are from the servers' own source.
 */
class CollectionEditorsTest {

    /** A request as sent: `POST /path?query body`. Some go out at the same time, hence the lock. */
    private val sent: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val writes get() = sent.filterNot { it.startsWith("GET") }

    /** Answers `METHOD /path` or `METHOD /path?query`, the longer one first; the last of a list repeats. */
    private fun client(vararg routes: Pair<String, Any>): HttpClient {
        val answers = routes.associate { (key, value) ->
            key to (if (value is List<*>) value else listOf(value)).toMutableList()
        }
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            val query = request.url.encodedQuery.let { if (it.isEmpty()) "" else "?$it" }
            val method = request.method.value
            val body = request.body.toByteArray().decodeToString()
            sent += "$method $path$query${if (body.isEmpty()) "" else " $body"}"
            val queue = answers["$method $path$query"] ?: answers["$method $path"]
            when (val answer = queue?.let { if (it.size > 1) it.removeAt(0) else it.first() }) {
                null -> respond("", HttpStatusCode.NotFound)
                is HttpStatusCode -> respond("", answer)
                else -> respond(answer.toString(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        return HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }) }
        }
    }

    private fun server(type: ServerType) = Server(id = "s", displayName = "Home library", baseUrl = "https://home.test", type = type)

    private fun group(id: String, name: String = "Summer reading") =
        BookGroup(serverId = "s", kind = BookGroupKind.COLLECTION, id = id, name = name, bookCount = null)

    /** `name: kind, in or out, may change`, which is what the sheet shows of each. */
    private fun List<BookCollection>.described() = map {
        "${it.group.name}: ${it.holds} ${if (it.hasBook) "in" else "out"}${if (it.editable) "" else " locked"}"
    }

    // --- BookOrbit ------------------------------------------------------------------------

    private val orbit = server(ServerType.BOOKORBIT)
    private val orbitList = """[
        {"id":1,"name":"Summer reading","bookCount":9,"isOwner":true},
        {"id":2,"name":"Book club","bookCount":4,"isOwner":false},
        {"id":3,"name":"Series I follow","mediaType":"series","bookCount":2,"isOwner":true},
        {"id":4,"name":"Classics","bookCount":0,"isOwner":true}]"""

    @Test
    fun `BookOrbit says which of your collections hold the book and locks other people's`() = runTest {
        val editor = BookOrbitCollections(
            BookOrbitBrowseApi(
                client(
                    "GET /api/v1/collections?bookIds=7" to """[{"id":1,"name":"Summer reading","memberCount":1},{"id":4,"name":"Classics","memberCount":0}]""",
                    "GET /api/v1/collections" to orbitList,
                ),
            ),
        )

        val found = editor.forBook(orbit, "7")

        assertThat(found.collections.described())
            .containsExactly("Summer reading: BOOKS in", "Book club: BOOKS out locked", "Classics: BOOKS out").inOrder()
        assertThat(found.collections.first().group.bookCount).isEqualTo(9)
        assertThat(found.canCreate).containsExactly(CollectionHolds.BOOKS)
    }

    @Test
    fun `BookOrbit adds, removes and creates`() = runTest {
        val editor = BookOrbitCollections(
            BookOrbitBrowseApi(
                client(
                    "POST /api/v1/collections/1/books" to "{}",
                    "DELETE /api/v1/collections/1/books" to "{}",
                    "POST /api/v1/collections" to listOf("""{"id":9,"name":"Winter reading"}""", HttpStatusCode.Conflict),
                ),
            ),
        )

        editor.setMember(orbit, group("1"), "7", inIt = true)
        editor.setMember(orbit, group("1"), "7", inIt = false)
        val made = editor.create(orbit, "Winter reading", CollectionHolds.BOOKS, "7")
        val again = editor.create(orbit, "Winter reading", CollectionHolds.BOOKS, null)

        assertThat(writes).containsExactly(
            """POST /api/v1/collections/1/books {"bookIds":[7]}""",
            """DELETE /api/v1/collections/1/books {"bookIds":[7]}""",
            """POST /api/v1/collections {"name":"Winter reading","icon":"FolderOpen"}""",
            """POST /api/v1/collections {"name":"Winter reading","icon":"FolderOpen"}""",
        ).inOrder()
        assertThat((made as CreatedCollection.Created).group.id).isEqualTo("9")
        assertThat(made.hasBook).isFalse()
        assertThat(again).isEqualTo(CreatedCollection.NameTaken)
    }

    // --- Grimmory -------------------------------------------------------------------------

    private val grimmory = server(ServerType.GRIMMORY)

    @Test
    fun `Grimmory locks a shelf somebody else shares`() = runTest {
        val editor = GrimmoryCollections(
            GrimmoryBrowseApi(
                client(
                    "GET /api/v1/shelves" to """[{"id":1,"name":"Favorites","userId":5,"bookCount":3},
                        {"id":2,"name":"Book club","userId":8,"publicShelf":true,"bookCount":4},
                        {"id":3,"name":"My shared shelf","userId":5,"publicShelf":true}]""",
                    "GET /api/v1/users/me" to """{"id":5,"username":"reader"}""",
                    "GET /api/v1/books/7" to """{"id":7,"shelves":[{"id":2,"name":"Book club"},{"id":3,"name":"My shared shelf"}]}""",
                ),
            ),
        )

        assertThat(editor.forBook(grimmory, "7").collections.described()).containsExactly(
            "Favorites: BOOKS out", "Book club: BOOKS in locked", "My shared shelf: BOOKS in",
        ).inOrder()
    }

    @Test
    fun `Grimmory is always told both what to add and what to take off`() = runTest {
        val editor = GrimmoryCollections(
            GrimmoryBrowseApi(
                client(
                    "POST /api/v1/books/shelves" to "[]",
                    "POST /api/v1/shelves" to listOf("""{"id":9,"name":"Winter reading"}""", HttpStatusCode.Conflict),
                ),
            ),
        )

        editor.setMember(grimmory, group("1"), "7", inIt = true)
        editor.setMember(grimmory, group("1"), "7", inIt = false)
        val made = editor.create(grimmory, "Winter reading", CollectionHolds.BOOKS, null)
        val again = editor.create(grimmory, "Winter reading", CollectionHolds.BOOKS, null)

        assertThat(writes).containsExactly(
            """POST /api/v1/books/shelves {"bookIds":[7],"shelvesToAssign":[1],"shelvesToUnassign":[]}""",
            """POST /api/v1/books/shelves {"bookIds":[7],"shelvesToAssign":[],"shelvesToUnassign":[1]}""",
            """POST /api/v1/shelves {"name":"Winter reading"}""",
            """POST /api/v1/shelves {"name":"Winter reading"}""",
        ).inOrder()
        assertThat((made as CreatedCollection.Created).group.id).isEqualTo("9")
        assertThat(again).isEqualTo(CreatedCollection.NameTaken)
    }

    // --- Kavita ---------------------------------------------------------------------------

    private val kavita = server(ServerType.KAVITA)
    private val account = "GET /api/Account/refresh-account"
    private val reader = """{"username":"reader","roles":["Pleb","Login"]}"""
    private val seriesOfChapter = "GET /api/Search/series-for-chapter" to """{"id":40,"name":"Night Signals"}"""
    private val kavitaCollections =
        """[{"id":1,"title":"Space","itemCount":3,"owner":"reader"},{"id":2,"title":"Staff picks","itemCount":8,"owner":"boss","promoted":true}]"""

    private fun kavitaLists(vararg roles: String) = arrayOf(
        account to """{"username":"reader","roles":[${roles.joinToString(",") { "\"$it\"" }}]}""",
        seriesOfChapter,
        "POST /api/ReadingList/lists" to """[{"id":5,"title":"Crossover","itemCount":12,"ownerUserName":"Reader"},
            {"id":6,"title":"Event","itemCount":30,"ownerUserName":"boss","promoted":true}]""",
        "GET /api/ReadingList/lists-for-series" to """[{"id":5,"title":"Crossover"},{"id":6,"title":"Event"}]""",
        "GET /api/ReadingList/items?readingListId=5" to """[{"id":71,"chapterId":700,"seriesId":40,"order":0},{"id":72,"chapterId":701,"seriesId":40,"order":1}]""",
        "GET /api/ReadingList/items?readingListId=6" to """[{"id":73,"chapterId":999,"seriesId":40,"order":0}]""",
        "GET /api/Collection" to kavitaCollections,
        "GET /api/Collection/all-series" to """[{"id":1,"title":"Space"}]""",
        "GET /api/Series/volumes" to """[{"id":1,"chapters":[{"id":700},{"id":701}]},{"id":2,"chapters":[{"id":702}]}]""",
    )

    @Test
    fun `Kavita offers reading lists for the issue and collections for its series`() = runTest {
        val found = KavitaCollections(KavitaBrowseApi(client(*kavitaLists("Pleb")))).forBook(kavita, "700")

        assertThat(found.collections.described()).containsExactly(
            "Crossover: ISSUES in", "Event: ISSUES out locked", "Space: SERIES in", "Staff picks: SERIES out locked",
        ).inOrder()
        assertThat(found.seriesSize).isEqualTo(3)
        assertThat(found.canCreate).containsExactly(CollectionHolds.ISSUES, CollectionHolds.SERIES).inOrder()
    }

    @Test
    fun `a Kavita administrator changes other people's reading lists but not their collections`() = runTest {
        val found = KavitaCollections(KavitaBrowseApi(client(*kavitaLists("Admin")))).forBook(kavita, "700")

        assertThat(found.collections.filter { it.editable }.map { it.group.name }).containsExactly("Crossover", "Event", "Space")
    }

    @Test
    fun `a read-only Kavita account changes nothing`() = runTest {
        val editor = KavitaCollections(KavitaBrowseApi(client(*kavitaLists("Read Only"))))

        assertThat(editor.forBook(kavita, "700").canChange).isFalse()
        assertThat(editor.newCollectionRule(kavita)).isEqualTo(NewCollectionRule.NOT_ALLOWED)
    }

    @Test
    fun `the card of a whole Kavita series only goes into collections`() = runTest {
        val found = KavitaCollections(KavitaBrowseApi(client(*kavitaLists("Pleb")))).forBook(kavita, "s:40")

        assertThat(found.collections.map { it.holds }.toSet()).containsExactly(CollectionHolds.SERIES)
        assertThat(found.canCreate).containsExactly(CollectionHolds.SERIES)
        assertThat(sent.none { "/api/ReadingList" in it || "series-for-chapter" in it }).isTrue()
    }

    @Test
    fun `Kavita takes an issue out of a reading list by its place in it`() = runTest {
        val editor = KavitaCollections(
            KavitaBrowseApi(
                client(
                    *kavitaLists("Pleb"),
                    "POST /api/ReadingList/update-by-chapter" to "\"Updated\"",
                    "POST /api/ReadingList/delete-item" to "\"Deleted\"",
                ),
            ),
        )

        editor.setMember(kavita, group("r:5"), "700", inIt = true)
        editor.setMember(kavita, group("r:5"), "701", inIt = false)

        assertThat(writes).containsExactly(
            """POST /api/ReadingList/update-by-chapter {"chapterId":700,"seriesId":40,"readingListId":5}""",
            """POST /api/ReadingList/delete-item {"readingListId":5,"readingListItemId":72,"fromPosition":0,"toPosition":0}""",
        ).inOrder()
    }

    @Test
    fun `a Kavita collection takes the whole series`() = runTest {
        val editor = KavitaCollections(
            KavitaBrowseApi(
                client(*kavitaLists("Pleb"), "POST /api/Collection/update-for-series" to "", "POST /api/Collection/update-series" to ""),
            ),
        )

        editor.setMember(kavita, group("c:1", "Space"), "700", inIt = true)
        editor.setMember(kavita, group("c:1", "Space"), "700", inIt = false)

        assertThat(writes).containsExactly(
            """POST /api/Collection/update-for-series {"collectionTagId":1,"collectionTagTitle":"Space","seriesIds":[40]}""",
            """POST /api/Collection/update-series {"tag":{"id":1,"title":"Space"},"seriesIdsToRemove":[40]}""",
        ).inOrder()
    }

    @Test
    fun `undoing the last removal makes the Kavita collection again`() = runTest {
        // Kavita deletes a collection once its last series is taken out.
        val editor = KavitaCollections(
            KavitaBrowseApi(client(*kavitaLists("Pleb"), "POST /api/Collection/update-for-series" to listOf(HttpStatusCode.BadRequest, ""))),
        )

        editor.setMember(kavita, group("c:99", "Gone"), "700", inIt = true)

        assertThat(writes.last()).isEqualTo("""POST /api/Collection/update-for-series {"collectionTagId":0,"collectionTagTitle":"Gone","seriesIds":[40]}""")
    }

    @Test
    fun `a new Kavita collection is found again by its name`() = runTest {
        val editor = KavitaCollections(
            KavitaBrowseApi(
                client(
                    account to reader,
                    seriesOfChapter,
                    "GET /api/Collection" to listOf(kavitaCollections, """[{"id":1,"title":"Space","owner":"reader"},{"id":3,"title":"Winter reading","owner":"reader","itemCount":1}]"""),
                    "POST /api/Collection/update-for-series" to "",
                ),
            ),
        )

        val taken = KavitaCollections(KavitaBrowseApi(client(account to reader, "GET /api/Collection" to kavitaCollections)))
            .create(kavita, "space", CollectionHolds.SERIES, "700")
        val made = editor.create(kavita, "Winter reading", CollectionHolds.SERIES, "700")

        assertThat(taken).isEqualTo(CreatedCollection.NameTaken)
        assertThat((made as CreatedCollection.Created).group.id).isEqualTo("c:3")
        assertThat(made.hasBook).isTrue()
    }

    @Test
    fun `a new Kavita reading list starts empty, and a refused name is told apart from other refusals`() = runTest {
        fun editor(answer: Any) = KavitaCollections(KavitaBrowseApi(client(*kavitaLists("Pleb"), "POST /api/ReadingList/create" to answer)))

        val made = editor("""{"id":8,"title":"Winter reading"}""").create(kavita, "Winter reading", CollectionHolds.ISSUES, "700")
        val taken = editor(HttpStatusCode.BadRequest).create(kavita, "crossover", CollectionHolds.ISSUES, "700")
        val refused = collectionCall(kavita) {
            editor(HttpStatusCode.BadRequest).create(kavita, "Something else", CollectionHolds.ISSUES, "700")
        }

        assertThat((made as CreatedCollection.Created).group.id).isEqualTo("r:8")
        assertThat(made.hasBook).isFalse()
        assertThat(taken).isEqualTo(CreatedCollection.NameTaken)
        assertThat(refused).isInstanceOf(Outcome.Failure::class.java)
    }

    // --- Komga ----------------------------------------------------------------------------

    private val komga = server(ServerType.KOMGA)
    private fun komgaRoutes(role: String = "ADMIN") = arrayOf<Pair<String, Any>>(
        "GET /api/v2/users/me" to """{"id":"u","email":"a","roles":["USER","$role"]}""",
        "GET /api/v1/books/b1" to """{"id":"b1","seriesId":"s1","name":"Night Signals 1"}""",
        "GET /api/v1/series/s1" to """{"id":"s1","name":"Night Signals","booksCount":24}""",
        "GET /api/v1/readlists" to """{"content":[{"id":"r1","name":"Crossover","bookIds":["b1","b2"]},
            {"id":"r2","name":"Partly hidden","bookIds":["b3"],"filtered":true}]}""",
        "GET /api/v1/collections" to """{"content":[{"id":"c1","name":"Space","seriesIds":["s2"]}]}""",
        "GET /api/v1/readlists/r1" to """{"id":"r1","name":"Crossover","bookIds":["b1","b2"]}""",
        "GET /api/v1/readlists/r9" to """{"id":"r9","name":"Only one","bookIds":["b1"]}""",
        "GET /api/v1/collections/c1" to """{"id":"c1","name":"Space","seriesIds":["s2"]}""",
        "PATCH /api/v1/readlists/r1" to HttpStatusCode.NoContent,
        "PATCH /api/v1/collections/c1" to HttpStatusCode.NoContent,
    )

    @Test
    fun `Komga locks a list with books hidden from the account`() = runTest {
        val found = KomgaCollections(KomgaBrowseApi(client(*komgaRoutes()))).forBook(komga, "b1")

        assertThat(found.collections.described())
            .containsExactly("Crossover: ISSUES in", "Partly hidden: ISSUES out locked", "Space: SERIES out").inOrder()
        assertThat(found.seriesSize).isEqualTo(24)
    }

    @Test
    fun `only a Komga administrator changes anything, and a new list needs a book`() = runTest {
        val user = KomgaCollections(KomgaBrowseApi(client(*komgaRoutes(role = "PAGE_STREAMING"))))
        assertThat(user.forBook(komga, "b1").canChange).isFalse()
        assertThat(user.newCollectionRule(komga)).isEqualTo(NewCollectionRule.NOT_ALLOWED)
        assertThat(KomgaCollections(KomgaBrowseApi(client(*komgaRoutes()))).newCollectionRule(komga)).isEqualTo(NewCollectionRule.NEEDS_BOOK)
    }

    @Test
    fun `Komga is sent the whole list, keeping what was in it`() = runTest {
        val editor = KomgaCollections(KomgaBrowseApi(client(*komgaRoutes())))

        editor.setMember(komga, group("r:r1"), "b5", inIt = true)
        editor.setMember(komga, group("r:r1"), "b1", inIt = false)
        editor.setMember(komga, group("c:c1"), "b1", inIt = true)
        editor.setMember(komga, group("r:r1"), "b1", inIt = true) // Already there: nothing to send.

        assertThat(writes).containsExactly(
            """PATCH /api/v1/readlists/r1 {"bookIds":["b1","b2","b5"]}""",
            """PATCH /api/v1/readlists/r1 {"bookIds":["b2"]}""",
            """PATCH /api/v1/collections/c1 {"seriesIds":["s2","s1"]}""",
        ).inOrder()
    }

    @Test
    fun `the last book can't be taken out of a Komga list, and it says why`() = runTest {
        val editor = KomgaCollections(KomgaBrowseApi(client(*komgaRoutes())))

        val result = collectionCall(komga) { editor.setMember(komga, group("r:r9"), "b1", inIt = false) }

        assertThat((result as Outcome.Failure).error.message)
            .isEqualTo("Home library doesn't keep empty lists, and this is the only one in it.")
        assertThat(writes).isEmpty()
    }

    @Test
    fun `a new Komga list has its first book, and a taken name is recognised`() = runTest {
        val api = KomgaBrowseApi(
            client(
                *komgaRoutes(),
                "POST /api/v1/readlists" to listOf("""{"id":"r3","name":"Winter reading","bookIds":["b1"]}""", HttpStatusCode.BadRequest),
                "POST /api/v1/collections" to """{"id":"c3","name":"Winter reading","seriesIds":["s1"]}""",
            ),
        )
        val editor = KomgaCollections(api)

        val list = editor.create(komga, "Winter reading", CollectionHolds.ISSUES, "b1") as CreatedCollection.Created
        val taken = editor.create(komga, "crossover", CollectionHolds.ISSUES, "b1")
        val collection = editor.create(komga, "Winter reading", CollectionHolds.SERIES, "b1") as CreatedCollection.Created

        assertThat(list.group.id).isEqualTo("r:r3")
        assertThat(list.hasBook).isTrue()
        assertThat(taken).isEqualTo(CreatedCollection.NameTaken)
        assertThat(collection.group.id).isEqualTo("c:c3")
        assertThat(writes).containsAtLeast(
            """POST /api/v1/readlists {"name":"Winter reading","ordered":true,"bookIds":["b1"]}""",
            """POST /api/v1/collections {"name":"Winter reading","ordered":false,"seriesIds":["s1"]}""",
        )
    }

    // --- Audiobookshelf -------------------------------------------------------------------

    private val abs = server(ServerType.AUDIOBOOKSHELF)
    private fun absRoutes(update: Boolean = true) = arrayOf<Pair<String, Any>>(
        "GET /api/me" to """{"username":"reader","permissions":{"download":true,"update":$update}}""",
        "GET /api/items/li1" to """{"id":"li1","libraryId":"lib1","media":{}}""",
        "GET /api/libraries/lib1/collections" to """{"results":[
            {"id":"c1","libraryId":"lib1","name":"Road trip","books":[{"id":"li1","libraryId":"lib1","media":{}}]},
            {"id":"c2","libraryId":"lib1","name":"Classics","books":[{"id":"li9","libraryId":"lib1","media":{}}]}]}""",
        "POST /api/collections/c2/book" to "{}",
        "DELETE /api/collections/c1/book/li1" to "{}",
        "POST /api/collections" to """{"id":"c3","libraryId":"lib1","name":"Winter reading","books":[]}""",
    )

    @Test
    fun `Audiobookshelf offers the collections of the book's library, if the account may change them`() = runTest {
        val editor = AudiobookshelfCollections(AudiobookshelfBrowseApi(client(*absRoutes())))
        assertThat(editor.forBook(abs, "li1").collections.described()).containsExactly("Road trip: BOOKS in", "Classics: BOOKS out").inOrder()
        assertThat(editor.newCollectionRule(abs)).isEqualTo(NewCollectionRule.NEEDS_BOOK)

        val looker = AudiobookshelfCollections(AudiobookshelfBrowseApi(client(*absRoutes(update = false))))
        assertThat(looker.forBook(abs, "li1").canChange).isFalse()
        assertThat(looker.newCollectionRule(abs)).isEqualTo(NewCollectionRule.NOT_ALLOWED)
    }

    @Test
    fun `Audiobookshelf adds, removes and creates with the first book in it`() = runTest {
        val editor = AudiobookshelfCollections(AudiobookshelfBrowseApi(client(*absRoutes())))

        editor.setMember(abs, group("lib1:c2"), "li1", inIt = true)
        editor.setMember(abs, group("lib1:c1"), "li1", inIt = false)
        val made = editor.create(abs, "Winter reading", CollectionHolds.BOOKS, "li1") as CreatedCollection.Created
        val taken = editor.create(abs, "road trip", CollectionHolds.BOOKS, "li1")

        assertThat(writes).containsExactly(
            """POST /api/collections/c2/book {"id":"li1"}""",
            "DELETE /api/collections/c1/book/li1",
            """POST /api/collections {"name":"Winter reading","libraryId":"lib1","books":["li1"]}""",
        ).inOrder()
        assertThat(made.group.id).isEqualTo("lib1:c3")
        assertThat(made.hasBook).isTrue()
        assertThat(taken).isEqualTo(CreatedCollection.NameTaken)
    }

    // --- Storyteller ----------------------------------------------------------------------

    private val storyteller = server(ServerType.STORYTELLER)
    private fun storytellerRoutes(update: String, create: String) = arrayOf<Pair<String, Any>>(
        "GET /api/v2/user" to """{"id":"u","permissions":{"bookUpdate":$update,"collectionCreate":$create}}""",
        "GET /api/v2/collections" to """[{"uuid":"c1","name":"Summer reading"},{"uuid":"c2","name":"Classics"}]""",
        "GET /api/v2/books" to """[{"uuid":"b1","title":"One","collections":[{"uuid":"c1","name":"Summer reading"}]},
            {"uuid":"b2","title":"Two","collections":[{"uuid":"c1","name":"Summer reading"}]}]""",
        "POST /api/v2/collections/books" to HttpStatusCode.NoContent,
        "DELETE /api/v2/collections/books" to HttpStatusCode.NoContent,
        "POST /api/v2/collections" to listOf("""{"uuid":"c3","name":"Winter reading"}""", HttpStatusCode.Conflict),
    )

    @Test
    fun `Storyteller goes by the account's permissions, whether true or 1`() = runTest {
        suspend fun found(update: String, create: String) =
            StorytellerCollections(StorytellerApi(client(*storytellerRoutes(update, create)))) {}.forBook(storyteller, "b1")

        val full = found("1", "true")
        assertThat(full.collections.described()).containsExactly("Summer reading: BOOKS in", "Classics: BOOKS out").inOrder()
        assertThat(full.collections.map { it.group.bookCount }).containsExactly(2, 0).inOrder()
        assertThat(full.canCreate).containsExactly(CollectionHolds.BOOKS)
        assertThat(found("true", "0").canCreate).isEmpty()
        assertThat(found("false", "1").canChange).isFalse()
    }

    @Test
    fun `Storyteller adds, removes and creates, and the kept book list is dropped`() = runTest {
        var dropped = 0
        val editor = StorytellerCollections(StorytellerApi(client(*storytellerRoutes("true", "true")))) { dropped++ }

        editor.setMember(storyteller, group("c2"), "b1", inIt = true)
        editor.setMember(storyteller, group("c1"), "b1", inIt = false)
        val made = editor.create(storyteller, "Winter reading", CollectionHolds.BOOKS, null) as CreatedCollection.Created
        val taken = editor.create(storyteller, "Winter reading", CollectionHolds.BOOKS, null)

        assertThat(writes).containsExactly(
            """POST /api/v2/collections/books {"collections":["c2"],"books":["b1"]}""",
            """DELETE /api/v2/collections/books {"collections":["c1"],"books":["b1"]}""",
            """POST /api/v2/collections {"name":"Winter reading","description":"","public":false}""",
            """POST /api/v2/collections {"name":"Winter reading","description":"","public":false}""",
        ).inOrder()
        assertThat(dropped).isEqualTo(2)
        assertThat(made.group.id).isEqualTo("c3")
        assertThat(taken).isEqualTo(CreatedCollection.NameTaken)
    }

    // --- Taking books out from inside a collection ----------------------------------------

    @Test
    fun `only a collection the account may change offers to take books out`() = runTest {
        val orbitEditor = BookOrbitCollections(BookOrbitBrowseApi(client("GET /api/v1/collections" to orbitList)))
        assertThat(orbitEditor.changeable(orbit, group("1"))).isEqualTo(CollectionHolds.BOOKS)
        assertThat(orbitEditor.changeable(orbit, group("2"))).isNull()

        val kavitaEditor = KavitaCollections(KavitaBrowseApi(client(*kavitaLists("Pleb"))))
        assertThat(kavitaEditor.changeable(kavita, group("r:5"))).isEqualTo(CollectionHolds.ISSUES)
        assertThat(kavitaEditor.changeable(kavita, group("r:6"))).isNull()
        assertThat(kavitaEditor.changeable(kavita, group("c:1"))).isEqualTo(CollectionHolds.SERIES)
        assertThat(kavitaEditor.changeable(kavita, group("c:2"))).isNull()

        val komgaEditor = KomgaCollections(KomgaBrowseApi(client(*komgaRoutes())))
        assertThat(komgaEditor.changeable(komga, group("r:r1"))).isEqualTo(CollectionHolds.ISSUES)
        assertThat(komgaEditor.changeable(komga, group("r:r2"))).isNull()
        assertThat(KomgaCollections(KomgaBrowseApi(client(*komgaRoutes("USER")))).changeable(komga, group("c:c1"))).isNull()

        assertThat(AudiobookshelfCollections(AudiobookshelfBrowseApi(client(*absRoutes(update = false)))).changeable(abs, group("lib1:c1"))).isNull()
        assertThat(StorytellerCollections(StorytellerApi(client(*storytellerRoutes("1", "0")))) {}.changeable(storyteller, group("c1")))
            .isEqualTo(CollectionHolds.BOOKS)
    }

    // --- What went wrong ------------------------------------------------------------------

    @Test
    fun `a refusal names the server`() = runTest {
        val editor = BookOrbitCollections(BookOrbitBrowseApi(client("POST /api/v1/collections/1/books" to HttpStatusCode.Forbidden)))

        val refused = collectionCall(orbit) { editor.setMember(orbit, group("1"), "7", inIt = true) }
        val gone = collectionCall(orbit) { editor.setMember(orbit, group("2"), "7", inIt = true) }

        assertThat((refused as Outcome.Failure).error).isEqualTo(DexxiconError.Unauthorized("Home library didn't allow it"))
        assertThat((gone as Outcome.Failure).error).isInstanceOf(DexxiconError.NotFound::class.java)
    }
}
