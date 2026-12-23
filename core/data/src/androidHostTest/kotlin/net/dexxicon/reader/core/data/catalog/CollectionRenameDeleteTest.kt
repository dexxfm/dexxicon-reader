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
import java.util.Collections
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.BookGroupKind
import net.dexxicon.reader.core.model.CollectionHolds
import net.dexxicon.reader.core.model.CollectionRights
import net.dexxicon.reader.core.model.RenamedCollection
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.AudiobookshelfBrowseApi
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBrowseApi
import net.dexxicon.reader.core.serverapi.browse.KavitaBrowseApi
import net.dexxicon.reader.core.serverapi.browse.KomgaBrowseApi
import net.dexxicon.reader.core.serverapi.browse.StorytellerApi
import org.junit.Test

/**
 * issue #743 — renaming and deleting a collection on each server that has them, and who may.
 * The requests are the servers' own, from their source: BookOrbit's CollectionController,
 * Grimmory's ShelfController, Kavita's CollectionController and ReadingListController, Komga's
 * SeriesCollectionController and ReadListController, Audiobookshelf's CollectionController, and
 * Storyteller's `api/v2/collections/[uuid]` route.
 */
class CollectionRenameDeleteTest {

    /** A request as sent: `PATCH /path?query body`. */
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
        BookGroup(serverId = "s", kind = BookGroupKind.COLLECTION, id = id, name = name, bookCount = 6, serverName = "Home library")

    private fun RenamedCollection.name() = (this as RenamedCollection.Renamed).group.name

    // --- BookOrbit ------------------------------------------------------------------------

    private val orbit = server(ServerType.BOOKORBIT)
    private val orbitList = "GET /api/v1/collections" to """[
        {"id":1,"name":"Summer reading","bookCount":6,"isOwner":true},
        {"id":2,"name":"Staff picks","bookCount":31,"isOwner":false,"isPublic":true},
        {"id":3,"name":"Book club 2027","bookCount":9,"isOwner":true,"isPublic":true}]"""

    @Test
    fun `BookOrbit renames and deletes your own, by PATCH and DELETE`() = runTest {
        val editor = BookOrbitCollections(
            BookOrbitBrowseApi(
                client(orbitList, "PATCH /api/v1/collections/1" to """{"id":1,"name":"Summer reading 2027"}""", "DELETE /api/v1/collections/1" to ""),
            ),
        )

        assertThat(editor.rename(orbit, group("1"), "Summer reading 2027").name()).isEqualTo("Summer reading 2027")
        editor.delete(orbit, group("1"))

        assertThat(writes).containsExactly(
            """PATCH /api/v1/collections/1 {"name":"Summer reading 2027"}""",
            "DELETE /api/v1/collections/1",
        ).inOrder()
    }

    @Test
    fun `BookOrbit - a name you already use is taken before asking, and a 409 too`() = runTest {
        val editor = BookOrbitCollections(BookOrbitBrowseApi(client(orbitList, "PATCH /api/v1/collections/1" to HttpStatusCode.Conflict)))

        // Your own other one: not sent at all.
        assertThat(editor.rename(orbit, group("1"), " book CLUB 2027 ")).isEqualTo(RenamedCollection.NameTaken)
        assertThat(writes).isEmpty()
        // Somebody else's shared one may have the name; the server has the last word.
        assertThat(editor.rename(orbit, group("1"), "Staff picks")).isEqualTo(RenamedCollection.NameTaken)
        assertThat(writes).containsExactly("""PATCH /api/v1/collections/1 {"name":"Staff picks"}""")
        // Its own name in other capitals is a rename, not a clash.
        assertThat(editor.rename(orbit, group("1"), "summer reading")).isEqualTo(RenamedCollection.NameTaken)
        assertThat(writes).hasSize(2)
    }

    @Test
    fun `BookOrbit - other people's are locked, and a public one is everybody's`() = runTest {
        val editor = BookOrbitCollections(BookOrbitBrowseApi(client(orbitList)))

        val rights = editor.rights(orbit, listOf(group("1"), group("2"), group("3"), group("9")))

        assertThat(rights).containsExactly(
            "1", CollectionRights(canRename = true, canDelete = true),
            "2", CollectionRights(canRename = false, canDelete = false, sharedWithEveryone = true, ownedByOther = true),
            "3", CollectionRights(canRename = true, canDelete = true, sharedWithEveryone = true),
        )
    }

    // --- Grimmory -------------------------------------------------------------------------

