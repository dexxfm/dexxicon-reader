package net.dexxicon.reader.core.serverapi.webdav

import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.put
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.content.TextContent
import io.ktor.utils.io.readAvailable

/**
 * issue #616 — a WebDAV folder (Nextcloud, ownCloud, Apache `mod_dav`, a NAS…), read with the
 * three requests every WebDAV server answers:
 *
 *   PROPFIND (Depth: 1)   a folder's files and folders, with sizes, dates and ETags
 *   GET (Range: bytes=)   part of a file: a book's details are read from inside it this way
 *   PUT                   only for the small progress file beside a book; books are never written
 *
 * Every URL here is absolute and already encoded (see [WebDavPaths]). [authorization], where
 * given, is sent as is: Add server tests an account before it's saved, when the app's own
 * sign-in plugin doesn't know the address yet. Once saved, that plugin signs every request.
 *
 * Traps:
 *  - Nextcloud and ownCloud refuse `Depth: infinity`, so a library is walked a folder at a time.
 *  - A PROPFIND answer lists the folder itself first, and `href`s may be absolute URLs or paths,
 *    encoded however the server likes (`%20` or `+`-free, upper or lower case hex).
 *  - Some servers ignore `Range` and send the whole file with a 200: only the part asked for is
 *    kept, and the rest isn't read.
 */
class WebDavClient(private val client: HttpClient) {

    /** One level of [folderUrl] (which should end with `/`): what's in it, not itself. */
    suspend fun list(folderUrl: String, authorization: String? = null): List<WebDavEntry> {
        val body = propfind(folderUrl, depth = "1", authorization)
        val self = WebDavPaths.pathOf(folderUrl).trimEnd('/')
        return WebDavXml.parseMultistatus(body, folderUrl).filter { it.urlPath.trimEnd('/') != self }
    }

    /** [url] itself (a file or a folder), or null if it isn't there. */
    suspend fun stat(url: String, authorization: String? = null): WebDavEntry? = try {
        WebDavXml.parseMultistatus(propfind(url, depth = "0", authorization), url).firstOrNull()
    } catch (e: ResponseException) {
        if (e.response.status == HttpStatusCode.NotFound) null else throw e
    }

    private suspend fun propfind(url: String, depth: String, authorization: String?): String =
        client.request(url) {
            method = PROPFIND
            header("Depth", depth)
            header(HttpHeaders.Accept, "application/xml, text/xml")
            authorization?.let { header(HttpHeaders.Authorization, it) }
            setBody(TextContent(PROPFIND_BODY, ContentType.Application.Xml))
        }.bodyAsText()

    /**
     * [length] bytes of [url] from [offset] (fewer at the end of the file). A server that ignores
     * the range sends the whole file: it's read only as far as needed.
     */
    suspend fun readRange(url: String, offset: Long, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        return client.prepareGet(url) {
            header(HttpHeaders.Range, "bytes=$offset-${offset + length - 1}")
            header(HttpHeaders.Accept, "*/*")
        }.execute { response ->
            if (response.status == HttpStatusCode.PartialContent) return@execute response.readRawBytes()
            // A plain 200: the whole file. Skip to the offset, keep what was asked for, stop.
            val channel = response.bodyAsChannel()
            val out = ByteArray(length)
            var skipped = 0L
            var filled = 0
            val buffer = ByteArray(64 * 1024)
            while (filled < length) {
                val read = channel.readAvailable(buffer, 0, buffer.size)
                if (read < 0) break
                var from = 0
                if (skipped < offset) {
                    val skip = minOf(offset - skipped, read.toLong()).toInt()
                    skipped += skip
                    from = skip
                }
                val take = minOf(read - from, length - filled)
                if (take > 0) {
                    buffer.copyInto(out, filled, from, from + take)
                    filled += take
                }
            }
            if (filled == length) out else out.copyOf(filled)
        }
    }

    /** A small file whole, with its ETag; null if it isn't there. */
    suspend fun readFile(url: String): WebDavFile? = try {
        val response = client.get(url) { header(HttpHeaders.Accept, "*/*") }
        WebDavFile(response.readRawBytes(), response.headers[HttpHeaders.ETag])
    } catch (e: ResponseException) {
        if (e.response.status == HttpStatusCode.NotFound) null else throw e
    }

    /**
     * Writes [bytes] to [url]. [ifMatch] (the ETag it was read with) or [ifNoneMatch] (it wasn't
     * there) make it fail with [WebDavConflict] when another device wrote it in between.
     */
    suspend fun writeFile(
        url: String,
        bytes: ByteArray,
        contentType: ContentType = ContentType.Application.Json,
        ifMatch: String? = null,
        ifNoneMatch: Boolean = false,
    ) {
        try {
            client.put(url) {
                ifMatch?.let { header(HttpHeaders.IfMatch, it) }
                if (ifMatch == null && ifNoneMatch) header(HttpHeaders.IfNoneMatch, "*")
                setBody(ByteArrayContent(bytes, contentType))
            }
        } catch (e: ResponseException) {
            if (e.response.status == HttpStatusCode.PreconditionFailed) throw WebDavConflict()
            throw e
        }
    }

    companion object {
        val PROPFIND = HttpMethod("PROPFIND")

        /** Only the properties used: the default `allprop` can be slow on big folders. */
        internal const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/><d:getetag/><d:getcontenttype/></d:prop></d:propfind>"""
    }
}

/** A file read whole, and the ETag it came with. */
class WebDavFile(val bytes: ByteArray, val etag: String?)

/** Another device wrote the file between this one's read and write. */
class WebDavConflict : Exception("The file changed on the server")

/** One file or folder in a PROPFIND answer. */
data class WebDavEntry(
    /** Absolute URL, as the server encoded it. */
    val url: String,
    /** [url]'s path, still encoded. */
    val urlPath: String,
    /** The last path segment, decoded: the file's or folder's own name. */
    val name: String,
    val isFolder: Boolean,
    val size: Long? = null,
    val modifiedMillis: Long? = null,
    val etag: String? = null,
    val contentType: String? = null,
)
