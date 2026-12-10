package net.dexxicon.reader.core.data.webdav

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.dexxicon.reader.core.data.sync.NativeProgress
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.serverapi.webdav.WebDavPaths

/**
 * issue #616 — where a WebDAV book stands, in a small JSON file beside it on the server, so every
 * device running the app picks up the place. For `Books/Middlemarch.epub` it's
 * `Books/.Middlemarch.epub.dexxicon.json` (a dot-file, so file browsers hide it):
 *
 * ```json
 * {
 *   "format": "dexxicon-progress", "version": 1, "book": "Middlemarch.epub",
 *   "position": { "percent": 0.12, "locator": "{…Readium locator…}", "updatedAt": 1765300000000 },
 *   "status": { "value": "read", "updatedAt": 1765300000000 },
 *   "highlights": [ { "id": "…", "locator": "…", "text": "…", "color": "YELLOW", "updatedAt": …, "deleted": false } ],
 *   "bookmarks": [ { "id": "…", "locator": "…", "title": "…", "updatedAt": … } ]
 * }
 * ```
 *
 * Merging two copies (see [merge]) never loses a write: the newer position and status win, and
 * highlights and bookmarks are joined by id, the newer copy of each winning; a deleted one stays
 * as a marker (`deleted: true`) so the deletion reaches the other devices, for [TOMBSTONE_DAYS].
 */
@Serializable
data class WebDavProgressFile(
    val format: String = FORMAT,
    val version: Int = 1,
    /** The book's file name, for whoever opens the file by hand. */
    val book: String? = null,
    val position: Position? = null,
    val status: Status? = null,
    val highlights: List<Highlight> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
) {
    @Serializable
    data class Position(
        /** 0.0–1.0 */
        val percent: Double,
        /** EPUB: the reader's Readium locator, as JSON. */
        val locator: String? = null,
        /** PDF and comics: the page, from 1. */
        val page: Int? = null,
        /** Audiobooks: the place, in milliseconds. */
        val positionMs: Long? = null,
        val updatedAt: Long,
    )

    @Serializable
    data class Status(
        /** `read` or `unread`. */
        val value: String,
        val updatedAt: Long,
    )

    @Serializable
    data class Highlight(
        val id: String,
        val locator: String,
        val progression: Double = 0.0,
        val text: String = "",
        val note: String? = null,
        val color: String = "YELLOW",
        val style: String = "highlight",
        val chapterTitle: String? = null,
        val createdAt: Long = 0,
        val updatedAt: Long = 0,
        val deleted: Boolean = false,
    )

    @Serializable
    data class Bookmark(
        val id: String,
        val locator: String,
        val progression: Double = 0.0,
        val title: String = "",
        val createdAt: Long = 0,
        val updatedAt: Long = 0,
        val deleted: Boolean = false,
    )

    fun encode(): ByteArray = json.encodeToString(serializer(), this).encodeToByteArray()

    companion object {
        const val FORMAT = "dexxicon-progress"
        const val TOMBSTONE_DAYS = 180L
        const val SUFFIX = ".dexxicon.json"

        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = false; explicitNulls = false }

        /** The file's contents, or null when they aren't a progress file this app can read. */
        fun decode(bytes: ByteArray): WebDavProgressFile? =
            runCatching { json.decodeFromString(serializer(), bytes.decodeToString()) }.getOrNull()
                ?.takeIf { it.format == FORMAT }

        /** The progress file's path for the book at [bookPath]: a dot-file in the same folder. */
        fun pathFor(bookPath: String): String =
            WebDavPaths.join(WebDavPaths.parent(bookPath), "." + WebDavPaths.name(bookPath) + SUFFIX)

        /**
         * [ours] and [theirs] as one: the newer [position] and [status], highlights and bookmarks
         * joined by id with the newer copy of each, and deletion markers older than
         * [TOMBSTONE_DAYS] dropped. With equal times, [ours] wins.
         */
        fun merge(ours: WebDavProgressFile, theirs: WebDavProgressFile?, now: Long): WebDavProgressFile {
            if (theirs == null) return ours.prune(now)
            return WebDavProgressFile(
                book = ours.book ?: theirs.book,
                position = newer(ours.position, theirs.position) { it.updatedAt },
                status = newer(ours.status, theirs.status) { it.updatedAt },
                highlights = joinById(ours.highlights, theirs.highlights, { it.id }, { it.updatedAt }),
                bookmarks = joinById(ours.bookmarks, theirs.bookmarks, { it.id }, { maxOf(it.updatedAt, it.createdAt) }),
            ).prune(now)
        }

        /**
         * [ours], with a place or status that only differs from [theirs] by its time taken as
         * theirs: saving the same place again isn't a change worth writing.
         */
        fun settle(ours: WebDavProgressFile, theirs: WebDavProgressFile?): WebDavProgressFile {
            if (theirs == null) return ours
            // Only while theirs is the one that counts: a status newer than the place overrides
            // it (and the other way round), so re-saving the older of the two is a real change.
            val position = theirs.position?.takeIf { t ->
                ours.position?.let { it.copy(updatedAt = t.updatedAt) == t } == true &&
                    (theirs.status == null || t.updatedAt >= theirs.status.updatedAt)
            }
            val status = theirs.status?.takeIf { t ->
                ours.status?.value == t.value && (theirs.position == null || t.updatedAt >= theirs.position.updatedAt)
            }
            return ours.copy(position = position ?: ours.position, status = status ?: ours.status)
        }

        private fun <T> newer(a: T?, b: T?, time: (T) -> Long): T? = when {
            a == null -> b
            b == null -> a
            time(b) > time(a) -> b
            else -> a
        }

        private fun <T> joinById(ours: List<T>, theirs: List<T>, id: (T) -> String, time: (T) -> Long): List<T> {
            val byId = LinkedHashMap<String, T>()
            theirs.forEach { byId[id(it)] = it }
            ours.forEach { mine -> byId[id(mine)] = newer(mine, byId[id(mine)], time)!! }
            return byId.values.toList()
        }

        private fun WebDavProgressFile.prune(now: Long): WebDavProgressFile {
            val cutoff = now - TOMBSTONE_DAYS * 24 * 60 * 60 * 1000
            return copy(
                highlights = highlights.filterNot { it.deleted && it.updatedAt < cutoff },
                bookmarks = bookmarks.filterNot { it.deleted && maxOf(it.updatedAt, it.createdAt) < cutoff },
            )
        }
    }
}

