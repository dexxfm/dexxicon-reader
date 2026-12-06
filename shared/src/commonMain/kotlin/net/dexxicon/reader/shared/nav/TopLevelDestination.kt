package net.dexxicon.reader.shared.nav

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Phase 4 (issue #115) — `:shared`'s equivalent of the native app's
 * `navigation/TopLevelDestination.kt`: the destinations the adaptive shell
 * ([net.dexxicon.reader.shared.AppShell]) hosts behind [net.dexxicon.reader.core.designsystem.nav.FloatingPillNavBar] /
 * [net.dexxicon.reader.core.designsystem.nav.PillNavigationRail] (issue #126 restructure — one
 * shared implementation of those two, generic over each platform's own destination type).
 * Unlike native, there's no
 * `stringResource`/`R.string` in commonMain, so labels are plain strings here.
 */
enum class TopLevelDestination(
    val label: String,
    val icon: ImageVector,
    /** Issue #343 — the SF Symbol used where the nav sits among iOS's own controls; `.fill` when selected. */
    val symbol: String,
) {
    HOME("Home", Icons.Filled.Home, "house"),
    LIBRARY("Library", Icons.AutoMirrored.Filled.LibraryBooks, "books.vertical"),

    /** issue #569 — friends' reading and reviews. */
    SOCIAL("Social", Icons.Filled.Group, "person.2"),

    /** issue #455 */
    STATS("Stats", Icons.Filled.BarChart, "chart.bar"),
    SETTINGS("Settings", Icons.Filled.Settings, "gearshape"),
}