    private val grimmory = server(ServerType.GRIMMORY)
    private val shelves = "GET /api/v1/shelves" to """[
        {"id":1,"name":"Summer reading","userId":5,"icon":"pi pi-sun","iconType":"PRIME_NG","bookCount":6},
        {"id":2,"name":"Staff picks","userId":1,"publicShelf":true,"bookCount":31},
        {"id":3,"name":"Favorites","userId":5,"publicShelf":true}]"""
    private val grimmoryMe = "GET /api/v1/users/me" to """{"id":5}"""

    @Test
    fun `Grimmory sends the icon and public flag back with the new name`() = runTest {
        val editor = GrimmoryCollections(
            GrimmoryBrowseApi(
                client(
                    shelves, grimmoryMe,
                    "PUT /api/v1/shelves/1" to """{"id":1,"name":"Summer reading 2027","userId":5}""",
                    "PUT /api/v1/shelves/3" to """{"id":3,"name":"Family favorites","userId":5}""",
                    "DELETE /api/v1/shelves/1" to "",
                ),
            ),
        )

        editor.rename(grimmory, group("1"), "Summer reading 2027")
        editor.rename(grimmory, group("3"), "Family favorites")
        editor.delete(grimmory, group("1"))

        assertThat(writes).containsExactly(
            """PUT /api/v1/shelves/1 {"name":"Summer reading 2027","icon":"pi pi-sun","iconType":"PRIME_NG","publicShelf":false}""",
            """PUT /api/v1/shelves/3 {"name":"Family favorites","publicShelf":true}""",
            "DELETE /api/v1/shelves/1",
        ).inOrder()
    }

    @Test
    fun `Grimmory - the server doesn't check a renamed shelf's name, so the app does`() = runTest {
        val editor = GrimmoryCollections(GrimmoryBrowseApi(client(shelves, grimmoryMe, "PUT /api/v1/shelves/1" to HttpStatusCode.Conflict)))

        assertThat(editor.rename(grimmory, group("1"), "favorites")).isEqualTo(RenamedCollection.NameTaken)
        assertThat(writes).isEmpty()
        assertThat(editor.rename(grimmory, group("1"), "Staff picks")).isEqualTo(RenamedCollection.NameTaken)
        assertThat(writes).hasSize(1)
    }

    @Test
    fun `Grimmory - only the owner changes a shelf, and a gone one says so`() = runTest {
        val editor = GrimmoryCollections(GrimmoryBrowseApi(client(shelves, grimmoryMe)))

        val rights = editor.rights(grimmory, listOf(group("1"), group("2")))
        assertThat(rights["1"]).isEqualTo(CollectionRights(true, true))
        assertThat(rights["2"]).isEqualTo(CollectionRights(false, false, sharedWithEveryone = true, ownedByOther = true))

        val gone = collectionCall(grimmory) { editor.rename(grimmory, group("9"), "New") }
        assertThat((gone as Outcome.Failure).error).isInstanceOf(DexxiconError.NotFound::class.java)
    }

    // --- Kavita ---------------------------------------------------------------------------

    private val kavita = server(ServerType.KAVITA)
    private fun kavitaRoutes(vararg roles: String) = arrayOf(
        "GET /api/Account/refresh-account" to """{"username":"reader","roles":[${roles.joinToString(",") { "\"$it\"" }}]}""",
        "POST /api/ReadingList/lists" to """[{"id":5,"title":"Crossover","itemCount":12,"ownerUserName":"Reader"},
            {"id":6,"title":"Event","itemCount":3,"ownerUserName":"admin","promoted":true}]""",
        "GET /api/Collection" to """[{"id":1,"title":"Space","itemCount":4,"owner":"reader"},
            {"id":2,"title":"Staff picks","itemCount":31,"owner":"admin","promoted":true},
            {"id":3,"title":"Plan to read","itemCount":8,"owner":"reader","source":2}]""",
    )

