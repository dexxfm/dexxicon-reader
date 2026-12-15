package net.dexxicon.reader.core.data.sync

import net.dexxicon.reader.core.data.catalog.AudiobookshelfCatalogSource
import net.dexxicon.reader.core.data.catalog.KavitaCatalogSource
import net.dexxicon.reader.core.data.catalog.StumpCatalogSource
import net.dexxicon.reader.core.data.catalog.CodexCatalogSource
import net.dexxicon.reader.core.data.catalog.StorytellerCatalogSource
import kotlinx.serialization.json.buildJsonObject
import net.dexxicon.reader.core.data.catalog.KomgaCatalogSource
import net.dexxicon.reader.core.data.pagePercent
import net.dexxicon.reader.core.serverapi.browse.KomgaBrowseApi
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBook
import net.dexxicon.reader.core.serverapi.browse.BookOrbitBrowseApi
import net.dexxicon.reader.core.data.catalog.audioFile
import net.dexxicon.reader.core.data.catalog.audiobookCoverUrl
import net.dexxicon.reader.core.data.catalog.coverUrl
import net.dexxicon.reader.core.data.catalog.isMerged
import net.dexxicon.reader.core.data.catalog.textFile
import net.dexxicon.reader.core.data.pairing.AudiobookHalf
import io.ktor.http.URLBuilder
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBook
import net.dexxicon.reader.core.serverapi.browse.GrimmoryBrowseApi

/**
 * Pulls a server's own "continue reading" / "continue listening" lists — the ones its web
 * app shows — so the Library shelves fill in as soon as a server is added, without the user
 * having to open every book in this app first.
 *
 * Fetch + map only; persistence (and "don't clobber local progress") lives in
 * [ReadingProgressRepository.seedFromServer].
 *
 * Phase 4 restructure (issue #126) — moved to commonMain; see [NativeProgressSync]'s doc
 * comment for the `@Inject`/`@Singleton` -> `:app`-hosted `@Provides` reasoning.
 */
