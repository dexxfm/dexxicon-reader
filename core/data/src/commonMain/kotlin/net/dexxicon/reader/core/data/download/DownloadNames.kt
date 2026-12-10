package net.dexxicon.reader.core.data.download

/**
 * issue #679 — the name a download is saved under in `library/{serverId}/`. A book id can be a
 * path (a WebDAV book's id is `Audio/Paper Moons.m4b`), and a `/` in a file name points into a
 * folder that was never made, so the download failed with "No such file or directory".
 *
 * An id that is already a plain name is kept as it is, so books downloaded before this keep
 * their names. Otherwise every character that isn't a letter, digit, `.`, `-` or `_` becomes
 * `_`, and a short hash of the whole id is added so that `a/b` and `a_b` can't share a file.
 */
internal fun downloadFileStem(bookId: String): String {
    if (bookId.isNotEmpty() && bookId.all(::isPlain) && bookId != "." && bookId != "..") return bookId
    val cleaned = bookId.map { if (isPlain(it)) it else '_' }.joinToString("").takeLast(MAX_STEM)
    return "${cleaned}_${fnv1a(bookId)}"
}

private fun isPlain(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '.' || c == '-' || c == '_'

/** 32-bit FNV-1a over the id's UTF-8 bytes, as 8 hex digits: stable across platforms. */
private fun fnv1a(text: String): String {
    var hash = 0x811c9dc5.toInt()
    for (b in text.encodeToByteArray()) {
        hash = (hash xor (b.toInt() and 0xff)) * 0x01000193
    }
    return hash.toUInt().toString(16).padStart(8, '0')
}

/** Keeps a long path's name well under file-system limits; the hash keeps it unique. */
private const val MAX_STEM = 80
