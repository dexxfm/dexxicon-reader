package net.dexxicon.reader.core.serverapi.webdav

import net.dexxicon.reader.core.serverapi.opds.XmlTree
import net.dexxicon.reader.core.serverapi.opds.resolveUrl

/**
 * issue #616 — a PROPFIND `207 Multi-Status` answer, read by local names: servers spell the
 * `DAV:` namespace's prefix as they like (`d:`, `D:`, `lp1:`, or none).
 */
internal object WebDavXml {

    fun parseMultistatus(xml: String, requestUrl: String): List<WebDavEntry> {
        val root = runCatching { XmlTree.parse(xml) }.getOrNull()?.takeIf { it.name == "multistatus" }
            ?: throw NotWebDavException()
        return root.all("response").mapNotNull { response ->
            val href = response.child("href")?.deepText?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            // A property the server hasn't got comes back under its own 404 propstat.
            val props = response.all("propstat")
                .filter { ps -> ps.child("status")?.deepText?.contains(" 200") ?: true }
                .mapNotNull { it.child("prop") }
            fun prop(name: String) = props.firstNotNullOfOrNull { it.child(name) }
            val isFolder = prop("resourcetype")?.child("collection") != null
            val url = resolveUrl(requestUrl, href)
            val urlPath = WebDavPaths.pathOf(url)
            WebDavEntry(
                url = url,
                urlPath = urlPath,
                name = WebDavPaths.decode(urlPath.trimEnd('/').substringAfterLast('/')),
                isFolder = isFolder,
                size = prop("getcontentlength")?.deepText?.trim()?.toLongOrNull(),
                modifiedMillis = prop("getlastmodified")?.deepText?.trim()?.let(HttpDate::parse),
                etag = prop("getetag")?.deepText?.trim()?.takeIf { it.isNotEmpty() },
                contentType = prop("getcontenttype")?.deepText?.trim()?.substringBefore(';')?.takeIf { it.isNotEmpty() },
            )
        }
    }
}

/** The address answered, but not with a WebDAV listing (a web page, say). */
class NotWebDavException : Exception("Not a WebDAV folder")

/** RFC 1123 dates (`Tue, 03 Nov 2026 10:15:00 GMT`), as `getlastmodified` gives them. */
object HttpDate {
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val PATTERN = Regex("""(\d{1,2})[ -]([A-Za-z]{3})[ -](\d{2,4}) (\d{2}):(\d{2}):(\d{2})""")

    /** Epoch millis, or null when [text] isn't such a date. */
    fun parse(text: String): Long? {
        val m = PATTERN.find(text) ?: return null
        val (d, mon, y, hh, mm, ss) = m.destructured
        val month = MONTHS.indexOf(mon.lowercase()) + 1
        if (month == 0) return null
        var year = y.toInt()
        if (year < 100) year += if (year < 70) 2000 else 1900
        val days = daysFromCivil(year, month, d.toInt())
        return ((days * 86_400L) + hh.toLong() * 3600 + mm.toLong() * 60 + ss.toLong()) * 1000
    }

    /** Days since 1970-01-01 (Howard Hinnant's algorithm). */
    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = (month + 9) % 12
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097L + doe - 719_468L
    }
}