    @Test
    fun `Kavita sends a reading list back whole, with the new title`() = runTest {
        val editor = KavitaCollections(
            KavitaBrowseApi(
                client(
                    *kavitaRoutes("Pleb"),
                    "GET /api/ReadingList" to """{"id":5,"title":"Crossover","summary":"Big one","promoted":false,"coverImageLocked":true,
                        "startingMonth":3,"startingYear":2019,"endingMonth":0,"endingYear":2020,"ownerUserName":"reader",
                        "tags":[{"id":1,"title":"Marvel","normalizedTitle":"marvel"}]}""",
                    "POST /api/ReadingList/update" to """{"id":5,"title":"Crossover 2019"}""",
                    "DELETE /api/ReadingList" to "\"Deleted\"",
                ),
            ),
        )

        editor.rename(kavita, group("r:5"), "Crossover 2019")
        editor.delete(kavita, group("r:5"))

        assertThat(writes).containsExactly(
            "POST /api/ReadingList/lists?PageNumber=1&PageSize=1000&includePromoted=true {}",
            """POST /api/ReadingList/update {"readingListId":5,"title":"Crossover 2019","summary":"Big one","promoted":false,""" +
                """"coverImageLocked":true,"startingMonth":3,"startingYear":2019,"endingMonth":0,"endingYear":2020,"tags":["Marvel"]}""",
            "DELETE /api/ReadingList?readingListId=5",
        ).inOrder()
    }

    @Test
    fun `Kavita sends a collection back whole, with the new title, and deletes it by its tag id`() = runTest {
        val editor = KavitaCollections(
            KavitaBrowseApi(
                client(
                    *kavitaRoutes("Pleb"),
                    "GET /api/Collection/single" to """{"id":1,"title":"Space","summary":"Far out","promoted":false,"coverImageLocked":false,"owner":"reader"}""",
                    "POST /api/Collection/update" to """{"id":1,"title":"Deep space"}""",
                    "DELETE /api/Collection" to "\"Deleted\"",
                ),
            ),
        )

        editor.rename(kavita, group("c:1"), "Deep space")
        editor.delete(kavita, group("c:1"))

        assertThat(writes).containsExactly(
            """POST /api/Collection/update {"id":1,"title":"Deep space","summary":"Far out","promoted":false,"coverImageLocked":false,"owner":"reader"}""",
            "DELETE /api/Collection?tagId=1",
        ).inOrder()
    }

    @Test
    fun `Kavita - a taken name is caught before asking, or told apart from other 400s`() = runTest {
        fun editor(answer: Any) = KavitaCollections(
            KavitaBrowseApi(
                client(
                    *kavitaRoutes("Pleb"),
                    "GET /api/ReadingList" to """{"id":5,"title":"Crossover"}""",
                    "POST /api/ReadingList/update" to answer,
                ),
            ),
        )
        assertThat(editor("{}").rename(kavita, group("r:5"), "EVENT")).isEqualTo(RenamedCollection.NameTaken)
        assertThat(writes.filter { "update" in it }).isEmpty()
        val refused = collectionCall(kavita) { editor(HttpStatusCode.BadRequest).rename(kavita, group("r:5"), "Something else") }
        assertThat(refused).isInstanceOf(Outcome.Failure::class.java)
    }

    @Test
    fun `Kavita - an administrator renames anybody's reading list but deletes only its own`() = runTest {
        val admin = KavitaCollections(KavitaBrowseApi(client(*kavitaRoutes("Admin"))))
        val rights = admin.rights(kavita, listOf(group("r:5"), group("r:6"), group("c:1"), group("c:2"), group("c:3")))

        assertThat(rights["r:5"]).isEqualTo(CollectionRights(true, true, holds = CollectionHolds.ISSUES))
        assertThat(rights["r:6"]).isEqualTo(
            CollectionRights(canRename = true, canDelete = false, sharedWithEveryone = true, ownedByOther = true, holds = CollectionHolds.ISSUES),
        )
        assertThat(rights["c:1"]).isEqualTo(CollectionRights(true, true, holds = CollectionHolds.SERIES))
        assertThat(rights["c:2"]).isEqualTo(
            CollectionRights(false, false, sharedWithEveryone = true, ownedByOther = true, holds = CollectionHolds.SERIES),
        )
        // A MAL stack keeps MAL's name, but can still go.
        assertThat(rights["c:3"]).isEqualTo(CollectionRights(canRename = false, canDelete = true, holds = CollectionHolds.SERIES))

        val readOnly = KavitaCollections(KavitaBrowseApi(client(*kavitaRoutes("Read Only")))).rights(kavita, listOf(group("r:5"), group("c:1")))
        assertThat(readOnly.values.none { it.canChange }).isTrue()
        assertThat(readOnly.values.none { it.ownedByOther }).isTrue()
    }

    // --- Komga ----------------------------------------------------------------------------

