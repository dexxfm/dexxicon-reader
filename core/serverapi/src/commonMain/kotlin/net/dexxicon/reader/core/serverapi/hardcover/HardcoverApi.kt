package net.dexxicon.reader.core.serverapi.hardcover

import io.ktor.client.HttpClient
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.dexxicon.reader.core.network.apiResponse

/**
 * issue #568 — Hardcover's GraphQL API (Hasura), signed in as the user with their OAuth token.
 *
 * Limits: 60 requests a minute (burst 10) and 5,000 a day, where **each top-level field
 * counts as one** — so every query here asks for one top-level field. Search times out after
 * 2 s on Hardcover's side.
 *
 * Status ids: 1 Want to Read, 2 Currently Reading, 3 Read, 4 Paused, 5 Did Not Finish,
 * 6 Ignored. Ratings are numbers in half stars (4.5).
 */
class HardcoverApi(
    private val client: HttpClient,
    private val url: String = HardcoverOAuth.GRAPHQL_URL,
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    /** The signed-in user. */
    suspend fun me(token: String): HardcoverUser {
        val data = query(token, "query { me { id username name image { url } } }")
        return json.decodeFromJsonElement(data.getValue("me").jsonArray.first())
    }

    /** Editions with one of these ISBNs (13 or 10 digits), with their book. */
    suspend fun editionsByIsbn(token: String, isbns: List<String>): List<HardcoverEdition> {
        if (isbns.isEmpty()) return emptyList()
        val data = query(
            token,
            """
            query(${'$'}isbns: [String!]) {
              editions(where: {_or: [{isbn_13: {_in: ${'$'}isbns}}, {isbn_10: {_in: ${'$'}isbns}}]}, limit: 5) {
                id book_id pages audio_seconds
                book { id slug title users_count }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("isbns", JsonArray(isbns.map(::JsonPrimitive))) },
        )
        return json.decodeFromJsonElement(data.getValue("editions"))
    }

    /** Hardcover's book search (Typesense under the hood). */
    suspend fun searchBooks(token: String, text: String, perPage: Int = 10): List<HardcoverSearchHit> {
        val data = query(
            token,
            """
            query(${'$'}q: String!, ${'$'}n: Int!) {
              search(query: ${'$'}q, query_type: "Book", per_page: ${'$'}n, page: 1) { results }
            }
            """.trimIndent(),
            buildJsonObject { put("q", text); put("n", perPage) },
        )
        val hits = (data["search"] as? JsonObject)?.get("results")?.let { it as? JsonObject }
            ?.get("hits") as? JsonArray ?: return emptyList()
        return hits.mapNotNull { hit ->
            val doc = (hit as? JsonObject)?.get("document") as? JsonObject ?: return@mapNotNull null
            val id = doc["id"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: return@mapNotNull null
            HardcoverSearchHit(
                bookId = id,
                title = doc.string("title").orEmpty(),
                authors = (doc["author_names"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
                slug = doc.string("slug"),
                releaseYear = (doc["release_year"] as? JsonPrimitive)?.intOrNull,
                pages = (doc["pages"] as? JsonPrimitive)?.intOrNull,
                usersCount = (doc["users_count"] as? JsonPrimitive)?.intOrNull ?: 0,
                imageUrl = (doc["image"] as? JsonObject)?.string("url"),
            )
        }
    }

    /** One book's catalogue entry. */
    suspend fun book(token: String, bookId: Int): HardcoverBook? {
        val data = query(
            token,
            """
            query(${'$'}id: Int!) {
              books(where: {id: {_eq: ${'$'}id}}, limit: 1) {
                id slug title pages rating ratings_count users_count reviews_count
                default_audio_edition { id audio_seconds }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("id", bookId) },
        )
        return json.decodeFromJsonElement<List<HardcoverBook>>(data.getValue("books")).firstOrNull()
    }

    /** Your entry for [bookId] in your Hardcover library, if any, with your reads. */
    suspend fun myUserBook(token: String, bookId: Int): HardcoverUserBook? {
        val data = query(
            token,
            """
            query(${'$'}b: Int!) {
              me {
                user_books(where: {book_id: {_eq: ${'$'}b}}, limit: 1) {
                  id book_id edition_id status_id rating review_raw has_review review_has_spoilers
                  user_book_reads(order_by: {id: desc}, limit: 1) {
                    id started_at finished_at progress progress_pages progress_seconds edition_id
                  }
                }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("b", bookId) },
        )
        val me = data.getValue("me").jsonArray.firstOrNull()?.jsonObject ?: return null
        return json.decodeFromJsonElement<List<HardcoverUserBook>>(me.getValue("user_books")).firstOrNull()
    }

    /** Adds [bookId] to your library. [fields] are `UserBookCreateInput` fields. Returns its id. */
    suspend fun insertUserBook(token: String, bookId: Int, fields: JsonObject): Int {
        val data = query(
            token,
            """
            mutation(${'$'}o: UserBookCreateInput!) { insert_user_book(object: ${'$'}o) { id error } }
            """.trimIndent(),
            buildJsonObject { put("o", JsonObject(fields + ("book_id" to JsonPrimitive(bookId)))) },
        )
        return idOf(data, "insert_user_book")
    }

    /** Changes your library entry [userBookId]. [fields] are `UserBookUpdateInput` fields. */
    suspend fun updateUserBook(token: String, userBookId: Int, fields: JsonObject) {
        val data = query(
            token,
            """
            mutation(${'$'}id: Int!, ${'$'}o: UserBookUpdateInput!) { update_user_book(id: ${'$'}id, object: ${'$'}o) { id error } }
            """.trimIndent(),
            buildJsonObject { put("id", userBookId); put("o", fields) },
        )
        idOf(data, "update_user_book")
    }

    /** Adds a read (a "dates read" row) to [userBookId]. [fields] are `DatesReadInput` fields. */
    suspend fun insertRead(token: String, userBookId: Int, fields: JsonObject) {
        val data = query(
            token,
            """
            mutation(${'$'}id: Int!, ${'$'}r: DatesReadInput!) { insert_user_book_read(user_book_id: ${'$'}id, user_book_read: ${'$'}r) { id error } }
            """.trimIndent(),
            buildJsonObject { put("id", userBookId); put("r", fields) },
        )
        idOf(data, "insert_user_book_read")
    }

    /** Changes the read [readId]. */
    suspend fun updateRead(token: String, readId: Int, fields: JsonObject) {
        val data = query(
            token,
            """
            mutation(${'$'}id: Int!, ${'$'}r: DatesReadInput!) { update_user_book_read(id: ${'$'}id, object: ${'$'}r) { id error } }
            """.trimIndent(),
            buildJsonObject { put("id", readId); put("r", fields) },
        )
        idOf(data, "update_user_book_read")
    }

    /** Removes your library entry [userBookId] (only used to put a test book back). */
    suspend fun deleteUserBook(token: String, userBookId: Int) {
        query(
            token,
            "mutation(${'$'}id: Int!) { delete_user_book(id: ${'$'}id) { id } }",
            buildJsonObject { put("id", userBookId) },
        )
    }

    /**
     * issue #576 — the ids of the books Hardcover readers added most over [period], best first,
     * [limit] from [offset]. The period is its `duration`; its `from` and `to` dates change
     * nothing (checked 6 Dec 2026).
     */
    suspend fun trending(token: String, period: HardcoverTrendingPeriod, limit: Int, offset: Int): List<Int> {
        val data = query(
            token,
            """
            query(${'$'}d: TrendingDuration!, ${'$'}n: Int!, ${'$'}o: Int!) {
              books_trending(duration: ${'$'}d, limit: ${'$'}n, offset: ${'$'}o) { ids error }
            }
            """.trimIndent(),
            buildJsonObject { put("d", period.value); put("n", limit); put("o", offset) },
        )
        val answer = json.decodeFromJsonElement<HardcoverTrendingIds>(data.getValue("books_trending"))
        answer.error?.takeIf { it.isNotBlank() }?.let { throw HardcoverApiException(it, null) }
        return answer.ids
    }

    /** issue #576 — books by id, in the order of [ids], with what a list and a book page show. */
    suspend fun booksByIds(token: String, ids: List<Int>): List<HardcoverBook> {
        if (ids.isEmpty()) return emptyList()
        val data = query(
            token,
            """
            query(${'$'}ids: [Int!]!) {
              books(where: {id: {_in: ${'$'}ids}}) {
                id slug title pages release_year description rating ratings_count users_count reviews_count
                image { url }
                contributions(limit: 4) { contribution author { name } }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("ids", JsonArray(ids.map { JsonPrimitive(it) })) },
        )
        val books = json.decodeFromJsonElement<List<HardcoverBook>>(data.getValue("books")).associateBy { it.id }
        return ids.mapNotNull { books[it] }
    }

    /**
     * issue #583 — what What's next needs to know about [bookId]: its genres (from
     * `cached_tags`), the series it's in, and the books on the lists it's on (the twelve most
     * followed, leaving out lists of 120 books or more, which say little about it).
     */
    suspend fun nextAbout(token: String, bookId: Int): HardcoverNextAbout? {
        val data = query(
            token,
            """
            query(${'$'}id: Int!) {
              books(where: {id: {_eq: ${'$'}id}}, limit: 1) {
                id cached_tags
                book_series(limit: 3) { position series_id }
                contributions(limit: 6) { contribution author { name } }
                list_books(limit: 12, order_by: {list: {followers_count: desc}}, where: {list: {books_count: {_lt: 120}}}) {
                  list { list_books(limit: 80) { book_id } }
                }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("id", bookId) },
        )
        val book = data.getValue("books").jsonArray.firstOrNull() as? JsonObject ?: return null
        val genres = ((book["cached_tags"] as? JsonObject)?.get("Genre") as? JsonArray).orEmpty().mapNotNull { tag ->
            val o = tag as? JsonObject ?: return@mapNotNull null
            val name = o.string("tag") ?: return@mapNotNull null
            HardcoverGenre(name, (o["count"] as? JsonPrimitive)?.intOrNull ?: 0)
        }
        val series = (book["book_series"] as? JsonArray).orEmpty().mapNotNull { s ->
            val o = s as? JsonObject ?: return@mapNotNull null
            val id = (o["series_id"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            HardcoverSeriesPlace(id, (o["position"] as? JsonPrimitive)?.asDouble())
        }
        val lists = (book["list_books"] as? JsonArray).orEmpty().map { entry ->
            val list = (entry as? JsonObject)?.get("list") as? JsonObject
            (list?.get("list_books") as? JsonArray).orEmpty().mapNotNull {
                ((it as? JsonObject)?.get("book_id") as? JsonPrimitive)?.intOrNull
            }
        }
        val people = (book["contributions"] as? JsonArray).orEmpty().mapNotNull { c ->
            val o = c as? JsonObject ?: return@mapNotNull null
            val name = ((o["author"] as? JsonObject)?.string("name"))?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            HardcoverCredit(name, o.string("contribution"))
        }
        return HardcoverNextAbout(genres, series, lists, people)
    }

    /**
     * issue #608 — the most-read books [name] wrote or drew, most-read first, from Hardcover's
     * catalogue (no sign-in data). Hardcover keeps each collected volume of a series as its
     * own book, so callers fold those together.
     */
    suspend fun authorBooks(token: String, name: String, limit: Int): List<HardcoverBook> {
        val data = query(
            token,
            """
            query(${'$'}a: String!, ${'$'}n: Int!) {
              books(where: {contributions: {author: {name: {_eq: ${'$'}a}}}}, order_by: {users_count: desc}, limit: ${'$'}n) {
                id title users_count
                image { url }
                contributions(limit: 4) { contribution author { name } }
                book_series(limit: 1) { series_id }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("a", name); put("n", limit) },
        )
        return json.decodeFromJsonElement(data.getValue("books"))
    }

    /**
     * issue #583 — the numbered books of series [seriesId]. Hardcover lists translations, box
     * sets and editions at the same positions, so [HardcoverSeriesEntry.usersCount] is there to
     * pick the most-read at each.
     */
    suspend fun seriesEntries(token: String, seriesId: Int, limit: Int = 300): List<HardcoverSeriesEntry> {
        val data = query(
            token,
            """
            query(${'$'}s: Int!, ${'$'}n: Int!) {
              book_series(where: {series_id: {_eq: ${'$'}s}, position: {_is_null: false}}, order_by: {position: asc}, limit: ${'$'}n) {
                position book_id book { users_count }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("s", seriesId); put("n", limit) },
        )
        return data.getValue("book_series").jsonArray.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = (o["book_id"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val position = (o["position"] as? JsonPrimitive)?.asDouble() ?: return@mapNotNull null
            val users = ((o["book"] as? JsonObject)?.get("users_count") as? JsonPrimitive)?.intOrNull ?: 0
            HardcoverSeriesEntry(position, id, users)
        }
    }

    /** issue #583 — which of [ids] are tagged with any of [genres]. */
    suspend fun inGenres(token: String, ids: List<Int>, genres: List<String>): Set<Int> {
        if (ids.isEmpty() || genres.isEmpty()) return emptySet()
        val data = query(
            token,
            """
            query(${'$'}ids: [Int!]!, ${'$'}g: [String!]!) {
              books(where: {id: {_in: ${'$'}ids}, taggings: {tag: {tag: {_in: ${'$'}g}}}}) { id }
            }
            """.trimIndent(),
            buildJsonObject {
                put("ids", JsonArray(ids.map { JsonPrimitive(it) }))
                put("g", JsonArray(genres.map { JsonPrimitive(it) }))
            },
        )
        return data.getValue("books").jsonArray.mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.intOrNull }.toSet()
    }

    /** issue #583 — the most-read books tagged [genre], most-read first. */
    suspend fun genreBooks(token: String, genre: String, limit: Int): List<Int> {
        val data = query(
            token,
            """
            query(${'$'}g: String!, ${'$'}n: Int!) {
              books(where: {taggings: {tag: {tag: {_eq: ${'$'}g}}}}, order_by: {users_count: desc}, limit: ${'$'}n) { id }
            }
            """.trimIndent(),
            buildJsonObject { put("g", genre); put("n", limit) },
        )
        return data.getValue("books").jsonArray.mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.intOrNull }
    }

    /** issue #583 — your Hardcover status id for each of [ids] that's on your shelves. */
    suspend fun myStatuses(token: String, ids: List<Int>): Map<Int, Int> {
        if (ids.isEmpty()) return emptyMap()
        val data = query(
            token,
            """
            query(${'$'}ids: [Int!]!) {
              me { user_books(where: {book_id: {_in: ${'$'}ids}}) { book_id status_id } }
            }
            """.trimIndent(),
            buildJsonObject { put("ids", JsonArray(ids.map { JsonPrimitive(it) })) },
        )
        val me = data.getValue("me").jsonArray.firstOrNull() as? JsonObject ?: return emptyMap()
        return (me["user_books"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = (o["book_id"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val status = (o["status_id"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            id to status
        }.toMap()
    }

    /** The [limit] most-liked reviews of [bookId], by anyone. */
    suspend fun topReviews(token: String, bookId: Int, limit: Int = 5): List<HardcoverReview> {
        val data = query(
            token,
            """
            query(${'$'}b: Int!, ${'$'}n: Int!) {
              user_books(
                where: {book_id: {_eq: ${'$'}b}, has_review: {_eq: true}}
                order_by: {likes_count: desc}
                limit: ${'$'}n
              ) {
                id rating likes_count reviewed_at review_has_spoilers review_raw
                user { username name image { url } }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("b", bookId); put("n", limit) },
        )
        return json.decodeFromJsonElement(data.getValue("user_books"))
    }

    /** issue #569 — the people you follow on Hardcover (following is done on hardcover.app). */
    suspend fun following(token: String, limit: Int = 100): HardcoverFollowing {
        val data = query(
            token,
            """
            query(${'$'}n: Int!) {
              me {
                followed_users_count
                followed_users(limit: ${'$'}n, order_by: {id: desc}) { followed_user { id username name image { url } } }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("n", limit) },
        )
        val me = data.getValue("me").jsonArray.firstOrNull()?.jsonObject ?: return HardcoverFollowing(0, emptyList())
        val users = (me["followed_users"] as? JsonArray).orEmpty().mapNotNull { row ->
            (row as? JsonObject)?.get("followed_user")?.let { json.decodeFromJsonElement<HardcoverUser>(it) }
        }
        val count = (me["followed_users_count"] as? JsonPrimitive)?.intOrNull ?: users.size
        return HardcoverFollowing(count, users)
    }

    /**
     * issue #569 — what the people you follow did lately: each one's latest books they're
     * reading, finished or reviewed, newest first across everyone. [bookId] narrows it to one
     * book (book details). One request: the books ride inside your follows (Hardcover's own
     * `followed_user_books` view came back empty for real follows, so it isn't used).
     */
    suspend fun friendsBooks(token: String, bookId: Int? = null, perPerson: Int = 6, limit: Int = 60): List<HardcoverFriendBook> {
        val where = buildJsonObject {
            put("_or", JsonArray(listOf(
                buildJsonObject { put("status_id", buildJsonObject { put("_in", JsonArray(listOf(JsonPrimitive(2), JsonPrimitive(3)))) }) },
                buildJsonObject { put("has_review", buildJsonObject { put("_eq", true) }) },
            )))
            if (bookId != null) put("book_id", buildJsonObject { put("_eq", bookId) })
        }
        val data = query(
            token,
            """
            query(${'$'}w: user_books_bool_exp!, ${'$'}n: Int!) {
              me {
                followed_users(limit: 100) {
                  followed_user {
                    id username name image { url }
                    user_books(where: ${'$'}w, order_by: {updated_at: desc}, limit: ${'$'}n) {
                      id status_id rating review_raw has_review review_has_spoilers reviewed_at updated_at
                      book { id title slug image { url } contributions(limit: 4) { contribution author { name } } }
                      user_book_reads(order_by: {id: desc}, limit: 1) { id progress started_at finished_at }
                    }
                  }
                }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("w", where); put("n", perPerson) },
        )
        val me = data.getValue("me").jsonArray.firstOrNull()?.jsonObject ?: return emptyList()
        val rows = (me["followed_users"] as? JsonArray).orEmpty().flatMap { follow ->
            val person = (follow as? JsonObject)?.get("followed_user") as? JsonObject ?: return@flatMap emptyList()
            val user = runCatching { json.decodeFromJsonElement<HardcoverUser>(person) }.getOrNull() ?: return@flatMap emptyList()
            (person["user_books"] as? JsonArray).orEmpty().mapNotNull { row ->
                val userBook = runCatching { json.decodeFromJsonElement<HardcoverFriendUserBook>(row) }.getOrNull()
                val book = userBook?.book ?: return@mapNotNull null
                HardcoverFriendBook(user, book, userBook)
            }
        }
        return rows.sortedByDescending { it.userBook.updatedAt.orEmpty() }.take(limit)
    }

    /** Your reading goals, newest first. */
    suspend fun goals(token: String): List<HardcoverGoal> {
        val data = query(
            token,
            """
            query {
              me {
                goals(where: {archived: {_eq: false}}, order_by: {end_date: asc}, limit: 10) {
                  id goal metric conditions description start_date end_date progress state
                }
              }
            }
            """.trimIndent(),
        )
        val me = data.getValue("me").jsonArray.firstOrNull()?.jsonObject ?: return emptyList()
        return json.decodeFromJsonElement(me.getValue("goals"))
    }

    /**
     * issue #573 — your lists, newest first, with their books in order (ranked lists by place,
     * the rest by when they were added). Hardcover's own Owned list is left out.
     */
    suspend fun myLists(token: String, booksPerList: Int = 200): List<HardcoverList> {
        val data = query(
            token,
            """
            query(${'$'}n: Int!) {
              me {
                lists(order_by: {updated_at: desc}, limit: 100) {
                  id name slug description privacy_setting_id ranked books_count updated_at
                  list_books(order_by: [{position: asc_nulls_last}, {date_added: desc}], limit: ${'$'}n) {
                    id position book_id
                    book { id slug title image { url } contributions(limit: 4) { contribution author { name } } }
                  }
                }
              }
            }
            """.trimIndent(),
            buildJsonObject { put("n", booksPerList) },
        )
        val me = data.getValue("me").jsonArray.firstOrNull()?.jsonObject ?: return emptyList()
        return json.decodeFromJsonElement<List<HardcoverList>>(me.getValue("lists")).filterNot { it.isOwned }
    }

    /** issue #573 — makes a list on your profile; returns its id and slug (for its web address). */
    suspend fun insertList(token: String, name: String, description: String?, privacy: Int, ranked: Boolean): Pair<Int, String?> {
        val data = query(
            token,
            """
            mutation(${'$'}o: ListInput!) { insert_list(object: ${'$'}o) { id errors list { slug } } }
            """.trimIndent(),
            buildJsonObject {
                put("o", buildJsonObject {
                    put("name", name)
                    description?.let { put("description", it) }
                    put("privacy_setting_id", privacy)
                    put("ranked", ranked)
                })
            },
        )
        val result = data["insert_list"] as? JsonObject ?: throw HardcoverApiException("insert_list returned nothing")
        result.string("errors")?.takeIf { it.isNotBlank() && it != "[]" }?.let { throw HardcoverApiException(it) }
        val id = (result["id"] as? JsonPrimitive)?.intOrNull ?: throw HardcoverApiException("insert_list returned no id")
        return id to (result["list"] as? JsonObject)?.string("slug")
    }

    /** issue #573 — puts [bookId] on list [listId] (at [position] on a ranked list); returns the list book's id. */
    suspend fun insertListBook(token: String, listId: Int, bookId: Int, position: Int?): Int {
        val data = query(
            token,
            """
            mutation(${'$'}o: ListBookInput!) { insert_list_book(object: ${'$'}o) { id } }
            """.trimIndent(),
            buildJsonObject {
                put("o", buildJsonObject {
                    put("list_id", listId)
                    put("book_id", bookId)
                    position?.let { put("position", it) }
                })
            },
        )
        return idOf(data, "insert_list_book")
    }

    /** issue #573 — takes a book off a list, by its list book id. */
    suspend fun deleteListBook(token: String, listBookId: Int) {
        query(
            token,
            """
            mutation(${'$'}id: Int!) { delete_list_book(id: ${'$'}id) { id } }
            """.trimIndent(),
            buildJsonObject { put("id", listBookId) },
        )
    }

    private fun idOf(data: JsonObject, field: String): Int {
        val result = data[field] as? JsonObject ?: throw HardcoverApiException("$field returned nothing")
        result.string("error")?.let { throw HardcoverApiException(it) }
        return (result["id"] as? JsonPrimitive)?.intOrNull ?: throw HardcoverApiException("$field returned no id")
    }

    /** Runs one GraphQL operation; returns its `data`, or throws on `errors`. */
    suspend fun query(token: String, query: String, variables: JsonObject? = null): JsonObject {
        val response = client.apiResponse<JsonObject>(url) {
            method = HttpMethod.Post
            headers.append("Authorization", "Bearer $token")
            headers.append("User-Agent", USER_AGENT_VALUE)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("query", query)
                if (variables != null) put("variables", variables)
            })
        }
        if (response.code() == 401 || response.code() == 403) throw HardcoverAuthException("Hardcover sign-in expired")
        if (response.code() == 429) throw HardcoverApiException("Hardcover is busy — try again in a minute", status = 429)
        val body = response.body() ?: throw HardcoverApiException("Hardcover didn't answer (HTTP ${response.code()})", status = response.code())
        (body["errors"] as? JsonArray)?.takeIf { it.isNotEmpty() }?.let { errors ->
            val first = errors.first() as? JsonObject
            val message = first?.string("message") ?: "Hardcover error"
            val code = ((first?.get("extensions") as? JsonObject)?.string("code")).orEmpty()
            if (code == "invalid-jwt" || code == "access-denied" || "JWT" in message) {
                throw HardcoverAuthException(message)
            }
            throw HardcoverApiException(message)
        }
        return body["data"] as? JsonObject ?: throw HardcoverApiException("Hardcover sent no data")
    }

    companion object {
        /** Hardcover asks API clients to say who they are. */
        const val USER_AGENT_VALUE = "DexxiconReader (+https://dexxfm.app)"
    }
}

/** Hardcover answered but didn't do it: [status] is the HTTP status when that was the trouble
 *  (429 for its request limit), null for a GraphQL error in an HTTP 200. */
class HardcoverApiException(message: String, val status: Int? = null) : Exception(message)

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

@Serializable
data class HardcoverImage(val url: String? = null)

@Serializable
data class HardcoverUser(
    val id: Int,
    val username: String,
    val name: String? = null,
    val image: HardcoverImage? = null,
)

@Serializable
data class HardcoverBookRef(
    val id: Int,
    val slug: String? = null,
    val title: String? = null,
    @SerialName("users_count") val usersCount: Int? = null,
)

@Serializable
data class HardcoverEdition(
    val id: Int,
    @SerialName("book_id") val bookId: Int,
    val pages: Int? = null,
    @SerialName("audio_seconds") val audioSeconds: Int? = null,
    val book: HardcoverBookRef? = null,
)

@Serializable
data class HardcoverAudioEdition(
    val id: Int,
    @SerialName("audio_seconds") val audioSeconds: Int? = null,
)

@Serializable
data class HardcoverBook(
    val id: Int,
    val slug: String? = null,
    val title: String? = null,
    val pages: Int? = null,
    val rating: Double? = null,
    @SerialName("ratings_count") val ratingsCount: Int? = null,
    @SerialName("users_count") val usersCount: Int? = null,
    @SerialName("reviews_count") val reviewsCount: Int? = null,
    @SerialName("default_audio_edition") val defaultAudioEdition: HardcoverAudioEdition? = null,
    /** issue #576 — asked for by [HardcoverApi.booksByIds] only. */
    @SerialName("release_year") val releaseYear: Int? = null,
    val description: String? = null,
    val image: HardcoverImage? = null,
    val contributions: List<HardcoverContribution> = emptyList(),
    /** issue #608 — asked for by [HardcoverApi.authorBooks] only. */
    @SerialName("book_series") val bookSeries: List<HardcoverSeriesRef> = emptyList(),
) {
    /** The first author (not a cover artist or narrator). */
    val author: String? get() = contributions.firstOrNull { it.isAuthor }?.author?.name
}

/** issue #573 — one of your Hardcover lists. [privacy] is Hardcover's privacy setting: 1 public, 2 followers, 3 private. */
@Serializable
data class HardcoverList(
    val id: Int,
    val name: String,
    val slug: String? = null,
    val description: String? = null,
    @SerialName("privacy_setting_id") val privacy: Int? = null,
    val ranked: Boolean = false,
    @SerialName("books_count") val booksCount: Int = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("list_books") val books: List<HardcoverListBook> = emptyList(),
) {
    /** Hardcover's own list of books you own, which it keeps itself. */
    val isOwned: Boolean get() = slug == "owned"
}

/** issue #573 — a book on a list; [id] is the list book's own id, to take it off again. */
@Serializable
data class HardcoverListBook(
    val id: Int,
    val position: Int? = null,
    @SerialName("book_id") val bookId: Int,
    val book: HardcoverBook? = null,
)

/** issue #576 — Hardcover's TrendingDuration. */
enum class HardcoverTrendingPeriod(val value: String) {
    WEEK("week"), MONTH("month"), THREE_MONTHS("three_month"), YEAR("one_year"), ALL_TIME("all"),
}

/** issue #576 */
@Serializable
internal data class HardcoverTrendingIds(val ids: List<Int> = emptyList(), val error: String? = null)

data class HardcoverSearchHit(
    val bookId: Int,
    val title: String,
    val authors: List<String>,
    val slug: String?,
    val releaseYear: Int?,
    val pages: Int?,
    val usersCount: Int,
    val imageUrl: String?,
)

@Serializable
data class HardcoverRead(
    val id: Int,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("finished_at") val finishedAt: String? = null,
    val progress: Double? = null,
    @SerialName("progress_pages") val progressPages: Int? = null,
    @SerialName("progress_seconds") val progressSeconds: Int? = null,
    @SerialName("edition_id") val editionId: Int? = null,
)

@Serializable
data class HardcoverUserBook(
    val id: Int,
    @SerialName("book_id") val bookId: Int,
    @SerialName("edition_id") val editionId: Int? = null,
    @SerialName("status_id") val statusId: Int? = null,
    val rating: Double? = null,
    @SerialName("review_raw") val reviewRaw: String? = null,
    @SerialName("has_review") val hasReview: Boolean? = null,
    @SerialName("review_has_spoilers") val reviewHasSpoilers: Boolean? = null,
    @SerialName("user_book_reads") val reads: List<HardcoverRead> = emptyList(),
)

@Serializable
data class HardcoverReviewer(
    val username: String? = null,
    val name: String? = null,
    val image: HardcoverImage? = null,
)

@Serializable
data class HardcoverReview(
    val id: Int,
    val rating: Double? = null,
    @SerialName("likes_count") val likesCount: Int = 0,
    @SerialName("reviewed_at") val reviewedAt: String? = null,
    @SerialName("review_has_spoilers") val hasSpoilers: Boolean = false,
    @SerialName("review_raw") val text: String? = null,
    val user: HardcoverReviewer? = null,
)

/** issue #569 — who you follow: [count] in all, [users] the first of them. */
data class HardcoverFollowing(val count: Int, val users: List<HardcoverUser>)

/** issue #583 — one of a book's genres on Hardcover, with how many readers tagged it so. */
data class HardcoverGenre(val name: String, val count: Int)

/** issue #583 — a series a book is in, and its number there. */
data class HardcoverSeriesPlace(val seriesId: Int, val position: Double?)

/** issue #583 — see [HardcoverApi.nextAbout]. */
data class HardcoverNextAbout(
    val genres: List<HardcoverGenre>,
    val series: List<HardcoverSeriesPlace>,
    /** The book ids on each of its lists. */
    val lists: List<List<Int>>,
    /** issue #608 — who wrote and drew it, as Hardcover credits them. */
    val credits: List<HardcoverCredit> = emptyList(),
)

/** issue #608 — the series a book is in. */
@Serializable
data class HardcoverSeriesRef(@SerialName("series_id") val seriesId: Int? = null)

/** issue #608 — someone credited on a book; [role] null means its author, else "Illustrator" and the like. */
data class HardcoverCredit(val name: String, val role: String?)

/** issue #583 — one numbered book of a series. */
data class HardcoverSeriesEntry(val position: Double, val bookId: Int, val usersCount: Int)

@Serializable
data class HardcoverAuthor(val name: String? = null)

/** [contribution] is the role: null or "Author" for an author, else e.g. "Cover Artist". */
@Serializable
data class HardcoverContribution(val author: HardcoverAuthor? = null, val contribution: String? = null) {
    val isAuthor: Boolean get() = contribution == null || contribution.equals("Author", ignoreCase = true)
}

@Serializable
data class HardcoverFriendBookRef(
    val id: Int,
    val title: String? = null,
    val slug: String? = null,
    val image: HardcoverImage? = null,
    val contributions: List<HardcoverContribution> = emptyList(),
)

@Serializable
data class HardcoverFriendUserBook(
    val id: Int,
    @SerialName("status_id") val statusId: Int? = null,
    val rating: Double? = null,
    @SerialName("review_raw") val reviewRaw: String? = null,
    @SerialName("has_review") val hasReview: Boolean? = null,
    @SerialName("review_has_spoilers") val reviewHasSpoilers: Boolean? = null,
    @SerialName("reviewed_at") val reviewedAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("user_book_reads") val reads: List<HardcoverRead> = emptyList(),
    val book: HardcoverFriendBookRef? = null,
)

/** issue #569 — one followed reader's latest with one book. */
data class HardcoverFriendBook(
    val user: HardcoverUser,
    val book: HardcoverFriendBookRef,
    val userBook: HardcoverFriendUserBook,
)

@Serializable
data class HardcoverGoal(
    val id: Int,
    val goal: Int = 0,
    val metric: String? = null,
    val conditions: JsonElement? = null,
    val description: String? = null,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    val progress: Double = 0.0,
    val state: String? = null,
) {
    /** 1 Read, 2 Listened, 3 Both, 4 Ebook — Hardcover's reading-format filter, if set. */
    val readingFormatId: Int?
        get() = ((conditions as? JsonObject)?.get("readingFormatId") as? JsonPrimitive)?.intOrNull
}

/** `numeric` fields may come back as numbers or strings. */
internal fun JsonPrimitive.asDouble(): Double? = doubleOrNull ?: contentOrNull?.toDoubleOrNull()
