package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import java.util.Collections
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.model.BookReview
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.review.KavitaMyReview
import net.dexxicon.reader.core.serverapi.review.KavitaReviewApi
import org.junit.Test

/** issue #553 — your review of a Kavita series: read, saved, deleted (with the rating kept). */
class SeriesReviewsTest {

    private val server = Server(id = "k", displayName = "Kavita", baseUrl = "https://kavita.test", type = ServerType.KAVITA)

    /** What the app sent, as "METHOD path?query body". */
    private val sent: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private fun reviews(myStatus: HttpStatusCode = HttpStatusCode.OK, my: String = "{}", scope: kotlinx.coroutines.CoroutineScope) =
        SeriesReviews(
            KavitaReviewApi(
                HttpClient(
                    MockEngine { request ->
                        val body = (request.body as? TextContent)?.text
                        sent += listOfNotNull(request.method.value, request.url.encodedPathAndQuery, body).joinToString(" ")
                        val mine = request.url.encodedPath == "/api/Review/my-series"
                        respond(
                            content = if (mine) my else "",
                            status = if (mine) myStatus else HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    },
                ) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } },
            ),
            serverOf = { if (it == server.id) server else null },
            scope = scope,
        )

    @Test
    fun kavitasHalfStarsRoundUpAndUnratedHasNoStars() {
        assertThat(kavitaSeriesReview(KavitaMyReview(rating = 3.5f, review = "Fun.", hasBeenRated = true)))
            .isEqualTo(SeriesReview(BookReview("Fun.", null), 4))
        assertThat(kavitaSeriesReview(KavitaMyReview(rating = 0f, review = "", hasBeenRated = false)))
            .isEqualTo(SeriesReview(null, null))
        assertThat(kavitaSeriesReview(KavitaMyReview(rating = 0.5f, review = "  ", hasBeenRated = true)).rating).isEqualTo(1)
    }

    @Test
    fun yourReviewIsReadFromMySeries() = runTest {
        val r = reviews(my = """{"rating":5.0,"review":"The bed walks.","hasBeenRated":true}""", scope = this)

        val loaded = r.load("k", "12").getOrThrow()

        assertThat(loaded).isEqualTo(SeriesReview(BookReview("The bed walks.", null), 5))
        assertThat(sent).containsExactly("GET /api/Review/my-series?seriesId=12")
    }

    @Test
    fun aReadOnlyAccountCantReview() = runTest {
        // Kavita's DisallowRole answers a Read Only account with a 400.
        val r = reviews(myStatus = HttpStatusCode.BadRequest, my = "permission-denied", scope = this)

        assertThat(r.load("k", "12").getOrThrow()).isNull()
        assertThat(reviews(myStatus = HttpStatusCode.InternalServerError, scope = this).load("k", "12").isFailure).isTrue()
    }

    @Test
    fun savingSendsTheReviewThenAChangedRating() = runTest {
        val r = reviews(scope = this)

        r.save("k", "12", "Lovely colours.", rating = 4, before = SeriesReview(null, null)).getOrThrow()

        assertThat(sent).containsExactly(
            """POST /api/Review/series {"seriesId":12,"body":"Lovely colours."}""",
            """POST /api/Rating/series {"seriesId":12,"userRating":4.0}""",
        ).inOrder()
        assertThat(r.edit("k", "12").first()).isEqualTo(SeriesReview(BookReview("Lovely colours.", null), 4))
    }

    @Test
    fun anUnchangedRatingIsLeftAlone() = runTest {
        val r = reviews(scope = this)

        r.save("k", "12", "Edited.", rating = null, before = SeriesReview(BookReview("Old.", null), 3)).getOrThrow()

        assertThat(sent).containsExactly("""POST /api/Review/series {"seriesId":12,"body":"Edited."}""")
        assertThat(r.edit("k", "12").first()?.rating).isEqualTo(3)
    }

    @Test
    fun deletingPutsTheRatingBackBecauseKavitaDeletesBoth() = runTest {
        val r = reviews(scope = this)

        r.save("k", "12", text = null, rating = null, before = SeriesReview(BookReview("Old.", null), 3)).getOrThrow()

        assertThat(sent).containsExactly(
            "DELETE /api/Review/series?seriesId=12",
            """POST /api/Rating/series {"seriesId":12,"userRating":3.0}""",
        ).inOrder()
        assertThat(r.edit("k", "12").first()).isEqualTo(SeriesReview(null, 3))
    }

    @Test
    fun deletingAnUnratedReviewSendsOnlyTheDelete() = runTest {
        val r = reviews(scope = this)

        r.save("k", "12", text = null, rating = null, before = SeriesReview(BookReview("Old.", null), null)).getOrThrow()

        assertThat(sent).containsExactly("DELETE /api/Review/series?seriesId=12")
    }
}
