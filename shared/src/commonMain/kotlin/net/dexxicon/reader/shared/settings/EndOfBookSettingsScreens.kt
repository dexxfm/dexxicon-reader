package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.MangaSource
import net.dexxicon.reader.core.datastore.WhatsNextSetup
import net.dexxicon.reader.core.datastore.WhatsNextShelf
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.shared.di.AppContainer

/** issue #583 — a What's next shelf as Customize names it. */
fun whatsNextShelfTitle(shelf: WhatsNextShelf): String = when (shelf) {
    WhatsNextShelf.SERIES -> "Next in the series"
    WhatsNextShelf.SIMILAR -> "Like this book"
    WhatsNextShelf.GENRE -> "More in the genre"
    WhatsNextShelf.AUTHOR -> "More by the author"
    WhatsNextShelf.ARTIST -> "More by the artist"
}

/** issue #608 — where each shelf comes from, now that manga have their own sites. */
fun whatsNextShelfSubtitle(shelf: WhatsNextShelf): String = when (shelf) {
    WhatsNextShelf.SERIES -> "Your servers first, then Hardcover, or AniList for manga"
    WhatsNextShelf.SIMILAR -> "Hardcover · MyAnimeList and AniList for manga · Hardcover's comics for comics"
    WhatsNextShelf.GENRE -> "Hardcover · for manga, AniList's genre and top tag"
    WhatsNextShelf.AUTHOR -> "Your servers, then AniList for manga and Hardcover for comics"
    WhatsNextShelf.ARTIST -> "Comics and manga drawn by someone else: Hardcover and AniList"
}

/** issue #608 — Manga suggestions as Customize names it. */
fun mangaSourceTitle(source: MangaSource): String = when (source) {
    MangaSource.COMBINED -> "Combined"
    MangaSource.BEST_MATCH -> "Best match"
    MangaSource.MYANIMELIST -> "MyAnimeList only"
    MangaSource.ANILIST -> "AniList only"
}

fun mangaSourceSubtitle(source: MangaSource): String? = when (source) {
    MangaSource.COMBINED -> "Both sites in one shelf, each series once"
    MangaSource.BEST_MATCH -> "Only the site with the most votes for this series"
    MangaSource.MYANIMELIST, MangaSource.ANILIST -> null
}

/** "3 shelves", "1 shelf", "Off". */
fun whatsNextShelvesLabel(setup: WhatsNextSetup): String = when (val n = setup.visible.size) {
    0 -> "No shelves"
    1 -> "1 shelf"
    else -> "$n shelves"
}

/** [shelf] moved one place [up] or down in [setup]'s order. */
fun WhatsNextSetup.moved(shelf: WhatsNextShelf, up: Boolean): WhatsNextSetup {
    val order = shelves.toMutableList()
    val at = order.indexOf(shelf)
    val to = if (up) at - 1 else at + 1
    if (at < 0 || to !in order.indices) return this
    order.removeAt(at)
    order.add(to, shelf)
    return copy(shelves = order)
}

/**
 * issue #583 — "When you finish a book" in Settings › Books, and "When you finish an
 * audiobook" in Settings › Audiobooks: separate switches for each, one What's next setup.
 */
@Composable
internal fun WhenYouFinishSection(container: AppContainer, audiobooks: Boolean, onCustomize: () -> Unit) {
    val scope = rememberCoroutineScope()
    val settings by container.endOfBookSettings.collectAsState()
    val review = if (audiobooks) settings.reviewAudiobooks else settings.reviewBooks
    val next = if (audiobooks) settings.whatsNextAudiobooks else settings.whatsNextBooks
    HorizontalDivider(Modifier.padding(vertical = 20.dp))
    SettingsSubsectionTitle(if (audiobooks) "When you finish an audiobook" else "When you finish a book")
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingRow(
            title = "Review page",
            subtitle = if (audiobooks) {
                "When it plays to the end: mark it Finished, rate and review it on its server, and on Hardcover when connected"
            } else {
                "After the last page: mark it Finished, rate and review it on its server, and on Hardcover when connected"
            },
        ) {
            Switch(checked = review, onCheckedChange = { on -> scope.launch { container.endOfBookStore.setReview(audiobooks, on) } })
        }
        SettingRow(title = "What's next", subtitle = "Then the next in the series and books like it") {
            Switch(checked = next, onCheckedChange = { on -> scope.launch { container.endOfBookStore.setWhatsNext(audiobooks, on) } })
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onCustomize),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                SettingTitle("Customize What's next")
                SettingDescription("Shelves, order and which books")
            }
            Text(whatsNextShelvesLabel(settings.whatsNext), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * issue #583 — What's next's shelves, dragged into order by a long-press handle like Arrange
 * Home and the Servers list, with "Move up"/"Move down" accessibility actions for screen readers.
 */
@Composable
private fun ReorderableShelves(setup: WhatsNextSetup, save: (WhatsNextSetup) -> Unit) {
    // A local copy so the drag reflows at once; re-synced from the store when not dragging.
    var order by remember(setup) { mutableStateOf(setup.shelves) }
    var dragIndex by remember { mutableStateOf<Int?>(null) }
    var dragDelta by remember { mutableStateOf(0f) }
    val rowHeights = remember { mutableStateMapOf<WhatsNextShelf, Int>() }

    Column(Modifier.fillMaxWidth()) {
        order.forEachIndexed { index, shelf ->
            val dragging = dragIndex == index
            val name = whatsNextShelfTitle(shelf)
            Row(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { rowHeights[shelf] = it.height }
                    .zIndex(if (dragging) 1f else 0f)
                    .offset { IntOffset(0, if (dragging) dragDelta.roundToInt() else 0) }
                    .then(if (dragging) Modifier.shadow(6.dp) else Modifier)
                    .background(
                        if (dragging) MaterialTheme.colorScheme.surfaceContainerHighest
                        else MaterialTheme.colorScheme.surface,
                    )
                    .padding(vertical = 8.dp)
                    .semantics {
                        customActions = buildList {
                            if (index > 0) add(CustomAccessibilityAction("Move $name up") { save(setup.moved(shelf, up = true)); true })
                            if (index < order.lastIndex) {
                                add(CustomAccessibilityAction("Move $name down") { save(setup.moved(shelf, up = false)); true })
                            }
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.DragHandle,
                    contentDescription = "Drag to reorder",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    // Keyed on [setup], so a drag always writes back onto the latest setup.
                    modifier = Modifier.padding(end = 16.dp).pointerInput(setup) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { dragIndex = index; dragDelta = 0f },
                            onDragEnd = {
                                if (dragIndex != null) save(setup.copy(shelves = order))
                                dragIndex = null
                                dragDelta = 0f
                            },
                            onDragCancel = {
                                order = setup.shelves
                                dragIndex = null
                                dragDelta = 0f
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                val cur = dragIndex ?: return@detectDragGesturesAfterLongPress
                                dragDelta += amount.y
                                val h = rowHeights[order[cur]] ?: return@detectDragGesturesAfterLongPress
                                if (dragDelta > h / 2 && cur < order.lastIndex) {
                                    order = order.toMutableList().apply { add(cur + 1, removeAt(cur)) }
                                    dragIndex = cur + 1
                                    dragDelta -= h
                                } else if (dragDelta < -h / 2 && cur > 0) {
                                    order = order.toMutableList().apply { add(cur - 1, removeAt(cur)) }
                                    dragIndex = cur - 1
                                    dragDelta += h
                                }
                            },
                        )
                    },
                )
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    SettingTitle(name)
                    SettingDescription(whatsNextShelfSubtitle(shelf))
                }
                Switch(
                    checked = shelf in setup.shown,
                    onCheckedChange = { on -> save(setup.copy(shown = if (on) setup.shown + shelf else setup.shown - shelf)) },
                )
            }
        }
    }
}