class LibrarySeeder(
    private val grimmory: GrimmoryBrowseApi,
    private val bookOrbit: BookOrbitBrowseApi,
    private val komga: KomgaBrowseApi,
    /** issue #328 — Kavita's in-progress chapters come from its catalog source (shared caches). */
    private val kavita: KavitaCatalogSource,
    private val io: CoroutineDispatcher,
    /** issue #352 — Audiobookshelf's in-progress books come from its catalog source. */
    private val audiobookshelf: AudiobookshelfCatalogSource,
    /** Receives the cover shapes the server declares (cover URL -> width / height). */
    private val onCoverShapes: suspend (Map<String, Float>) -> Unit = {},
    /** issue #353 — Stump's books in progress come from its catalog source. */
    private val stump: StumpCatalogSource? = null,
    /** issue #511 — and Codex's from its own. */
    private val codex: CodexCatalogSource? = null,
    /** issue #354 — and Storyteller's from its own. */
    private val storyteller: StorytellerCatalogSource? = null,
) {
    /** Every in-progress book the server knows about, as progress rows ready to persist. */
    suspend fun inProgress(server: Server): List<ReadingProgress> =
        when (val result = inProgressResult(server)) {
            is Outcome.Success -> result.value
            is Outcome.Failure -> {
                Logger.w(TAG, "seed ${server.type} ${server.displayName} failed: ${result.error.message}")
                emptyList()
            }
        }

    /** Like [inProgress] but reports *why* it failed instead of swallowing it. */
    suspend fun inProgressResult(server: Server): Outcome<List<ReadingProgress>> = withContext(io) {
        try {
            Outcome.Success(
                when (server.type) {
                    ServerType.GRIMMORY -> grimmoryRows(server)
                    ServerType.BOOKORBIT -> bookOrbitRows(server)
                    ServerType.KOMGA -> komgaRows(server)
                    ServerType.KAVITA -> kavitaRows(server)
                    ServerType.AUDIOBOOKSHELF -> audiobookshelfRows(server)
                    ServerType.STUMP -> stumpRows(server)
                    ServerType.CODEX -> codexRows(server)
                    ServerType.STORYTELLER -> storytellerRows(server)
                    else -> emptyList()
                },
            )
        } catch (e: ResponseException) {
            val status = e.response.status.value
            Logger.w(TAG, "continue lists ${server.type} ${server.displayName}: HTTP $status")
            if (status == 401 || status == 403) {
                Outcome.Failure(DexxiconError.Unauthorized("HTTP $status"))
            } else {
                Outcome.Failure(DexxiconError.Unknown("HTTP $status", e))
            }
        } catch (e: IOException) {
            Logger.w(TAG, "continue lists ${server.type} ${server.displayName}: ${e.message}")
            Outcome.Failure(DexxiconError.Network(e.message ?: "Network error", cause = e))
        } catch (e: Exception) {
            // issue #283 — this surfaced only as Home's "didn't respond properly" banner, with
            // nothing in the log to say what the server actually sent.
            Logger.w(TAG, "continue lists ${server.type} ${server.displayName}: ${e::class.simpleName}: ${e.message}")
            Outcome.Failure(DexxiconError.Unknown(e.message, e))
        }
    }

    /**
     * issue #335 — what Grimmory's own web dashboard shows as "continue reading", through its
     * supported `/books/page` API: books in progress, most recently read first. Audiobooks
     * included, so one list covers Continue reading and Continue listening.
     */
    /** issue #327 — Komga's in-progress books, most recently read first. */
    private suspend fun komgaRows(server: Server): List<ReadingProgress> {
        val url = server.resolve("/api/v1/books/list?page=0&size=100&sort=readProgress.readDate,desc")
        val body = buildJsonObject { put("condition", KomgaCatalogSource.condition("readStatus", "IN_PROGRESS")) }
        return komga.bookList(url, body).content.map { book ->
            val pages = book.media.pagesCount
            ReadingProgress(
                serverId = server.id,
                bookId = book.id,
                percent = book.readProgress?.let { p ->
                    if (p.completed) 1.0 else if (pages > 0) pagePercent(p.page, pages) else null
                },
                title = book.title,
                author = book.metadata.authors.let { a ->
                    (a.filter { it.role.equals("writer", true) || it.role.equals("author", true) }.ifEmpty { a })
                        .map { it.name }.distinct().joinToString(", ").takeIf { it.isNotBlank() }
                },
                coverUrl = server.resolve("/api/v1/books/${book.id}/thumbnail"),
                format = KomgaCatalogSource.formatOf(book),
                digestUrl = server.resolve("/api/v1/books/${book.id}/file"),
                series = book.seriesTitle?.takeIf { it.isNotBlank() },
                seriesIndex = book.metadata.numberSort,
            )
        }
    }

    /** issue #328 — Kavita's chapters part-way through, in the series read most recently first. */
    private suspend fun kavitaRows(server: Server): List<ReadingProgress> =
        kavita.inProgress(server).map { (book, percent) ->
            ReadingProgress(
                serverId = server.id,
                bookId = book.id,
                percent = percent,
                title = book.title,
                author = book.authorLine.takeIf { it.isNotBlank() },
                coverUrl = book.coverUrl,
                format = book.format,
                digestUrl = server.resolve("/api/Download/chapter?chapterId=${book.id}"),
                series = book.series,
                seriesIndex = book.seriesIndex,
            )
        }

    /** issue #353 — Stump's "Keep reading", most recently read first. */
    private suspend fun stumpRows(server: Server): List<ReadingProgress> {
        val source = stump ?: return emptyList()
        return source.inProgress(server).map { (book, percent) ->
            ReadingProgress(
                serverId = server.id,
                bookId = book.id,
                percent = percent,
                title = book.title,
                author = book.authorLine.takeIf { it.isNotBlank() },
                coverUrl = book.coverUrl,
                format = book.format,
                digestUrl = server.resolve("/api/v2/media/${book.id}/file"),
                series = book.series,
                seriesIndex = book.seriesIndex,
            )
        }
    }

    /** issue #511 — Codex's comics part-way through, most recently read first. */
    private suspend fun codexRows(server: Server): List<ReadingProgress> {
        val source = codex ?: return emptyList()
        return source.inProgress(server).map { (book, percent, fileUrl) ->
            ReadingProgress(
                serverId = server.id,
                bookId = book.id,
                percent = percent,
                title = book.title,
                author = book.authorLine.takeIf { it.isNotBlank() },
                coverUrl = book.coverUrl,
                format = book.format,
                digestUrl = fileUrl,
                series = book.series,
                seriesIndex = book.seriesIndex,
            )
        }
    }

    /** issue #354 — Storyteller's books being read, most recently read first. */
    private suspend fun storytellerRows(server: Server): List<ReadingProgress> {
        val source = storyteller ?: return emptyList()
        return source.inProgress(server).map { (book, percent) ->
            ReadingProgress(
                serverId = server.id,
                bookId = book.id,
                percent = percent,
                title = book.title,
                author = book.authorLine.takeIf { it.isNotBlank() },
                coverUrl = book.coverUrl,
                format = book.format,
                series = book.series,
                seriesIndex = book.seriesIndex,
            )
        }
    }

    /** issue #352 — what Audiobookshelf's "Continue" shelves show, with when each was last used. */
    private suspend fun audiobookshelfRows(server: Server): List<ReadingProgress> =
        audiobookshelf.inProgress(server).map { (book, progress) ->
            val audio = book.format == ContentFormat.AUDIOBOOK
            val seconds = progress.currentTime ?: 0.0
            val duration = progress.duration ?: 0.0
            val percent = if (audio) {
                progress.progress?.takeIf { it > 0.0 } ?: if (duration > 0.0) seconds / duration else null
            } else {
                progress.ebookProgress
            }
            ReadingProgress(
                serverId = server.id,
                bookId = book.id,
                percent = percent?.coerceIn(0.0, 1.0),
                locator = if (audio) "{\"position\":${(seconds * 1000).toLong()}}" else null,
                updatedAt = progress.lastUpdate ?: 0L,
                title = book.title,
                author = book.authorLine.takeIf { it.isNotBlank() },
                coverUrl = book.coverUrl,
                format = book.format,
                digestUrl = if (audio) null else server.resolve("/api/items/${book.id}/ebook"),
                series = book.series,
                seriesIndex = book.seriesIndex,
            )
        }

    private suspend fun grimmoryRows(server: Server): List<ReadingProgress> {
        val url = URLBuilder(server.resolve("/api/v1/books/page")).apply {
            parameters.append("page", "0")
            parameters.append("size", "100")
            parameters.append("sort", "-lastReadTime")
            listOf("READING", "RE_READING", "PAUSED").forEach { parameters.append("facet", "read_status:$it") }
            // Grimmory 3.5.0 ANDs several values of one facet unless told otherwise.
            parameters.append("facet_logic", "or")
        }.buildString()
        return grimmory.booksPage(url).content.distinctBy { it.id }.mapNotNull { it.toProgress(server) }
    }

    private fun GrimmoryBook.toProgress(server: Server): ReadingProgress? {
        val name = metadata.title?.takeIf { it.isNotBlank() } ?: return null
        val format = formatOf(primaryFile?.bookType ?: primaryFile?.extension)
        val coverPath = if (format == ContentFormat.AUDIOBOOK) {
            "/api/v1/media/book/$id/audiobook-cover"
        } else {
            "/api/v1/media/book/$id/cover"
        }
        return ReadingProgress(
            serverId = server.id,
            bookId = id.toString(),
            percent = readPercent?.let { (it / 100.0).coerceIn(0.0, 1.0) },
            title = name,
            author = metadata.authors.joinToString(", ").takeIf { it.isNotBlank() },
            coverUrl = server.resolve(coverPath),
            format = format,
            digestUrl = server.resolve("/api/v1/books/$id/content"),
            series = metadata.seriesName?.takeIf { it.isNotBlank() },
            seriesIndex = metadata.seriesNumber,
        )
    }

    private suspend fun bookOrbitRows(server: Server): List<ReadingProgress> {
        val reading = bookOrbit.dashboardScroller(server.resolve("/api/v1/dashboard/scrollers/continue-reading?limit=50"))
        val listening = bookOrbit.dashboardScroller(server.resolve("/api/v1/dashboard/scrollers/continue-listening?limit=50"))
        runCatching {
            onCoverShapes(
                (reading + listening).flatMap { card ->
                    // issue #755 — a merged book's two covers: its text's and its audiobook's.
                    if (card.isMerged()) {
                        return@flatMap listOf(card.coverUrl(server) to 0.66f, card.audiobookCoverUrl(server) to 1f)
                    }
                    val shape = when (card.coverAspectRatio) {
                        null -> return@flatMap emptyList()
                        "1/1" -> 1f
                        else -> 0.66f
                    }
                    listOf(card.coverUrl(server) to shape)
                }.toMap(),
            )
        }
        // issue #755 — a book merged with its audiobook is two titles: Continue reading holds
        // its text, Continue listening its audiobook half.
        return (reading.map { it to false } + listening.map { it to it.isMerged() })
            .mapNotNull { (card, audiobookHalf) -> bookOrbitRow(server, card, audiobookHalf) }
            .distinctBy { it.bookId }
    }

    private fun bookOrbitRow(server: Server, card: BookOrbitBook, audiobookHalf: Boolean): ReadingProgress? {
        val name = card.title?.takeIf { it.isNotBlank() } ?: return null
        val file = when {
            audiobookHalf -> card.audioFile()
            card.isMerged() -> card.textFile()
            else -> card.files.firstOrNull { it.role.equals("primary", ignoreCase = true) } ?: card.files.firstOrNull()
        }
        val format = if (audiobookHalf) ContentFormat.AUDIOBOOK else formatOf(file?.format)
        // BookCard.readingProgress is the file's percentage on a 0–100 scale, same as
        // /books/files/{id}/progress. A merged book's is the text's or the audiobook's, whichever
        // moved last; the sync that follows asks each half for its own.
        val pct = card.readingProgress?.let { (it / 100.0).coerceIn(0.0, 1.0) }
        return ReadingProgress(
            serverId = server.id,
            bookId = if (audiobookHalf) AudiobookHalf.idOf(card.id.toString()) else card.id.toString(),
            percent = pct,
            title = name,
            author = card.authors.joinToString(", ").takeIf { it.isNotBlank() },
            coverUrl = if (audiobookHalf) card.audiobookCoverUrl(server) else card.coverUrl(server),
            format = format,
            digestUrl = file?.let { server.resolve("/api/v1/books/files/${it.id}/serve") },
            series = card.seriesName?.takeIf { it.isNotBlank() },
            seriesIndex = card.seriesIndex?.toDoubleOrNull(),
        )
    }

    private fun formatOf(raw: String?): ContentFormat = when (raw?.lowercase()) {
        "epub", "kepub" -> ContentFormat.EPUB
        "pdf" -> ContentFormat.PDF
        "cbx", "cbz", "cbr" -> ContentFormat.COMIC // cb7 deliberately excluded — issue #110
        "audiobook", "m4b", "mp3", "m4a", "opus", "ogg", "flac", "aac" -> ContentFormat.AUDIOBOOK
        "mobi", "prc" -> ContentFormat.MOBI
        "azw3", "azw" -> ContentFormat.AZW3
        "fb2" -> ContentFormat.FB2
        else -> ContentFormat.UNKNOWN
    }

    private companion object {
        const val TAG = "LibrarySeeder"
    }
}