    private val komga = server(ServerType.KOMGA)
    private fun komgaRoutes(role: String) = arrayOf(
        "GET /api/v2/users/me" to """{"id":"u","email":"a","roles":["USER","$role"]}""",
        "GET /api/v1/readlists" to """{"content":[{"id":"r1","name":"Crossover","bookIds":["b1"]},{"id":"r2","name":"Event","bookIds":["b2"]}]}""",
        "GET /api/v1/collections" to """{"content":[{"id":"c1","name":"Space","seriesIds":["s2"]}]}""",
        "PATCH /api/v1/readlists/r1" to "",
        "PATCH /api/v1/collections/c1" to "",
        "DELETE /api/v1/readlists/r1" to "",
        "DELETE /api/v1/collections/c1" to "",
    )

    @Test
    fun `Komga is sent only the new name, so what's in it stays`() = runTest {
        val editor = KomgaCollections(KomgaBrowseApi(client(*komgaRoutes("ADMIN"))))

        editor.rename(komga, group("r:r1"), "Crossover 2019")
        editor.rename(komga, group("c:c1"), "Deep space")
        editor.delete(komga, group("r:r1"))
        editor.delete(komga, group("c:c1"))
        // A read list may share a name with a collection, but not with another read list.
        assertThat(editor.rename(komga, group("r:r1"), "event")).isEqualTo(RenamedCollection.NameTaken)
        assertThat(editor.rename(komga, group("r:r1"), "Space").name()).isEqualTo("Space")

        assertThat(writes).containsExactly(
            """PATCH /api/v1/readlists/r1 {"name":"Crossover 2019"}""",
            """PATCH /api/v1/collections/c1 {"name":"Deep space"}""",
            "DELETE /api/v1/readlists/r1",
            "DELETE /api/v1/collections/c1",
            """PATCH /api/v1/readlists/r1 {"name":"Space"}""",
        ).inOrder()
    }

    @Test
    fun `Komga - only administrators, and everyone loses it`() = runTest {
        val admin = KomgaCollections(KomgaBrowseApi(client(*komgaRoutes("ADMIN")))).rights(komga, listOf(group("r:r1"), group("c:c1")))
        assertThat(admin["r:r1"]).isEqualTo(CollectionRights(true, true, sharedWithEveryone = true, holds = CollectionHolds.ISSUES))
        assertThat(admin["c:c1"]?.holds).isEqualTo(CollectionHolds.SERIES)

        val user = KomgaCollections(KomgaBrowseApi(client(*komgaRoutes("PAGE_STREAMING")))).rights(komga, listOf(group("r:r1")))
        assertThat(user["r:r1"]).isEqualTo(CollectionRights(false, false, sharedWithEveryone = true, holds = CollectionHolds.ISSUES))
    }

    @Test
    fun `Komga - a taken name the server refuses is told apart from other refusals`() = runTest {
        // Another tab made "Winter" in the meantime: the list is asked again after the 400.
        val editor = KomgaCollections(
            KomgaBrowseApi(
                client(
                    "GET /api/v1/readlists" to listOf(
                        """{"content":[{"id":"r1","name":"Crossover","bookIds":["b1"]}]}""",
                        """{"content":[{"id":"r1","name":"Crossover","bookIds":["b1"]},{"id":"r3","name":"Winter","bookIds":["b2"]}]}""",
                    ),
                    "PATCH /api/v1/readlists/r1" to HttpStatusCode.BadRequest,
                ),
            ),
        )
        assertThat(editor.rename(komga, group("r:r1"), "Winter")).isEqualTo(RenamedCollection.NameTaken)
    }

    // --- Audiobookshelf -------------------------------------------------------------------

    private val abs = server(ServerType.AUDIOBOOKSHELF)
    private fun absRoutes(update: Boolean, delete: Boolean) = arrayOf(
        "GET /api/me" to """{"username":"reader","permissions":{"update":$update,"delete":$delete}}""",
        "GET /api/libraries/lib1/collections" to """{"results":[{"id":"c1","libraryId":"lib1","name":"Long drives","books":[]},
            {"id":"c2","libraryId":"lib1","name":"Bedtime","books":[]}]}""",
        "PATCH /api/collections/c1" to """{"id":"c1","name":"Road trips"}""",
        "DELETE /api/collections/c1" to "",
    )

