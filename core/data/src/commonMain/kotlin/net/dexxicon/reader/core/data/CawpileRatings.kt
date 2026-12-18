package net.dexxicon.reader.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import net.dexxicon.reader.core.model.Cawpile
import net.dexxicon.reader.core.model.CawpileKind
import net.dexxicon.reader.core.model.CawpileRating
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.network.ApiResponse
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBook
import net.dexxicon.reader.core.serverapi.review.BookOrbitCawpile
import net.dexxicon.reader.core.serverapi.review.BookOrbitCawpileApi
import net.dexxicon.reader.core.serverapi.review.BookOrbitCawpileSave

/** issue #783 — BookOrbit's CAWPILE scores as the app keeps them; null unless all seven are there. */
fun bookOrbitCawpile(dto: BookOrbitCawpile?): CawpileRating? {
    dto ?: return null
    val scores = Cawpile.LETTERS.map { dto.scores[it.toString()] }
    if (!Cawpile.isComplete(scores)) return null
    val full = scores.map { it!! }
    val kind = if (dto.variant.equals("nonfiction", ignoreCase = true)) CawpileKind.NONFICTION else CawpileKind.FICTION
    return CawpileRating(kind, full, dto.score ?: Cawpile.score(full))
}

/** issue #783 — what BookOrbit is sent to save [kind] and [scores] (C, A, W, P, I, L, E). */
fun bookOrbitCawpileSave(kind: CawpileKind, scores: List<Int>): BookOrbitCawpileSave {
    require(Cawpile.isComplete(scores)) { "CAWPILE needs all seven scores, from 1 to 10" }
    return BookOrbitCawpileSave(
        variant = if (kind == CawpileKind.NONFICTION) "nonfiction" else "fiction",
        scores = Cawpile.LETTERS.zip(scores).associate { (letter, score) -> letter.toString() to score },
    )
}

/**
 * issue #783 — CAWPILE ratings, on BookOrbit only. A server offers them when its `app-info` lists
 * `cawpile-ratings` (3.13.0 and later), and the app shows them only when the reader's own
 * BookOrbit setting "Rate with CAWPILE" is on ([Access.on]).
 *
 * What was last saved here is kept ([edit]), so book details and the end-of-book page show the
 * new scores and stars straight away.
 */
class CawpileRatings(
    private val api: BookOrbitCawpileApi,
    private val serverOf: suspend (String) -> Server?,
) {
    /** [supported]: the server has CAWPILE. [enabled]: the reader turned it on there. */
    data class Access(val supported: Boolean, val enabled: Boolean) {
        val on: Boolean get() = supported && enabled
    }

    /** A save or a removal: the scores now (null once removed) and the book's stars after it. */
    data class Edit(val cawpile: CawpileRating?, val stars: Int?)

    private val access = MutableStateFlow<Map<String, Access>>(emptyMap())
    private val edits = MutableStateFlow<Map<String, Edit>>(emptyMap())
    private val recorded = MutableStateFlow(0)

    /**
     * issue #802 — how many saves and removals this run has recorded, any book: a screen left
     * behind the CAWPILE editor compares it with the count when the editor opened to tell
     * whether something was saved there (the same scores saved again count too).
     */
    val saveCount: StateFlow<Int> = recorded.asStateFlow()

    /** The server's CAWPILE access once known (see [load]). */
    fun access(serverId: String): Flow<Access?> = access.map { it[serverId] }.distinctUntilChanged()

    /**
     * Asks the server, once per run unless [refresh]. Not BookOrbit, or no answer (offline):
     * no CAWPILE, and an unanswered server is asked again next time.
     */
    suspend fun load(serverId: String, refresh: Boolean = false): Access {
        if (!refresh) access.value[serverId]?.let { return it }
        val server = serverOf(serverId)
        if (server == null || server.type != ServerType.BOOKORBIT) return Access(supported = false, enabled = false)
        val known = try {
            val info = api.appInfo(server.resolve("/api/v1/app-info"))
            if (!info.isSuccessful) null else if (CAWPILE_FEATURE !in info.body()?.features.orEmpty()) {
                Access(supported = false, enabled = false)
            } else {
                val me = api.me(server.resolve("/api/v1/auth/me"))
                if (!me.isSuccessful) null else Access(supported = true, enabled = me.body()?.settings?.cawpileRatings == true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (known == null) return access.value[serverId] ?: Access(supported = false, enabled = false)
        access.update { it + (serverId to known) }
        return known
    }

    /** Turns the reader's own BookOrbit setting on or off; the saved scores stay either way. */
    suspend fun setEnabled(serverId: String, on: Boolean): Result<Unit> = runCatching {
        val server = requireNotNull(serverOf(serverId)) { "No server $serverId" }
        val response = api.setEnabled(server.resolve("/api/v1/users/me/settings"), on)
        if (!response.isSuccessful) throw failure("change the setting", response)
        access.update { it + (serverId to Access(supported = true, enabled = on)) }
    }

    /** The scores and stars last saved here for this book, or null before any. */
    fun edit(serverId: String, bookId: String): Flow<Edit?> =
        edits.map { it[key(serverId, bookId)] }.distinctUntilChanged()

    /** Saves [scores] (all seven, C to E) as [kind]; the server sets the stars from them. */
    suspend fun save(serverId: String, bookId: String, kind: CawpileKind, scores: List<Int>): Result<Edit> = runCatching {
        val server = requireNotNull(serverOf(serverId)) { "No server $serverId" }
        val response = api.save(bookUrl(server, bookId), bookOrbitCawpileSave(kind, scores))
        if (!response.isSuccessful) throw failure("save", response)
        val saved = CawpileRating(kind, scores)
        record(serverId, bookId, response.body(), fallback = Edit(saved, saved.stars))
    }

    /** Removes the scores; the stars stay as they are. */
    suspend fun remove(serverId: String, bookId: String, stars: Int?): Result<Edit> = runCatching {
        val server = requireNotNull(serverOf(serverId)) { "No server $serverId" }
        val response = api.remove(bookUrl(server, bookId))
        if (!response.isSuccessful) throw failure("remove", response)
        record(serverId, bookId, response.body(), fallback = Edit(null, stars))
    }

    /** The server's answer is the book's detail: its scores and stars win over what was sent. */
    private fun record(serverId: String, bookId: String, book: BookOrbitBook?, fallback: Edit): Edit {
        val edit = if (book == null) fallback else Edit(bookOrbitCawpile(book.cawpile), book.rating ?: fallback.stars)
        edits.update { it + (key(serverId, bookId) to edit) }
        recorded.update { it + 1 }
        return edit
    }

    private fun bookUrl(server: Server, bookId: String) =
        server.resolve("/api/v1/books/${AudiobookHalf.serverBookId(bookId)}/cawpile")

    private fun key(serverId: String, bookId: String) = "$serverId::${AudiobookHalf.serverBookId(bookId)}"

    private fun failure(what: String, response: ApiResponse<*>) =
        IllegalStateException("Couldn't $what CAWPILE scores (HTTP ${response.code()})")

    companion object {
        const val CAWPILE_FEATURE = "cawpile-ratings"
    }
}