/**
 * issue #616 — where the file puts the book, as the sync code takes it: a "read" or "unread"
 * status newer than the position wins (the start, or the whole book); otherwise the position.
 */
fun WebDavProgressFile.toNativeProgress(format: ContentFormat): NativeProgress? {
    val pos = position
    status?.takeIf { pos == null || it.updatedAt >= pos.updatedAt }?.let { st ->
        when (st.value) {
            STATUS_READ -> return NativeProgress(1.0, updatedAtMillis = st.updatedAt)
            STATUS_UNREAD -> return NativeProgress(0.0, positionMs = 0L.takeIf { format == ContentFormat.AUDIOBOOK }, updatedAtMillis = st.updatedAt)
        }
    }
    pos ?: return null
    return NativeProgress(
        percent = pos.percent.coerceIn(0.0, 1.0),
        positionMs = pos.positionMs,
        page = pos.page?.takeIf { format == ContentFormat.PDF || format == ContentFormat.COMIC },
        updatedAtMillis = pos.updatedAt,
        locator = pos.locator?.takeIf { format == ContentFormat.EPUB },
    )
}

/** The position to write for the reader's [percent] and [position] (a locator, or a page from 1). */
fun webDavPosition(format: ContentFormat, percent: Double, positionMs: Long?, position: String?, now: Long) =
    WebDavProgressFile.Position(
        percent = percent.coerceIn(0.0, 1.0),
        locator = position?.takeIf { format == ContentFormat.EPUB && it.trimStart().startsWith("{") },
        page = position?.toIntOrNull()?.takeIf { format == ContentFormat.PDF || format == ContentFormat.COMIC },
        positionMs = positionMs?.takeIf { format == ContentFormat.AUDIOBOOK },
        updatedAt = now,
    )

/** The file's status value for [status]; null for the ones a WebDAV book doesn't keep. */
fun webDavStatus(status: ReadingStatus): String? = when (status) {
    ReadingStatus.READ -> STATUS_READ
    ReadingStatus.UNREAD -> STATUS_UNREAD
    else -> null
}

/** The status in the file, as the app's. */
fun WebDavProgressFile.readingStatus(): ReadingStatus? {
    val st = status ?: return null
    if (position != null && position.updatedAt > st.updatedAt) return null
    return when (st.value) {
        STATUS_READ -> ReadingStatus.READ
        STATUS_UNREAD -> ReadingStatus.UNREAD
        else -> null
    }
}

private const val STATUS_READ = "read"
private const val STATUS_UNREAD = "unread"