/** issue #583 — Customize What's next: which shelves, in what order, and which books. */
@Composable
fun WhatsNextSetupScreen(container: AppContainer, onBack: () -> Unit, onMangaSource: () -> Unit) {
    val scope = rememberCoroutineScope()
    val settings by container.endOfBookSettings.collectAsState()
    val setup = settings.whatsNext
    val save: (WhatsNextSetup) -> Unit = { scope.launch { container.endOfBookStore.setWhatsNextSetup(it) } }
    DefaultsScaffold("What's next", onBack) {
        Text(
            "One setup for books and audiobooks. Shown after the review page, or straight after the last page on " +
                "servers without reviews. Manga get MyAnimeList and AniList, other books and comics get Hardcover. " +
                "Press and hold a handle to drag a shelf.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 16.dp),
        )
        SettingsSubsectionTitle("Shelves")
        ReorderableShelves(setup, save)
        HorizontalDivider(Modifier.padding(vertical = 20.dp))
        SettingsSubsectionTitle("Manga and comics")
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClick = onMangaSource),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    SettingTitle("Manga suggestions")
                    SettingDescription("From MyAnimeList and AniList, no sign-in needed")
                }
                Text(mangaSourceTitle(setup.mangaSource), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SettingRow("Same kind only", "Manga after manga, comics after comics, books after books") {
                Switch(checked = setup.sameKindOnly, onCheckedChange = { save(setup.copy(sameKindOnly = it)) })
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 20.dp))
        SettingsSubsectionTitle("Which books")
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SettingRow("Hide books I've read", "On your servers, Hardcover or AniList") {
                Switch(checked = setup.hideRead, onCheckedChange = { save(setup.copy(hideRead = it)) })
            }
            SettingRow("Only books on my servers", "Leave out books you'd have to find elsewhere") {
                Switch(checked = setup.onlyMine, onCheckedChange = { save(setup.copy(onlyMine = it)) })
            }
            SettingRow("Audiobooks first after an audiobook", "In every shelf, when you finish listening") {
                Switch(checked = setup.audiobooksFirst, onCheckedChange = { save(setup.copy(audiobooksFirst = it)) })
            }
            Column {
                SettingTitle("Books in each shelf")
                ChoiceRow(
                    options = WhatsNextSetup.PER_SHELF_CHOICES,
                    selected = setup.perShelf,
                    label = { it.toString() },
                    onSelect = { save(setup.copy(perShelf = it)) },
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

/**
 * issue #608 — where manga suggestions come from: both sites combined (the default), the one
 * with more votes for the series, or one site.
 */
@Composable
fun MangaSourceScreen(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val settings by container.endOfBookSettings.collectAsState()
    val setup = settings.whatsNext
    DefaultsScaffold("Manga suggestions", onBack) {
        Text(
            "For Like this, More in the genre and More by after a manga. Both sites answer without signing in.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        Column(Modifier.selectableGroup()) {
            MangaSource.entries.forEach { source ->
                val selected = setup.mangaSource == source
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = { scope.launch { container.endOfBookStore.setWhatsNextSetup(setup.copy(mangaSource = source)) } },
                        )
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected, onClick = null)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        SettingTitle(mangaSourceTitle(source))
                        mangaSourceSubtitle(source)?.let { SettingDescription(it) }
                    }
                }
            }
        }
        Text(
            "Combined: a series both sites recommend comes first, then the rest by how many readers recommended it " +
                "on each. Like this only covers manga MyAnimeList or AniList know; other books get Hardcover.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
    }
}
