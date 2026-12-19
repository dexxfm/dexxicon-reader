package net.dexxicon.reader.shared.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.ComicPicture
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.shared.reader.comic.ComicPictureControls
import net.dexxicon.reader.shared.reader.comic.ComicPictureRow
import net.dexxicon.reader.shared.reader.PageTurnSettings
import net.dexxicon.reader.shared.reader.ResetTextButton
import net.dexxicon.reader.shared.reader.textDefaultLabel
import net.dexxicon.reader.shared.reader.ReaderBarSettings
import net.dexxicon.reader.shared.reader.ReaderBrightnessSetting
import net.dexxicon.reader.shared.reader.ReaderThemeSetting
import net.dexxicon.reader.shared.reader.ReaderScreenOnSetting
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer as LayoutSpacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.datastore.PLAYBACK_SPEEDS
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderFitMode
import net.dexxicon.reader.core.datastore.ReaderPageLayout
import net.dexxicon.reader.core.datastore.ReaderScrollMode
import net.dexxicon.reader.core.datastore.ReaderSwipeSensitivity
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.model.PlayerSlider
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.reader.proportionalScaleLabel
import net.dexxicon.reader.shared.reader.ReaderProportionalScaleControl
import net.dexxicon.reader.shared.reader.epub.EpubMarginSettings

/**
 * Phase 4 Stage H (issue #145) — Book Defaults, ported from native's
 * `feature/settings/BookDefaultsScreens.kt`. Audiobooks gets its own sub-screen; EPUB, comics
 * and PDF are condensed into one "Books" sub-screen, grouped by format, since between them
 * they're most of what a reading session touches. Every control here reads/writes the same
 * stores the readers and audiobook player use ([net.dexxicon.reader.core.datastore.ReaderPreferencesStore],
 * [net.dexxicon.reader.core.datastore.PlayerPreferencesStore]), so a change here or from
 * inside a book shows up in both places — on Android via the same DataStore file on disk
 * (see [ReaderPreferencesStore][net.dexxicon.reader.core.datastore.ReaderPreferencesStore]'s
 * doc comment on why constructing it more than once is safe), on iOS because there's only
 * ever one [AppContainer].
 */
@Composable
fun AudiobookDefaultsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onCustomizeWhatsNext: () -> Unit = {},
    onOpenPairs: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val state = remember { SettingsState(container, scope) }
    val prefs by state.playerPreferences.collectAsState()
    DefaultsScaffold("Audiobooks", onBack) {
        Text("Default speed", style = MaterialTheme.typography.titleMedium)
        Text(
            "The speed every audiobook starts at. Changing it here or in the player's own " +
                "speed control sets the same default.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
        )
        ChoiceRow(
            options = PLAYBACK_SPEEDS,
            selected = prefs.defaultSpeed,
            label = { "${it}×" },
            onSelect = state::setDefaultSpeed,
        )
        LayoutSpacer(Modifier.height(12.dp))
        if (platformSupportsSkipSilence) {
            SettingRow(
                title = "Skip silence",
                subtitle = "Shorten long pauses in narration, for every audiobook",
            ) {
                Switch(checked = prefs.skipSilence, onCheckedChange = state::setSkipSilence)
            }
        }
        // issue #821 — the player's swap chip changes this same setting.
        LayoutSpacer(Modifier.height(12.dp))
        Text("Player slider", style = MaterialTheme.typography.titleMedium)
        Text(
            "What the player's slider moves through. The other shows as a thin bar above it. " +
                "The swap button under the slider changes this too. The lock screen and your car's " +
                "screen follow it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
        )
        ChoiceRow(
            options = PlayerSlider.entries.toList(),
            selected = prefs.playerSlider,
            label = { if (it == PlayerSlider.BOOK) "Whole book" else "Chapter" },
            onSelect = state::setPlayerSlider,
        )

        HorizontalDivider(Modifier.padding(vertical = 20.dp))
        DefaultsChips(
            "Skip forward",
            listOf(10, 15, 30, 45, 60),
            prefs.skipForwardSeconds,
            { "${it}s" },
        ) { state.setSkipForwardSeconds(it) }
        DefaultsChips(
            "Skip back",
            listOf(5, 10, 15, 30, 45),
            prefs.skipBackSeconds,
            { "${it}s" },
        ) { state.setSkipBackSeconds(it) }
        DefaultsChips(
            "Rewind on resume",
            listOf(0, 5, 10, 20, 30),
            prefs.smartRewindSeconds,
            { if (it == 0) "Off" else "${it}s" },
        ) { state.setSmartRewindSeconds(it) }
        Text(
            "How far to rewind when you come back to a paused book, to recover context.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        // issue #617
        PairingSettingsSection(container, onOpenPairs)
        // issue #583
        WhenYouFinishSection(container, audiobooks = true, onCustomize = onCustomizeWhatsNext)
        LayoutSpacer(Modifier.height(24.dp))
    }
}

