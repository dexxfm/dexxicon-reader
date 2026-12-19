package net.dexxicon.reader.shared.library

import net.dexxicon.reader.core.model.Download
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.Server

/*
 * issue #448 — while no server can be reached, the main Library's Books tab lists the books
 * downloaded on this device under a note saying which server couldn't be reached. These are
 * [LibraryState]'s steps into, through and out of that, kept apart so they can be tested.
 */

/** Showing downloaded books in place of the servers' list. */
internal val LibraryUiState.showsDownloads: Boolean
    get() = offline && scope == LibraryScope.All

/** A new search, type or sort: offline, the downloaded books stay up (narrowed by
 *  [withDownloads]) while the servers are asked again; otherwise the list empties to a spinner. */
internal fun LibraryUiState.reloading(): LibraryUiState =
    if (showsDownloads) {
        copy(refreshing = true, endReached = true)
    } else {
        copy(loading = true, error = null, books = emptyList(), endReached = false, offline = false)
    }

/** Pull to refresh or Try again — offline, the note stays up until a server answers. */
internal fun LibraryUiState.refreshing(): LibraryUiState =
    copy(refreshing = true, error = if (offline) error else null, endReached = offline)

/** The downloaded books for the current search, type and sort, if they're what's showing. */
internal fun LibraryUiState.withDownloads(
    downloads: List<Download>,
    servers: List<Server>,
    /** issue #832 — see [downloadedLibraryBooks]. */
    finishedHere: Set<String> = emptySet(),
): LibraryUiState =
    if (showsDownloads) copy(books = downloadedLibraryBooks(downloads, servers, this, finishedHere)) else this

/** Every server failed with [message]. The first page of the main Books tab falls back to the
 *  downloaded books when there are any; anything else keeps the error pane. */
internal fun LibraryUiState.failed(
    message: String,
    firstPage: Boolean,
    downloads: List<Download>,
    servers: List<Server>,
    finishedHere: Set<String> = emptySet(),
): LibraryUiState {
    val base = copy(loading = false, loadingMore = false, refreshing = false, error = message)
    val fallback = firstPage && scope == LibraryScope.All && downloads.any { it.status == DownloadStatus.DONE }
    if (!fallback) return base.copy(offline = false, books = if (offline) emptyList() else books)
    return base.copy(
        offline = true,
        books = downloadedLibraryBooks(downloads, servers, this, finishedHere),
        endReached = true,
        facets = emptyList(),
        appSortApplies = true,
    )
}
