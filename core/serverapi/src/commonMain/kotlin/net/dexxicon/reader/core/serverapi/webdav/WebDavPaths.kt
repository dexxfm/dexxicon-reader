package net.dexxicon.reader.core.serverapi.webdav

/**
 * issue #616 — between a WebDAV server's address, the app's paths (decoded, `/`-separated, under
 * the address: `Books/Classics/Middlemarch.epub`) and the URLs actually requested.
 *
 * A path's segments are percent-encoded except for RFC 3986's unreserved characters, so a space
 * is `%20`, `é` is `%C3%A9`, and `#`, `?`, `%` and `+` in a file name stay part of the name.
 */
object WebDavPaths {

    /** The URL of [path] under [baseUrl]; a folder's ends with `/`. The root is [baseUrl] + `/`. */
    fun url(baseUrl: String, path: String, folder: Boolean = false): String {
        val base = baseUrl.trimEnd('/')
        val segments = split(path)
        if (segments.isEmpty()) return "$base/"
        return base + "/" + segments.joinToString("/") { encodeSegment(it) } + if (folder) "/" else ""
    }

    /**
     * The app's path for [href] (absolute or root-relative, as a PROPFIND answer gives it) under
     * [baseUrl], or null when it isn't under it.
     */
    fun relative(baseUrl: String, href: String): String? {
        val basePath = decode(pathOf(baseUrl)).trimEnd('/')
        val path = decode(pathOf(href)).trimEnd('/')
        if (path == basePath) return ""
        if (!path.startsWith("$basePath/")) return null
        return path.removePrefix("$basePath/").trim('/')
    }

    /** [url]'s path, still encoded: everything after the host, before any query. */
    fun pathOf(url: String): String {
        val afterScheme = if ("://" in url) url.substringAfter("://").let { "/" + it.substringAfter('/', "") } else url
        return afterScheme.substringBefore('?').substringBefore('#').ifEmpty { "/" }
    }

    /** The segments of an app path, ignoring stray slashes. */
    fun split(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }

    /** The last segment of an app path: a file's or folder's name. */
    fun name(path: String): String = split(path).lastOrNull().orEmpty()

    /** The folder an app path is in ("" for the root). */
    fun parent(path: String): String = split(path).dropLast(1).joinToString("/")

    /** [child] joined under [parent]. */
    fun join(parent: String, child: String): String = (split(parent) + split(child)).joinToString("/")

    fun encodeSegment(segment: String): String = buildString {
        for (byte in segment.encodeToByteArray()) {
            val c = (byte.toInt() and 0xFF)
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~') {
                append(ch)
            } else {
                append('%')
                append(HEX[c shr 4])
                append(HEX[c and 0x0F])
            }
        }
    }

    /** Percent-decoding as UTF-8. A `%` not followed by two hex digits is kept as is; `+` stays `+`. */
    fun decode(text: String): String {
        if ('%' !in text) return text
        val out = ArrayList<Byte>(text.length)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '%' && i + 2 < text.length && hex(text[i + 1]) >= 0 && hex(text[i + 2]) >= 0) {
                out.add(((hex(text[i + 1]) shl 4) or hex(text[i + 2])).toByte())
                i += 3
            } else {
                ch.toString().encodeToByteArray().forEach { out.add(it) }
                i++
            }
        }
        return out.toByteArray().decodeToString()
    }

    private fun hex(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private const val HEX = "0123456789ABCDEF"
}
