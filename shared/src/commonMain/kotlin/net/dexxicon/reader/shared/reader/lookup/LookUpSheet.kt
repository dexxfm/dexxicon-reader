package net.dexxicon.reader.shared.reader.lookup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import net.dexxicon.reader.core.data.lookup.DictionarySource
import net.dexxicon.reader.core.data.lookup.LOOKUP_USER_AGENT
import net.dexxicon.reader.core.data.lookup.OnlineLookUp
import net.dexxicon.reader.core.data.lookup.WordDefinition
import net.dexxicon.reader.core.data.lookup.WordEntry
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.shared.nav.rememberFieldMenuWidth

/**
 * issue #619 — the sheet over the page for a selected word or passage: what it means, what it is
 * in another language, and its Wikipedia article.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookUpSheet(controller: LookUpController) {
    val current by controller.state.collectAsState()
    val state = current ?: return
    ModalBottomSheet(
        scrimColor = einkSheetScrim(),
        dragHandle = EinkAwareSheetHandle,
        sheetState = rememberModalBottomSheetState(),
        onDismissRequest = controller::close,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val dictionary = state.dictionary
            // The first word ever looked up: nothing else to show until this is answered.
            val asking = state.tab == LookUpTab.DICTIONARY && (dictionary is DictionaryPane.Offer || dictionary is DictionaryPane.Downloading)
            if (asking) {
                DictionaryOffer(dictionary, controller)
            } else {
                SheetHeader(state, controller)
                ChoiceRow(options = state.tabs, selected = state.tab, label = { it.label }, onSelect = controller::show)
                when (state.tab) {
                    LookUpTab.DICTIONARY -> DictionaryTab(state, controller)
                    LookUpTab.TRANSLATE -> TranslateTab(state, controller)
                    LookUpTab.WIKIPEDIA -> WikipediaTab(state, controller)
                }
            }
        }
    }
}

@Composable
private fun SheetHeader(state: LookUpState, controller: LookUpController) {
    val words by controller.savedWords.collectAsState()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            if (state.selection.isWord) state.selection.text else "Translation".takeIf { LookUpTab.TRANSLATE in state.tabs } ?: "Look up",
            style = if (state.selection.isWord) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (state.selection.isWord) {
            FilledTonalIconButton(onClick = controller::hear, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Hear it")
            }
            val saved = controller.isSaved(words, state)
            FilledIconToggleButton(
                checked = saved,
                onCheckedChange = { controller.toggleSaved() },
                modifier = Modifier.size(48.dp),
                colors = IconButtonDefaults.filledIconToggleButtonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    checkedContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Icon(if (saved) Icons.Filled.Star else Icons.Filled.StarBorder, contentDescription = "Save this word")
            }
        }
    }
}

// --- Dictionary -----------------------------------------------------------------------------

@Composable
private fun DictionaryOffer(pane: DictionaryPane, controller: LookUpController) {
    Text(
        if (pane is DictionaryPane.Downloading) "Downloading the English dictionary" else "Download the English dictionary?",
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier.semantics { heading() },
    )
    Text(LookUpText.OFFER, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (pane is DictionaryPane.Downloading) {
        LinearProgressIndicator(progress = { pane.fraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        return
    }
    (pane as? DictionaryPane.Offer)?.failed?.let {
        Text(LookUpText.offerProblem(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
    Button(onClick = controller::downloadDictionary, shape = Pill, modifier = Modifier.fillMaxWidth().height(52.dp)) {
        Text("Download", fontWeight = FontWeight.Bold)
    }
    FilledTonalButton(onClick = controller::useWiktionaryInstead, shape = Pill, modifier = Modifier.fillMaxWidth().height(48.dp)) {
        Text("Use Wiktionary online instead")
    }
    SmallLine(LookUpText.OFFER_LATER)
}

@Composable
private fun DictionaryTab(state: LookUpState, controller: LookUpController) {
    when (val pane = state.dictionary) {
        is DictionaryPane.Entries -> Definition(state.selection.text, pane.definition)
        DictionaryPane.Loading -> Waiting()
        else -> LookUpText.dictionary(pane, state.selection.text, controller.bookLanguageName)?.let { Notice(it, controller) }
    }
}

@Composable
private fun Definition(word: String, definition: WordDefinition) {
    val uri = LocalUriHandler.current
    definition.entries.forEach { Entry(word, it, definition.otherLanguage) }
    HorizontalDivider()
    SourceLine(LookUpText.source(definition), if (definition.source == DictionarySource.ON_DEVICE) "More on Wiktionary" else "Open Wiktionary") {
        uri.openUri(OnlineLookUp.wiktionaryUrl(word))
    }
}

@Composable
private fun Entry(word: String, entry: WordEntry, language: String?) {
    var all by remember(entry) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            LookUpText.partOfSpeech(word, entry, language),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        val shown = if (all) entry.meanings else entry.meanings.take(LookUpText.MEANINGS_SHOWN)
        shown.forEachIndexed { i, meaning ->
            Row(Modifier.semantics(mergeDescendants = true) {}) {
                Text(
                    "${i + 1}",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(26.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(meaning.text, style = MaterialTheme.typography.bodyLarge)
                    meaning.examples.firstOrNull()?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (shown.size < entry.meanings.size) {
            TextButton(onClick = { all = true }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text(LookUpText.showAll(entry)) }
        }
        if (entry.similar.isNotEmpty()) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)) { append("Similar words ") }
                    append(entry.similar.joinToString(", "))
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// --- Translate ------------------------------------------------------------------------------

@Composable
private fun TranslateTab(state: LookUpState, controller: LookUpController) {
    val pane = state.translate
    val name = controller.device::languageName
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LanguageField("Translate from", pane.from, pane.languages, name, controller::translateFrom, Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        LanguageField("Translate into", pane.to, pane.languages, name, controller::translateInto, Modifier.weight(1f))
    }
    if (!state.selection.isWord) {
        Text(
            state.selection.text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
        )
    }
    when (val step = pane.step) {
        TranslateStep.Working -> Waiting()
        is TranslateStep.Downloading -> Waiting(LookUpText.downloading(step.languages, name))
        is TranslateStep.Done -> {
            Text(step.text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = controller::copyTranslation, shape = Pill, modifier = Modifier.weight(1f).heightIn(min = 46.dp)) {
                    Text("Copy")
                }
                if (state.canNote) {
                    FilledTonalButton(
                        onClick = controller::noteTranslation,
                        enabled = !pane.noted,
                        shape = Pill,
                        modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                    ) { Text(if (pane.noted) "Saved as a note" else "Save as a note") }
                }
            }
            SmallLine(LookUpText.translatedBy(controller.translatorName))
        }
        else -> LookUpText.translate(step, state.selection.isWord, name, controller.languageMb)?.let { Notice(it, controller) }
    }
}

@Composable
private fun LanguageField(
    description: String,
    selected: String?,
    languages: List<String>,
    name: (String) -> String,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val menuWidth = rememberFieldMenuWidth()
    val label = selected?.let(name) ?: "Choose"
    Box(modifier) {
        Surface(
            onClick = { open = true },
            enabled = languages.isNotEmpty(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = menuWidth.field.semantics {
                role = Role.DropdownList
                contentDescription = "$description: $label"
            },
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 14.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = menuWidth.menu.heightIn(max = 360.dp)) {
            languages.forEach { language ->
                DropdownMenuItem(
                    text = { Text(name(language), fontWeight = if (language == selected) FontWeight.ExtraBold else FontWeight.SemiBold) },
                    trailingIcon = { if (language == selected) Icon(Icons.Filled.Check, contentDescription = "Selected") },
                    onClick = {
                        open = false
                        if (language != selected) onPick(language)
                    },
                )
            }
        }
    }
}

// --- Wikipedia ------------------------------------------------------------------------------

@Composable
private fun WikipediaTab(state: LookUpState, controller: LookUpController) {
    val uri = LocalUriHandler.current
    when (val pane = state.wikipedia) {
        WikiPane.Loading -> Waiting()
        is WikiPane.Article -> {
            val article = pane.summary
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                var missing by remember(article) { mutableStateOf(article.imageUrl == null) }
                if (!missing) {
                    AsyncImage(
                        // Wikimedia refuses a picture to a network library's own name.
                        model = ImageRequest.Builder(LocalPlatformContext.current)
                            .data(article.imageUrl)
                            .httpHeaders(NetworkHeaders.Builder().set("User-Agent", LOOKUP_USER_AGENT).build())
                            .build(),
                        contentDescription = null,
                        onError = { missing = true },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(width = 96.dp, height = 124.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(article.title, style = MaterialTheme.typography.titleLarge.copy(letterSpacing = (-0.2).sp), fontWeight = FontWeight.Bold)
                    article.description?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        if (article.severalMeanings) "“${article.title}” can mean several things. Wikipedia lists them." else article.extract,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
            HorizontalDivider()
            SourceLine("From Wikipedia. Needs internet.", if (article.severalMeanings) "See the list" else "Read the article") {
                uri.openUri(article.articleUrl)
            }
        }
        else -> LookUpText.wikipedia(pane, state.selection.text)?.let { Notice(it, controller) }
    }
}

// --- Shared pieces --------------------------------------------------------------------------

@Composable
private fun SourceLine(text: String, button: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        FilledTonalButton(onClick = onClick, shape = Pill, modifier = Modifier.heightIn(min = 44.dp)) { Text(button) }
    }
}

@Composable
private fun Notice(notice: LookUpNotice, controller: LookUpController) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(notice.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(notice.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(notice.button to notice.action, notice.otherButton to notice.otherAction).forEach { (button, action) ->
                if (button == null || action == null) return@forEach
                FilledTonalButton(
                    onClick = {
                        when (action) {
                            LookUpAction.TRY_AGAIN -> controller.tryAgain()
                            LookUpAction.OPEN_WIKIPEDIA -> controller.show(LookUpTab.WIKIPEDIA)
                            LookUpAction.LOOK_ON_WIKTIONARY -> controller.lookOnWiktionary()
                            LookUpAction.OPEN_DICTIONARY -> controller.show(LookUpTab.DICTIONARY)
                            LookUpAction.DOWNLOAD_LANGUAGES -> controller.downloadLanguages()
                        }
                    },
                    shape = Pill,
                    modifier = Modifier.padding(top = 4.dp).heightIn(min = 44.dp),
                ) { Text(button) }
            }
        }
    }
}

@Composable
private fun Waiting(text: String? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 96.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
    ) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        text?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun SmallLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