@Composable
fun BookDefaultsScreen(container: AppContainer, onBack: () -> Unit, onCustomizeWhatsNext: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val state = remember { SettingsState(container, scope) }
    val prefs by state.readerPreferences.collectAsState()
    val update = state::updateReaderPreferences
    DefaultsScaffold("Books", onBack) {
        // Every one of these is one value shared by two or more formats already — shown
        // once, here, instead of repeated (and editable in two places) under each format.
        SettingsSubsectionTitle("General")
        Text(
            "Used across every format that supports it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        // issue #261 — the theme picker shared with every reader.
        ReaderThemeSetting(prefs, update)
        ReaderScreenOnSetting(prefs, update)
        DefaultsChips(
            "Reading mode",
            listOf(ReaderScrollMode.PAGED, ReaderScrollMode.SCROLL),
            if (prefs.scrollMode == ReaderScrollMode.PAGED) ReaderScrollMode.PAGED else ReaderScrollMode.SCROLL,
            ::readerScrollModeLabel,
        ) { mode -> update { it.copy(scrollMode = mode) } }
        Text(
            "EPUB and PDF.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DefaultsChips(
            "Page-turn swipe",
            ReaderSwipeSensitivity.entries,
            prefs.swipeSensitivity,
            { it.label },
        ) { s -> update { p -> p.copy(swipeSensitivity = s) } }
        Text(
            "How far you drag before the page turns. Higher is a lighter flick; lower needs a " +
                "deliberate swipe. Comics and PDF.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // issue #613
        PageTurnSettings(prefs, update)
        LayoutSpacer(Modifier.height(12.dp))
        SettingRow(
            title = "Tap edges to turn pages",
            subtitle = if (prefs.comicGuidedView) {
                "EPUB and comics. In guided view, they go to the next or previous panel."
            } else {
                "EPUB and comics"
            },
        ) {
            Switch(
                checked = prefs.tapNavigation,
                onCheckedChange = { on -> update { it.copy(tapNavigation = on) } },
            )
        }
        ReaderBrightnessSetting(prefs, update)
        ReaderBarSettings(prefs, update)

        // issue #583
        WhenYouFinishSection(container, audiobooks = false, onCustomize = onCustomizeWhatsNext)
        // issue #612
        SeriesStreamSettingsSection(container)
        HorizontalDivider(Modifier.padding(vertical = 20.dp))
        SettingsSubsectionTitle("EPUB")
        // issue #261 — hierarchical: the page first, then the text on it.
        EpubMarginSettings(prefs, update)
        DefaultsChips("Page layout", ReaderPageLayout.entries, prefs.pageLayout, ::readerPageLayoutLabel) { layout ->
            update { it.copy(pageLayout = layout) }
        }
        ReaderProportionalScaleControl(
            title = "Font size",
            scale = prefs.fontScale,
            min = ReaderDisplayPreferences.MIN_FONT_SCALE,
            max = ReaderDisplayPreferences.MAX_FONT_SCALE,
            onDecreaseDescription = "Decrease font size",
            onIncreaseDescription = "Increase font size",
        ) { scale ->
            update { it.copy(fontScale = scale) }
        }
        ReaderProportionalScaleControl(
            title = "Line spacing",
            scale = prefs.lineSpacing ?: ReaderDisplayPreferences.DEFAULT_LINE_SPACING,
            min = ReaderDisplayPreferences.MIN_LINE_SPACING,
            max = ReaderDisplayPreferences.MAX_LINE_SPACING,
            onDecreaseDescription = "Decrease line spacing",
            onIncreaseDescription = "Increase line spacing",
            valueLabel = prefs.lineSpacing?.let { "${proportionalScaleLabel(it)}×" } ?: "Default",
        ) { spacing ->
            update { it.copy(lineSpacing = spacing) }
        }
        ReaderProportionalScaleControl(
            title = "Paragraph spacing",
            scale = prefs.paragraphSpacing ?: ReaderDisplayPreferences.DEFAULT_PARAGRAPH_SPACING,
            min = ReaderDisplayPreferences.MIN_PARAGRAPH_SPACING,
            max = ReaderDisplayPreferences.MAX_PARAGRAPH_SPACING,
            onDecreaseDescription = "Decrease paragraph spacing",
            onIncreaseDescription = "Increase paragraph spacing",
            valueLabel = prefs.paragraphSpacing?.let { "${proportionalScaleLabel(it)} rem" } ?: "Default",
        ) { spacing ->
            update { it.copy(paragraphSpacing = spacing) }
        }
        SettingRow(
            title = "Paragraph indent",
            subtitle = if (prefs.paragraphIndent == null) "Readium default" else null,
        ) {
            Switch(
                checked = prefs.paragraphIndent ?: false,
                onCheckedChange = { enabled -> update { it.copy(paragraphIndent = enabled) } },
            )
        }
        SettingRow(
            title = "Justification",
            subtitle = if (prefs.justification == null) textDefaultLabel(prefs) else null,
        ) {
            Switch(
                checked = prefs.effectiveJustification ?: false,
                onCheckedChange = { enabled -> update { it.copy(justification = enabled) } },
            )
        }
        SettingRow(
            title = "Hyphenation",
            subtitle = if (prefs.hyphenation == null) textDefaultLabel(prefs) else null,
        ) {
            Switch(
                checked = prefs.effectiveHyphenation ?: false,
                onCheckedChange = { enabled -> update { it.copy(hyphenation = enabled) } },
            )
        }
        ResetTextButton(prefs, update)

        HorizontalDivider(Modifier.padding(vertical = 20.dp))
        SettingsSubsectionTitle("Comics")
        DefaultsChips(
            "Page fit",
            listOf(ReaderFitMode.PAGE_FIT, ReaderFitMode.PAGE_WIDTH),
            prefs.comicFitMode,
            ::readerFitLabel,
        ) { fit -> update { it.copy(comicFitMode = fit) } }
        Text(
            "Two-page layout always fills the height.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Also uses the page-turn swipe and tap-to-turn settings above.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        // issue #622
        AllComicsPictureSetting(container)
        SettingRow(
            title = "Guided view",
            subtitle = "Show comics one panel at a time, in reading order. You can also turn it " +
                "on or off in the reader's settings.",
        ) {
            Switch(
                checked = prefs.comicGuidedView,
                onCheckedChange = { on -> update { it.copy(comicGuidedView = on) } },
            )
        }
        // issue #285 — same gap as between this screen's other switch rows.
        LayoutSpacer(Modifier.height(12.dp))
        SettingRow(
            title = "Right-to-left (manga)",
            subtitle = "Applied automatically to comics genre-tagged \"manga\" — this is the " +
                "default for everything else",
        ) {
            Switch(
                checked = prefs.comicRightToLeft,
                onCheckedChange = { on -> update { it.copy(comicRightToLeft = on) } },
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 20.dp))
        SettingsSubsectionTitle("PDF")
        DefaultsChips(
            "Page fit",
            listOf(ReaderFitMode.PAGE_FIT, ReaderFitMode.PAGE_WIDTH),
            prefs.pdfFitMode,
            ::readerFitLabel,
        ) { fit -> update { it.copy(pdfFitMode = fit) } }
        Text(
            "Background, reading mode and page-turn swipe are set above. The page " +
                "colour applies to the margins and spacing — the PDF engine can't recolour the " +
                "page content itself.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun DefaultsScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BackPill(onBack)
                LayoutSpacer(Modifier.width(12.dp))
                Text(title, style = MaterialTheme.typography.headlineSmall)
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .widthIn(max = 720.dp)
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun SettingsSubsectionTitle(text: String) {
    Text(
        text,
        // issue #474 — the same heading as Settings' own sections.
        style = MaterialTheme.typography.titleLarge.copy(letterSpacing = (-0.4).sp),
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

@Composable
private fun <T> DefaultsChips(
    title: String,
    entries: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
    ChoiceRow(entries, selected, label, onSelect, Modifier.padding(top = 6.dp))
}

private fun readerFitLabel(fit: ReaderFitMode): String = when (fit) {
    ReaderFitMode.PAGE_FIT -> "Fit"
    ReaderFitMode.PAGE_WIDTH -> "Width"
    ReaderFitMode.PAGE_HEIGHT -> "Height"
    ReaderFitMode.ACTUAL_SIZE -> "Actual size"
}

private fun readerPageLayoutLabel(layout: ReaderPageLayout): String = when (layout) {
    ReaderPageLayout.AUTO -> "Auto"
    ReaderPageLayout.SINGLE -> "Single"
    ReaderPageLayout.DOUBLE -> "Two-page"
}

private fun readerScrollModeLabel(mode: ReaderScrollMode): String = when (mode) {
    ReaderScrollMode.PAGED -> "Paged"
    ReaderScrollMode.SCROLL -> "Scroll"
    ReaderScrollMode.CONTINUOUS -> "Continuous"
}

/**
 * issue #622 — the picture settings for all comics: what a comic uses when neither it nor its
 * series has its own (set in the reader with "Use for").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AllComicsPictureSetting(container: AppContainer) {
    val scope = rememberCoroutineScope()
    val picture by container.readerPreferences.allComicsPicture.collectAsState(ComicPicture.ORIGINAL)
    var open by remember { mutableStateOf(false) }
    ComicPictureRow(picture, onClick = { open = true })
    if (open) {
        ModalBottomSheet(
            onDismissRequest = { open = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            scrimColor = einkSheetScrim(),
            dragHandle = EinkAwareSheetHandle,
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Picture", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = { scope.launch { container.readerPreferences.setAllComicsPicture(ComicPicture.ORIGINAL) } },
                        enabled = !picture.isOriginal,
                    ) { Text("Reset") }
                }
                Text(
                    "For all comics. A comic or series can have its own, set in the reader.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ComicPictureControls(picture) { next -> scope.launch { container.readerPreferences.setAllComicsPicture(next) } }
            }
        }
    }
}
