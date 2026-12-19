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
import net.dexxicon.reader.core.data.lookup.LOOKUP_USER_AGENT
import net.dexxicon.reader.core.data.lookup.OnlineLookUp
import net.dexxicon.reader.core.data.lookup.WordEntry
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.shared.nav.rememberFieldMenuWidth
import net.dexxicon.reader.shared.reader.xray.XRayCardTab
import net.dexxicon.reader.shared.reader.xray.XRayMentionsView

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
                DictionaryOffer(dictionary, state, controller)
            } else if (state.tab == LookUpTab.XRAY && state.xrayMentions) {
                // issue #811 — the name's mentions, in place of the card.
                XRayMentionsView(state, controller)
            } else {
                SheetHeader(state, controller)
                ChoiceRow(options = state.tabs, selected = state.tab, label = { it.label }, onSelect = controller::show)
                when (state.tab) {
                    LookUpTab.XRAY -> XRayCardTab(state, controller)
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
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (state.selection.isWord) state.selection.text else "Translation".takeIf { LookUpTab.TRANSLATE in state.tabs } ?: "Look up",
                style = if (state.selection.isWord) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            // issue #768 — how it's said, from the dictionary on screen.
            val pronunciation = (state.dictionary as? DictionaryPane.Entries)?.definition?.pronunciation
            if (state.selection.isWord && state.tab == LookUpTab.DICTIONARY && pronunciation != null) {
                Text(pronunciation, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // issue #811 — what the name is in the book: "Person", "Name in this book".
            val kind = state.xray?.kind
            if (state.tab == LookUpTab.XRAY && kind != null) {
                Text(kind.label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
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
private fun DictionaryOffer(pane: DictionaryPane, state: LookUpState, controller: LookUpController) {
    val language = when (pane) {
        is DictionaryPane.Offer -> pane.language
        is DictionaryPane.Downloading -> pane.language
        else -> return
    }
    val name = controller.device.languageName(language)
    if (pane is DictionaryPane.Downloading) {
        Text(
            LookUpText.downloadingTitle(language, name),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.semantics { heading() },
        )
        LinearProgressIndicator(progress = { pane.download.fraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                LookUpText.downloadProgress(pane.download.done, pane.download.total),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(onClick = controller::cancelDownload, shape = Pill, modifier = Modifier.heightIn(min = 44.dp)) { Text("Cancel") }
        }
        SmallLine("It carries on if you close this.")
        return
    }
    Text(
        LookUpText.offerTitle(language, name),
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier.semantics { heading() },
    )
    Text(
        LookUpText.offerText(language, name, state.selection.text, controller.online),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    (pane as? DictionaryPane.Offer)?.failed?.let {
        Text(LookUpText.offerProblem(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
    LookUpText.offerChoices(language, name).forEachIndexed { i, choice ->
        val first = i == 0
        Surface(
            onClick = {
                when {
                    choice.wiktionary -> controller.useWiktionaryInstead()
                    else -> controller.downloadDictionary(compact = choice.compact)
                }
            },
            shape = RoundedCornerShape(18.dp),
            color = if (first) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
            contentColor = if (first) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(choice.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(choice.text, style = MaterialTheme.typography.bodyMedium)
                }
                choice.size?.let { Text(it, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold) }
            }
        }
    }
    SmallLine(LookUpText.offerFootnote(language, name))
}

@Composable
private fun DictionaryTab(state: LookUpState, controller: LookUpController) {
    when (val pane = state.dictionary) {
        is DictionaryPane.Entries -> Definition(state.selection.text, pane, controller)
        DictionaryPane.Loading -> Waiting()
        else -> LookUpText.dictionary(pane, state.selection.text, controller.bookLanguageName)?.let { Notice(it, controller) }
    }
}

@Composable
private fun Definition(word: String, pane: DictionaryPane.Entries, controller: LookUpController) {
    val uri = LocalUriHandler.current
    val definition = pane.definition
    definition.entries.forEach { Entry(word, it, definition.otherLanguage) }
    if (definition.history.isNotEmpty()) {
        // issue #768 — where the word comes from.
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)) { append("Word history ") }
                append(definition.history.joinToString(" "))
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    HorizontalDivider()
    val button = if (definition.dictionaryId != null) "More on Wiktionary" else "Open Wiktionary"
    if (pane.options.isEmpty()) {
        SourceLine(pane.credit, button) { uri.openUri(OnlineLookUp.wiktionaryUrl(word)) }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DictionaryField(pane, controller::showDictionary, Modifier.weight(1f))
            FilledTonalButton(onClick = { uri.openUri(OnlineLookUp.wiktionaryUrl(word)) }, shape = Pill, modifier = Modifier.heightIn(min = 46.dp)) {
                Text("Wiktionary")
            }
        }
        // The field already names the dictionary; the line adds only a licence or "Needs internet".
        val selected = pane.options.firstOrNull { it.id == pane.definition.dictionaryId }
        if (selected == null || !pane.credit.startsWith(selected.name + ",")) SmallLine(pane.credit)
    }
}

/** issue #768 — which dictionary the entries are from, and the others that have the word. */
@Composable
private fun DictionaryField(pane: DictionaryPane.Entries, onPick: (String?) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val menuWidth = rememberFieldMenuWidth()
    val selected = pane.options.firstOrNull { it.id == pane.definition.dictionaryId }
    val label = selected?.name ?: "Wiktionary"
    Box(modifier) {
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = menuWidth.field.semantics {
                role = Role.DropdownList
                contentDescription = "Dictionary: $label"
            },
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = menuWidth.menu.heightIn(max = 360.dp)) {
            pane.options.forEach { option ->
                val current = option.id == pane.definition.dictionaryId
                DropdownMenuItem(
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(option.name, fontWeight = if (current) FontWeight.ExtraBold else FontWeight.SemiBold)
                            Text(option.place, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    trailingIcon = { if (current) Icon(Icons.Filled.Check, contentDescription = "Selected") },
                    onClick = {
                        open = false
                        if (!current) onPick(option.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun Entry(word: String, entry: WordEntry, language: String?) {
    var all by remember(entry) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val heading = LookUpText.partOfSpeech(word, entry, language)
        if (heading.isNotBlank()) {
            Text(heading, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
        val shown = if (all) entry.meanings else entry.meanings.take(LookUpText.MEANINGS_SHOWN)
        shown.forEachIndexed { i, meaning ->
            Row(Modifier.semantics(mergeDescendants = true) {}) {
                if (entry.numbered) {
                    Text(
                        "${i + 1}",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(26.dp),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(meaning.text, style = MaterialTheme.typography.bodyLarge)
                    // issue #768 — narrower meanings, lettered.
                    meaning.sub.take(LookUpText.NARROWER_SHOWN).forEachIndexed { j, sub ->
                        Row {
                            Text(
                                "${'a' + j}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(20.dp),
                            )
                            Text(sub, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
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
