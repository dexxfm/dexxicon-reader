package net.dexxicon.reader.core.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.dexxicon.reader.core.model.ReadingProgress

/**
 * issue #822 — Peek: a book read without tracking. Its page's Track / Peek switch puts it on Peek
 * ([choose]), and the choice stays with the book until it's switched back. While a book is on
 * Peek, the place a reader or the player saves isn't written or sent ([keepsBack] keeps the
 * latest one here instead), so there's no new place, no server progress, no Continue reading
 * entry, and nothing for Hardcover, MyAnimeList or AniList to send. Reading sessions and
 * Readwise ask [isPeeking] themselves. Bookmarks, highlights and notes are saved as usual.
 *
 * [chosen] is the stored set of "serverId::bookId" keys; [store] changes it. One instance per
 * process: Android's reader screens get the app container's through Hilt, so the place kept
 * back here is the one the reader's Track button saves.
 */
class PeekBooks(
    private val chosen: Flow<Set<String>>,
    private val store: suspend (books: Collection<String>, peek: Boolean) -> Unit,
) {
    private val lock = Mutex()
    private val kept = mutableMapOf<String, ReadingProgress>()

    /** Whether [serverId]/[bookId] is on Peek, as it changes. */
    fun observe(serverId: String, bookId: String): Flow<Boolean> =
        chosen.map { key(serverId, bookId) in it }.distinctUntilChanged()

    suspend fun isPeeking(serverId: String, bookId: String): Boolean = isPeeking(key(serverId, bookId))

    /** [key] is "serverId::bookId", as [ReadingProgress.key]. */
    suspend fun isPeeking(key: String): Boolean = key in chosen.first()

    /**
     * The book's page: puts every copy in [books] on Peek, or back on Track. Going back to Track
     * here (no reader open) leaves the saved place as it was: what was read while peeking is dropped.
     */
    suspend fun choose(books: Collection<Pair<String, String>>, peek: Boolean) {
        val keys = books.map { (serverId, bookId) -> key(serverId, bookId) }
        lock.withLock {
            store(keys, peek)
            if (!peek) keys.forEach { kept.remove(it) }
        }
    }

    /**
     * A reader saving [progress]: true when its book is on Peek, and the place is then kept here
     * (merged into what was kept before, as the saved row would merge it) rather than saved.
     */
    suspend fun keepsBack(progress: ReadingProgress): Boolean = lock.withLock {
        if (!isPeeking(progress.key)) return@withLock false
        kept[progress.key] = keptMerge(kept[progress.key], progress)
        true
    }

    /** The latest place a reader tried to save while peeking, or null when it hasn't moved. */
    suspend fun kept(serverId: String, bookId: String): ReadingProgress? = lock.withLock { kept[key(serverId, bookId)] }

    /**
     * The reader's Track button: the book goes back on Track, and the place kept while peeking is
     * returned for the caller to save (Track from here), or dropped (Go back). Saving it is left to
     * the caller so it goes through the save path of that reader, now that it isn't peeking.
     */
    suspend fun track(serverId: String, bookId: String): ReadingProgress? = lock.withLock {
        val key = key(serverId, bookId)
        store(listOf(key), false)
        kept.remove(key)
    }

    companion object {
        fun key(serverId: String, bookId: String) = "$serverId::$bookId"
    }
}

/**
 * issue #822 — [newer] over [older], field by field as [mergedRow] merges a save into the saved
 * row: a field [newer] leaves null keeps [older]'s, and a newer position brings its own EPUB CFI.
 */
fun keptMerge(older: ReadingProgress?, newer: ReadingProgress): ReadingProgress {
    if (older == null) return newer
    val savesPosition = newer.percent != null || newer.locator != null
    return newer.copy(
        percent = newer.percent ?: older.percent,
        locator = newer.locator ?: older.locator,
        title = newer.title ?: older.title,
        author = newer.author ?: older.author,
        coverUrl = newer.coverUrl ?: older.coverUrl,
        format = newer.format ?: older.format,
        digestUrl = newer.digestUrl ?: older.digestUrl,
        series = newer.series ?: older.series,
        seriesIndex = newer.seriesIndex ?: older.seriesIndex,
        hiddenAtPercent = newer.hiddenAtPercent ?: older.hiddenAtPercent,
        epubCfi = if (savesPosition) newer.epubCfi else older.epubCfi,
    )
}
