package net.dexxicon.reader.shared.catalog

import net.dexxicon.reader.core.model.CatalogFolderLink

/** issue #543 — one step of the path into a catalog's folders; the root's [url] is null. */
data class FolderCrumb(val url: String?, val title: String)

/**
 * issue #543 — where the folder view is in a catalog: the root first, then each folder opened
 * from the one before. Back goes up one step; the breadcrumb jumps straight to any step.
 */
data class FolderTrail(val crumbs: List<FolderCrumb> = listOf(ROOT)) {
    val current: FolderCrumb get() = crumbs.last()

    /** How many folders down from the root: 0 at the root. */
    val depth: Int get() = crumbs.size - 1

    fun open(link: CatalogFolderLink): FolderTrail = FolderTrail(crumbs + FolderCrumb(link.url, link.title))

    /** One folder up, or null at the root (back then leaves the screen). */
    fun up(): FolderTrail? = if (depth == 0) null else FolderTrail(crumbs.dropLast(1))

    /** Back to the step at [index] in [crumbs]; out of range stays put. */
    fun upTo(index: Int): FolderTrail =
        if (index !in crumbs.indices) this else FolderTrail(crumbs.take(index + 1))

    companion object {
        /** The root's title is the server's name, which the screen shows in its place. */
        val ROOT = FolderCrumb(url = null, title = "")
    }
}

/**
 * issue #543 — the line above a folder's contents: what it holds, "50+" when its books page
 * further ("9 folders", "6 books", "3 folders · 50+ books").
 */
internal fun folderCountText(folders: Int, books: Int, moreBooks: Boolean): String {
    val parts = buildList {
        if (folders > 0) add(if (folders == 1) "1 folder" else "$folders folders")
        if (books > 0) add(
            when {
                moreBooks -> "$books+ books"
                books == 1 -> "1 book"
                else -> "$books books"
            },
        )
    }
    return parts.joinToString(" · ").ifEmpty { "Empty folder" }
}
