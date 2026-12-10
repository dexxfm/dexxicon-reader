package net.dexxicon.reader.feature.reader.comic.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.compose.runtime.collectAsState
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import kotlinx.coroutines.flow.StateFlow
import net.dexxicon.reader.core.data.series.IssueRef
import net.dexxicon.reader.shared.seriesstream.StreamNotice
import kotlinx.serialization.Serializable
import net.dexxicon.reader.feature.reader.comic.ComicReaderScreen

@Serializable
data class ComicReaderRoute(val serverId: String, val bookId: String)

fun NavController.navigateToComicReader(serverId: String, bookId: String) =
    navigate(ComicReaderRoute(serverId, bookId))

/**
 * [onExit] is the fallback for when there's nothing left in [navController]'s own back stack
 * to pop — the case since Phase 4 Stage I (issue #146), when this became `ReaderActivity`'s
 * *sole* destination rather than one stop in a bigger app-wide NavHost. `popBackStack()`
 * alone silently no-ops there (issue #155): the hardware/gesture back button still worked
 * (Android's own dispatcher falls through to finishing the Activity when the NavHost has
 * nothing to pop), but the in-screen back arrow did nothing at all.
 */
fun NavGraphBuilder.comicReaderSection(
    navController: NavController,
    onExit: () -> Unit,
    onFinished: (() -> Unit)? = null,
    /** issue #656 — the last page reached: the comic of that many pages is finished (marked Read). */
    onLastPage: ((pageCount: Int) -> Unit)? = null,
    /** issue #612 — Continue directly's message, and what Undo and its going away do. */
    notices: StateFlow<StreamNotice?>? = null,
    onNoticeUndo: () -> Unit = {},
    onNoticeDone: () -> Unit = {},
) {
    composable<ComicReaderRoute> { entry ->
        val route = entry.toRoute<ComicReaderRoute>()
        val notice = notices?.collectAsState()?.value?.takeIf { it.over == IssueRef(route.serverId, route.bookId) }
        ComicReaderScreen(
            onBack = { if (!navController.popBackStack()) onExit() },
            onFinished = onFinished,
            onLastPage = onLastPage,
            notice = notice?.text,
            onNoticeUndo = onNoticeUndo,
            onNoticeDone = onNoticeDone,
        )
    }
}