    @Test
    fun `Audiobookshelf renames by PATCH and deletes by DELETE, checking names itself`() = runTest {
        val editor = AudiobookshelfCollections(AudiobookshelfBrowseApi(client(*absRoutes(update = true, delete = true))))

        assertThat(editor.rename(abs, group("lib1:c1"), "bedtime")).isEqualTo(RenamedCollection.NameTaken)
        editor.rename(abs, group("lib1:c1"), "Road trips")
        editor.delete(abs, group("lib1:c1"))

        assertThat(writes).containsExactly("""PATCH /api/collections/c1 {"name":"Road trips"}""", "DELETE /api/collections/c1").inOrder()
    }

    @Test
    fun `Audiobookshelf - renaming takes the update permission, deleting the delete one`() = runTest {
        suspend fun rights(update: Boolean, delete: Boolean) =
            AudiobookshelfCollections(AudiobookshelfBrowseApi(client(*absRoutes(update, delete)))).rights(abs, listOf(group("lib1:c1")))["lib1:c1"]

        assertThat(rights(update = true, delete = false)).isEqualTo(CollectionRights(canRename = true, canDelete = false, sharedWithEveryone = true))
        assertThat(rights(update = true, delete = true)).isEqualTo(CollectionRights(canRename = true, canDelete = true, sharedWithEveryone = true))
        assertThat(rights(update = false, delete = false)?.canChange).isFalse()
    }

    // --- Storyteller ----------------------------------------------------------------------

    private val storyteller = server(ServerType.STORYTELLER)
    private fun storytellerRoutes(update: String) = arrayOf(
        "GET /api/v2/user" to """{"id":"me","permissions":{"bookUpdate":$update}}""",
        "GET /api/v2/collections" to """[{"uuid":"c1","name":"Summer reading","public":0},{"uuid":"c2","name":"Staff picks","public":1}]""",
        "GET /api/v2/collections/c1" to """{"uuid":"c1","name":"Summer reading","public":0,
            "users":[{"id":"me","username":"reader"},{"id":"friend","username":"friend"}]}""",
        "GET /api/v2/collections/c2" to """{"uuid":"c2","name":"Staff picks","public":true,"users":[]}""",
        "PUT /api/v2/collections/c1" to """{"uuid":"c1"}""",
        "PUT /api/v2/collections/c2" to """{"uuid":"c2"}""",
        "DELETE /api/v2/collections/c1" to "",
    )

    @Test
    fun `Storyteller keeps who a private one is shared with, and drops its kept book list`() = runTest {
        var dropped = 0
        val editor = StorytellerCollections(StorytellerApi(client(*storytellerRoutes("true")))) { dropped++ }

        editor.rename(storyteller, group("c1"), "Summer reading 2027")
        editor.rename(storyteller, group("c2"), "Our picks")
        editor.delete(storyteller, group("c1"))
        assertThat(editor.rename(storyteller, group("c1"), "STAFF PICKS")).isEqualTo(RenamedCollection.NameTaken)

        assertThat(writes).containsExactly(
            """PUT /api/v2/collections/c1 {"name":"Summer reading 2027","users":["friend"]}""",
            """PUT /api/v2/collections/c2 {"name":"Our picks"}""",
            "DELETE /api/v2/collections/c1",
        ).inOrder()
        assertThat(dropped).isEqualTo(3)
    }

    @Test
    fun `Storyteller - the bookUpdate permission, and a public one is everybody's`() = runTest {
        val may = StorytellerCollections(StorytellerApi(client(*storytellerRoutes("1")))) {}.rights(storyteller, listOf(group("c1"), group("c2")))
        assertThat(may["c1"]).isEqualTo(CollectionRights(true, true))
        assertThat(may["c2"]).isEqualTo(CollectionRights(true, true, sharedWithEveryone = true))

        val mayNot = StorytellerCollections(StorytellerApi(client(*storytellerRoutes("0")))) {}.rights(storyteller, listOf(group("c1")))
        assertThat(mayNot["c1"]?.canChange).isFalse()
    }

    @Test
    fun `a refused rename or delete names the server`() = runTest {
        val editor = BookOrbitCollections(
            BookOrbitBrowseApi(client(orbitList, "PATCH /api/v1/collections/2" to HttpStatusCode.Forbidden, "DELETE /api/v1/collections/2" to HttpStatusCode.Forbidden)),
        )
        val renamed = collectionCall(orbit) { editor.rename(orbit, group("2"), "Mine now") }
        val deleted = collectionCall(orbit) { editor.delete(orbit, group("2")) }
        assertThat((renamed as Outcome.Failure).error.message).isEqualTo("Home library didn't allow it")
        assertThat((deleted as Outcome.Failure).error).isInstanceOf(DexxiconError.Unauthorized::class.java)
    }
}
