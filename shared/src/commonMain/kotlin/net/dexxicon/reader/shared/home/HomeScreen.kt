package net.dexxicon.reader.shared.home

import androidx.compose.runtime.Composable
import net.dexxicon.reader.shared.OnOpenReader
import net.dexxicon.reader.core.model.BookGroup
import net.dexxicon.reader.core.model.HomeSection

/**
 * Phase 4 Stage C (issue #130) — thin platform entry point: [HomeState] + [HomeContent] hold
 * the real logic and render, shared with native's identical wrapper
 * (`feature/library/LibraryScreen.kt`). Constructed once per screen instance — unlike
 * [net.dexxicon.reader.shared.catalog.BookDetailScreen], there's no per-item key to `remember`
 * against.
 */
@Composable
fun HomeScreen(
    state: HomeState,
    onOpenBook: (serverId: String, bookId: String) -> Unit,
    onOpenReader: OnOpenReader,
    onOpenSection: (HomeSection) -> Unit,
    onOpenGroup: (BookGroup) -> Unit,
    /** issue #587 — Metron's New this week, under the other shelves when Metron is connected. */
    siteShelf: (@Composable () -> Unit)? = null,
    /** issue #784 — a stack of new issues opens their magazine. */
    onOpenMagazine: (net.dexxicon.reader.shared.library.MagazineRef) -> Unit = {},
    /** issue #937 — the way to another profile, where the menu has no room for it. */
    profileButton: (@Composable () -> Unit)? = null,
    /** issue #930 — "Open Library", on a Home with nothing to show. */
    onOpenLibrary: () -> Unit = {},
) {
    HomeContent(state = state, onOpenBook = onOpenBook, onOpenReader = onOpenReader,
        onOpenSection = onOpenSection, onOpenGroup = onOpenGroup, siteShelf = siteShelf, onOpenMagazine = onOpenMagazine,
        profileButton = profileButton, onOpenLibrary = onOpenLibrary)
}
