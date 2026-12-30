package net.dexxicon.reader.core.data

import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.bookmark.BookOrbitBookFiles
import net.dexxicon.reader.core.serverapi.bookmark.BookmarkApi

/**
 * issue #785 — BookOrbit 3.13.0 keeps PDF bookmarks as page bookmarks (a file and a zero-based
 * page), which its web reader lists in its Marks tab. Older BookOrbit servers, and every other
 * server, keep the app's own form: the Readium locator packed into `cfi`.
 *
 * Asks each server once per run of the app whether it has them (`pdf-page-bookmarks` in
 * `/api/v1/app-info`), and each book once which of its files is the PDF.
 */
internal class BookOrbitPageBookmarks(private val api: BookmarkApi) {
    private val lock = Mutex()
    private val supported = HashMap<String, Boolean>()
    private val files = HashMap<String, PdfFile?>()

    /** True when [server] is a BookOrbit server with page bookmarks. Unreachable: false, asked again next time. */
    suspend fun supported(server: Server): Boolean {
        if (server.type != ServerType.BOOKORBIT) return false
        lock.withLock { supported[server.id] }?.let { return it }
        val answer = try {
            FEATURE in api.bookOrbitFeatures(server.resolve("/api/v1/app-info")).features
        } catch (e: ResponseException) {
            // A server too old to have app-info is an answer; any other refusal is asked again.
            if (e.response.status.value != 404) return false
            false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return false
        }
        lock.withLock { supported[server.id] = answer }
        return answer
    }

    /** The PDF file of [bookId] on [server], or null when it has none or can't be asked now. */
    suspend fun pdfFile(server: Server, bookId: String): PdfFile? {
        val key = "${server.id}::$bookId"
        lock.withLock { if (key in files) return files[key] }
        val book = try {
            api.bookOrbitBookFiles(server.resolve("/api/v1/books/${FormatCopy.wholeId(bookId)}"))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
        val file = pdfFileOf(book)
        lock.withLock { files[key] = file }
        return file
    }

    companion object {
        const val FEATURE = "pdf-page-bookmarks"
    }
}

/** A book's PDF file on BookOrbit, and its page count when the server knows it. */
internal data class PdfFile(val id: Long, val pageCount: Int?)

/** The PDF among [book]'s files: the primary one when it's a PDF, else the first PDF. */
internal fun pdfFileOf(book: BookOrbitBookFiles): PdfFile? {
    val pdfs = book.files.filter { it.format?.trim()?.lowercase() == "pdf" }
    val file = pdfs.firstOrNull { it.role.equals("primary", ignoreCase = true) } ?: pdfs.firstOrNull() ?: return null
    return PdfFile(file.id, book.pageCount?.takeIf { it > 0 })
}

/** issue #932 — whether a bookmark was made in a PDF. */
internal fun isPdfLocator(locatorJson: String?): Boolean = locatorJson != null && runCatching {
    Json.parseToJsonElement(locatorJson).jsonObject["type"]?.jsonPrimitive?.contentOrNull == PDF_TYPE
}.getOrDefault(false)

/** The 1-based page a PDF bookmark's Readium locator points to; null for anything but a PDF page. */
internal fun pdfPageOf(locatorJson: String): Int? = runCatching {
    val locator = Json.parseToJsonElement(locatorJson).jsonObject
    if (locator["type"]?.jsonPrimitive?.contentOrNull != PDF_TYPE) return null
    locator["locations"]?.jsonObject?.get("position")?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }
}.getOrNull()

/**
 * The locator for a page bookmark made in BookOrbit's web reader, at zero-based [pageIndex]: the
 * same page-only form the app builds from a server's page (href "sync"), which both PDF readers
 * open at its `position`.
 */
internal fun pageBookmarkLocator(pageIndex: Int, pageCount: Int?): String = buildJsonObject {
    put("href", "sync")
    put("type", PDF_TYPE)
    put(
        "locations",
        buildJsonObject {
            put("position", pageIndex + 1)
            put("totalProgression", pageBookmarkProgression(pageIndex, pageCount))
        },
    )
}.toString()

/** Where page [pageIndex] sits in the book, for ordering the list; a guess when the page count isn't known. */
internal fun pageBookmarkProgression(pageIndex: Int, pageCount: Int?): Double =
    if (pageCount != null && pageCount > 0) (pageIndex.toDouble() / pageCount).coerceIn(0.0, 1.0) else 0.0

/** "Page n" for a page bookmark without a title of its own. */
internal fun pageBookmarkTitle(title: String?, pageIndex: Int): String =
    title?.takeIf { it.isNotBlank() } ?: "Page ${pageIndex + 1}"

private const val PDF_TYPE = "application/pdf"
