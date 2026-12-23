package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.data.lookup.Dictionaries
import net.dexxicon.reader.core.data.lookup.DictionaryDownload
import net.dexxicon.reader.core.data.lookup.DictionaryImport
import net.dexxicon.reader.core.data.lookup.DictionaryKind
import net.dexxicon.reader.core.data.lookup.DictionaryRelease
import net.dexxicon.reader.core.data.lookup.ImportProblem
import net.dexxicon.reader.core.data.lookup.ImportResult
import net.dexxicon.reader.core.data.lookup.LanguageGuess
import net.dexxicon.reader.core.data.lookup.LookUpFailure
import net.dexxicon.reader.core.data.lookup.ReaderDict
import net.dexxicon.reader.core.data.lookup.Shelf
import net.dexxicon.reader.core.data.lookup.ShelfDictionary
import net.dexxicon.reader.core.datastore.LookUpSettings
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.shared.nav.rememberFieldMenuWidth
import net.dexxicon.reader.shared.reader.lookup.LookUpPorts
import net.dexxicon.reader.shared.reader.lookup.LookUpText

/** issue #619, #768 — the state behind [DictionarySettingsScreen] and [DictionaryAddScreen]. */
internal class DictionarySettingsState(private val ports: LookUpPorts, private val scope: CoroutineScope) {
    val settings: StateFlow<LookUpSettings?> = ports.settings.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)
    val shelf: StateFlow<Shelf> = ports.shelf
    val canTranslate: Boolean = ports.translator != null

    /** Every language a translation can go into, by name. */
    private val _languages = MutableStateFlow<List<String>>(emptyList())
    val languages: StateFlow<List<String>> = _languages.asStateFlow()

    /** The translation languages on the phone; null where the phone's own settings have them. */
    private val _downloaded = MutableStateFlow<List<String>?>(null)
    val downloaded: StateFlow<List<String>?> = _downloaded.asStateFlow()
    private val _downloading = MutableStateFlow<Set<String>>(emptySet())
    val downloading: StateFlow<Set<String>> = _downloading.asStateFlow()
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()

    /** issue #768 — a dictionary of your own being read, then waiting to be added. */
    private val _import = MutableStateFlow<ImportStep?>(null)
    val import: StateFlow<ImportStep?> = _import.asStateFlow()

    init {
        scope.launch {
            ports.loadShelf()
            ports.checkForUpdates()
        }
        scope.launch {
            val translator = ports.translator ?: return@launch
            _languages.value = translator.languages().sortedWith(alphabetically(::name))
            refresh()
        }
    }

    private suspend fun refresh() {
        _downloaded.value = ports.translator?.downloaded()?.sortedWith(alphabetically(::name))
    }

    fun name(language: String): String = ports.device.languageName(language)

    /** "English, this device's language", or the language chosen. */
    fun translateInto(settings: LookUpSettings): String =
        settings.translateInto?.let(::name) ?: "${name(ports.device.language())}, this device's language"

    fun setOpenOnSelect(on: Boolean) = act { ports.setOpenOnSelect(on) }
    fun setOnline(on: Boolean) = act { ports.setOnline(on) }
    fun setTranslateInto(language: String?) = act { ports.setTranslateInto(language) }

    // --- Dictionaries ---------------------------------------------------------------------------

    /** The languages reader.dict has, by name; the device's own first. */
    val readerDictLanguages: List<String>
        get() {
            val own = ports.device.language()
            return ReaderDict.SIZES.keys.sortedWith(alphabetically(::name)).sortedByDescending { it == own }
        }

    /** The language "Add a dictionary" starts on: the device's, if reader.dict has it. */
    val firstLanguage: String get() = ports.device.language().takeIf { it in ReaderDict.SIZES } ?: "en"

    fun download(language: String) = act {
        ports.downloadDictionary(language)?.let { _problem.value = LookUpText.offerProblem(it) }
    }

    fun downloadCompact() = act {
        ports.downloadCompact()?.let { _problem.value = LookUpText.offerProblem(it) }
    }

    fun cancel(key: String) = ports.cancelDownload(key)
    fun remove(id: String) = act { ports.removeDictionary(id) }
    fun reorder(language: String, order: List<String>) = act { ports.reorderDictionaries(language, order) }

    /** The language a download under [key] is for. */
    fun languageOf(key: String): String = if (key == Dictionaries.WORDNET_ID) "en" else key.removePrefix(Dictionaries.readerDictId(""))

    fun reading() {
        _problem.value = null
        _import.value = ImportStep.Reading
    }

    fun inspect(files: PickedFiles?) {
        if (files == null) {
            _import.value = null
            return
        }
        _import.value = ImportStep.Reading
        scope.launch {
            _import.value = when (val result = ports.inspectDictionary(files.paths, files.displayName)) {
                is ImportResult.Ready -> ImportStep.Asking(result.import, result.import.language)
                is ImportResult.Failed -> ImportStep.Refused(result.problem)
            }
        }
    }

    fun importLanguage(language: String) = _import.update { (it as? ImportStep.Asking)?.copy(language = language) ?: it }

    fun addImport() {
        val step = _import.value as? ImportStep.Asking ?: return
        _import.value = null
        act { ports.addDictionary(step.import, step.language) }
    }

    fun cancelImport() {
        val step = _import.value
        _import.value = null
        if (step is ImportStep.Asking) act { ports.discardDictionary(step.import) }
    }

    // --- Translation ----------------------------------------------------------------------------

    fun addLanguage(language: String) = act {
        if (language in _downloading.value) return@act
        _downloading.update { it + language }
        val failure = ports.translator?.download(language)
        _downloading.update { it - language }
        _problem.value = failure?.let {
            "${name(language)} couldn't be downloaded. " +
                if (it == LookUpFailure.NO_CONNECTION) "Check your internet connection and try again." else "Try again later."
        }
        refresh()
    }

    fun removeLanguage(language: String) = act {
        ports.translator?.remove(language)
        refresh()
    }

    private fun act(block: suspend () -> Unit) {
        _problem.value = null
        scope.launch { block() }
    }
}

/** issue #768 — adding a dictionary of your own. */
internal sealed interface ImportStep {
    data object Reading : ImportStep
    data class Asking(val import: DictionaryImport, val language: String) : ImportStep
    data class Refused(val problem: ImportProblem) : ImportStep
}

/** issue #619, #768 — Settings › Book Defaults › Dictionary and translation. */
@Composable
internal fun DictionarySettingsScreen(ports: LookUpPorts, onBack: () -> Unit, onAdd: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state = remember(ports) { DictionarySettingsState(ports, scope) }
    val settings by state.settings.collectAsState()
    val shelf by state.shelf.collectAsState()
    val languages by state.languages.collectAsState()
    val downloaded by state.downloaded.collectAsState()
    val downloading by state.downloading.collectAsState()
    val problem by state.problem.collectAsState()
    val current = settings ?: LookUpSettings()

    DefaultsScaffold("Dictionary and translation", onBack) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingRow("Look up a word as soon as it's selected", "When this is off, choose Look up from the menu.") {
                Switch(checked = current.openOnSelect, onCheckedChange = state::setOpenOnSelect)
            }
            SettingRow(
                "Use Wiktionary and Wikipedia",
                "For words no dictionary here has. The word you look up is sent to them. Nothing else from the book is.",
            ) {
                Switch(checked = current.online, onCheckedChange = state::setOnline)
            }
            if (state.canTranslate) {
                LanguageMenu(
                    options = listOf<String?>(null) + languages,
                    selected = current.translateInto,
                    label = { if (it == null) state.translateInto(LookUpSettings()) else state.name(it) },
                    onPick = state::setTranslateInto,
                ) { open ->
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Choose", onClick = open).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            SettingTitle("Translate into")
                            SettingDescription(state.translateInto(current))
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }
            HorizontalDivider()
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Dictionaries", style = MaterialTheme.typography.titleLarge.copy(letterSpacing = (-0.4).sp), modifier = Modifier.semantics { heading() })
                SettingDescription("A book uses the dictionaries for its language, in this order. Hold one and drag it to change the order.")
            }
            DictionaryGroups(shelf, state)
            FilledTonalButton(onClick = onAdd, shape = Pill, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Add a dictionary")
            }
            problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            if (state.canTranslate) {
                HorizontalDivider()
                Text("Translation languages", style = MaterialTheme.typography.titleLarge.copy(letterSpacing = (-0.4).sp))
            }
            val kept = downloaded
            if (kept != null) {
                kept.forEach { language ->
                    SettingRow("${state.name(language)} translation", "About ${LookUpText.LANGUAGE_MB} MB") {
                        RemoveButton("Remove ${state.name(language)} translation") { state.removeLanguage(language) }
                    }
                }
                (downloading - kept.toSet()).forEach { language ->
                    SettingRow("${state.name(language)} translation", "Downloading, about ${LookUpText.LANGUAGE_MB} MB") {
                        CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 3.dp)
                    }
                }
                // English is part of the app.
                val more = languages.filter { it != "en" && it !in kept && it !in downloading }
                if (more.isNotEmpty()) {
                    LanguageMenu(more, selected = null, label = { state.name(it.orEmpty()) }, onPick = { it?.let(state::addLanguage) }) { open ->
                        FilledTonalButton(onClick = open, shape = Pill, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("Add a language")
                        }
                    }
                }
            } else if (state.canTranslate) {
                SettingDescription("Translation languages are kept by the device itself. To remove one, open the Settings app, then Apps, then Translate.")
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** issue #768 — the dictionaries on the device by the books they're for, and those still downloading. */
@Composable
private fun DictionaryGroups(shelf: Shelf, state: DictionarySettingsState) {
    val installed = shelf.dictionaries.map { it.language }
    val waiting = shelf.downloads.keys.map(state::languageOf)
    val groups = (installed + waiting).distinct()
    if (groups.isEmpty() && shelf.loaded) {
        SettingDescription("There are no dictionaries on this device yet.")
    }
    groups.forEach { language ->
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "${state.name(language)} books".uppercase(),
                style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.3.sp),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
            )
            ReorderableDictionaries(shelf.forLanguage(language), shelf, state) { state.reorder(language, it) }
            shelf.downloads.values.filter { state.languageOf(it.key) == language && shelf.dictionaries.none { d -> d.id == it.key } }.forEach { download ->
                DownloadRow(if (download.key == Dictionaries.WORDNET_ID) Dictionaries.WORDNET_NAME else Dictionaries.READER_DICT_NAME, download) {
                    state.cancel(download.key)
                }
            }
        }
    }
}

/** Long-press the handle and drag, as Home's sections and the Servers list do. */
@Composable
private fun ReorderableDictionaries(dictionaries: List<ShelfDictionary>, shelf: Shelf, state: DictionarySettingsState, onOrder: (List<String>) -> Unit) {
    val ids = dictionaries.map { it.id }
    var order by remember(ids) { mutableStateOf(ids) }
    var dragIndex by remember { mutableStateOf<Int?>(null) }
    var dragDelta by remember { mutableStateOf(0f) }
    val rowHeights = remember { mutableStateMapOf<String, Int>() }
    val canMove = ids.size > 1

    order.forEachIndexed { index, id ->
        val dictionary = dictionaries.firstOrNull { it.id == id } ?: return@forEachIndexed
        val dragging = dragIndex == index
        val update = shelf.downloads[id]
        Box(
            Modifier
                .fillMaxWidth()
                .onSizeChanged { rowHeights[id] = it.height }
                .zIndex(if (dragging) 1f else 0f)
                .offset { IntOffset(0, if (dragging) dragDelta.roundToInt() else 0) }
                .then(if (dragging) Modifier.shadow(6.dp) else Modifier)
                .background(if (dragging) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surface)
                .semantics {
                    customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction("Move up") { onOrder(order.moved(index, index - 1)); true })
                        if (index < order.lastIndex) add(CustomAccessibilityAction("Move down") { onOrder(order.moved(index, index + 1)); true })
                    }
                },
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (canMove) {
                    Icon(
                        Icons.Filled.DragHandle,
                        contentDescription = "Drag to reorder",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 12.dp).pointerInput(ids) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { dragIndex = index; dragDelta = 0f },
                                onDragEnd = {
                                    if (dragIndex != null && order != ids) onOrder(order)
                                    dragIndex = null
                                    dragDelta = 0f
                                },
                                onDragCancel = {
                                    order = ids
                                    dragIndex = null
                                    dragDelta = 0f
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    val cur = dragIndex ?: return@detectDragGesturesAfterLongPress
                                    dragDelta += amount.y
                                    val h = rowHeights[order[cur]] ?: return@detectDragGesturesAfterLongPress
                                    if (dragDelta > h / 2 && cur < order.lastIndex) {
                                        order = order.moved(cur, cur + 1)
                                        dragIndex = cur + 1
                                        dragDelta -= h
                                    } else if (dragDelta < -h / 2 && cur > 0) {
                                        order = order.moved(cur, cur - 1)
                                        dragIndex = cur - 1
                                        dragDelta += h
                                    }
                                },
                            )
                        },
                    )
                }
                Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SettingTitle(dictionary.name)
                    SettingDescription(if (update != null) LookUpText.downloadProgress(update.done, update.total) else dictionaryKindLine(dictionary))
                }
                when {
                    update != null -> FilledTonalButton(onClick = { state.cancel(update.key) }, shape = Pill) { Text("Cancel") }
                    id in shelf.newer -> FilledTonalButton(onClick = { state.download(dictionary.language) }, shape = Pill) { Text("Update") }
                }
                RemoveButton("Remove ${dictionary.name}") { state.remove(id) }
            }
        }
    }
}

private fun List<String>.moved(from: Int, to: Int): List<String> = toMutableList().apply { add(to, removeAt(from)) }

/** "Full dictionary · 63 MB". */
private fun dictionaryKindLine(dictionary: ShelfDictionary): String {
    val kind = when (dictionary.kind) {
        DictionaryKind.READER_DICT -> "Full dictionary"
        DictionaryKind.WORDNET -> "Compact dictionary"
        DictionaryKind.OWN -> "Added by you"
    }
    return listOfNotNull(kind, LookUpText.size(dictionary.bytes)).joinToString(" · ")
}

@Composable
private fun DownloadRow(name: String, download: DictionaryDownload, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                SettingTitle(name)
                SettingDescription(LookUpText.downloadProgress(download.done, download.total))
            }
            FilledTonalButton(onClick = onCancel, shape = Pill) { Text("Cancel") }
        }
        LinearProgressIndicator(progress = { download.fraction }, modifier = Modifier.fillMaxWidth())
    }
}

/** issue #768 — Settings › … › Dictionary and translation › Add a dictionary. */
@Composable
internal fun DictionaryAddScreen(ports: LookUpPorts, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state = remember(ports) { DictionarySettingsState(ports, scope) }
    val shelf by state.shelf.collectAsState()
    val problem by state.problem.collectAsState()
    val import by state.import.collectAsState()
    var language by remember { mutableStateOf(state.firstLanguage) }
    val pick = rememberDictionaryFilePicker(onBusy = state::reading, onPicked = state::inspect)

    DefaultsScaffold("Add a dictionary", onBack) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Language", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LanguageMenu(state.readerDictLanguages, selected = language, label = { state.name(it.orEmpty()) }, onPick = { it?.let { language = it } }) { open ->
                    DropdownField(state.name(language), "Language", open)
                }
            }
            val readerDict = shelf.dictionaries.firstOrNull { it.id == Dictionaries.readerDictId(language) }
            val name = state.name(language)
            DictionaryCard(
                title = "Full dictionary",
                recommended = true,
                text = if (language == "en") {
                    "1.5 million words, with pronunciations and word histories."
                } else {
                    "$name words explained in $name, with pronunciations and word histories."
                },
                source = ReaderDict.CREDIT,
                size = LookUpText.size(readerDict?.bytes ?: ReaderDict.SIZES[language]),
                here = readerDict != null,
                newer = readerDict != null && readerDict.id in shelf.newer,
                download = shelf.downloads[Dictionaries.readerDictId(language)],
                onDownload = { state.download(language) },
                onCancel = { state.cancel(Dictionaries.readerDictId(language)) },
            )
            if (language == "en") {
                DictionaryCard(
                    title = "Compact dictionary",
                    recommended = false,
                    text = "Fewer words and no pronunciations, at a sixth of the size.",
                    source = "Open English WordNet, the dictionary in 2.4.0.",
                    size = LookUpText.size(DictionaryRelease.WORDNET_2026.bytes),
                    here = shelf.dictionaries.any { it.id == Dictionaries.WORDNET_ID },
                    newer = false,
                    download = shelf.downloads[Dictionaries.WORDNET_ID],
                    onDownload = state::downloadCompact,
                    onCancel = { state.cancel(Dictionaries.WORDNET_ID) },
                )
            }
            problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            HorizontalDivider()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Your own dictionary", style = MaterialTheme.typography.titleLarge.copy(letterSpacing = (-0.4).sp), modifier = Modifier.semantics { heading() })
                SettingDescription(
                    "Add a dictionary in StarDict format, which many reading apps use. It can be in any language, or between two " +
                        "languages. Choose its .zip file, or its .ifo, .idx and .dict files together.",
                )
                FilledTonalButton(onClick = pick, enabled = import == null, shape = Pill, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(if (import == ImportStep.Reading) "Reading the dictionary…" else "Choose files")
                }
                (import as? ImportStep.Refused)?.let { refused ->
                    Text(
                        when (refused.problem) {
                            ImportProblem.NOT_STARDICT -> "That isn't a StarDict dictionary. Choose its .zip file, or its .ifo, .idx and .dict files together."
                            ImportProblem.DAMAGED -> "That dictionary is damaged or incomplete, so it can't be added."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    (import as? ImportStep.Asking)?.let { ImportSheet(it, state) }
}

@Composable
private fun DictionaryCard(
    title: String,
    recommended: Boolean,
    text: String,
    source: String,
    size: String?,
    here: Boolean,
    newer: Boolean,
    download: DictionaryDownload?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f).semantics { heading() })
                if (recommended) {
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(
                            "Recommended",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            Text(text, style = MaterialTheme.typography.bodyLarge)
            SettingDescription(source)
            if (download != null) {
                LinearProgressIndicator(progress = { download.fraction }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingDescription(LookUpText.downloadProgress(download.done, download.total), Modifier.weight(1f))
                    FilledTonalButton(onClick = onCancel, shape = Pill, modifier = Modifier.heightIn(min = 44.dp)) { Text("Cancel") }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(size.orEmpty(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    when {
                        newer -> Button(onClick = onDownload, shape = Pill, modifier = Modifier.heightIn(min = 44.dp)) { Text("Update") }
                        here -> FilledTonalButton(onClick = {}, enabled = false, shape = Pill, modifier = Modifier.heightIn(min = 44.dp)) {
                            Text("On this device")
                        }
                        else -> Button(onClick = onDownload, shape = Pill, modifier = Modifier.heightIn(min = 44.dp)) { Text("Download") }
                    }
                }
            }
        }
    }
}

/** issue #768 — "Add this dictionary?", with the books it's for. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportSheet(step: ImportStep.Asking, state: DictionarySettingsState) {
    ModalBottomSheet(
        scrimColor = einkSheetScrim(),
        dragHandle = EinkAwareSheetHandle,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = state::cancelImport,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Add this dictionary?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(step.import.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                SettingDescription(
                    listOfNotNull("${formatCount(step.import.words)} words", LookUpText.size(step.import.bytes), step.import.fileName).joinToString(" · "),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Use it for books in", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val languages = LanguageGuess.LANGUAGES.sortedWith(alphabetically(state::name))
                LanguageMenu(languages, selected = step.language, label = { state.name(it.orEmpty()) }, onPick = { it?.let(state::importLanguage) }) { open ->
                    DropdownField(state.name(step.language), "Use it for books in", open)
                }
                SettingDescription("StarDict files don't say which language they're for, so this is a guess from its words. Change it if it's wrong.")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = state::cancelImport, shape = Pill, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Cancel") }
                Button(onClick = state::addImport, shape = Pill, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Add") }
            }
        }
    }
}

/** "42,000". */
private fun formatCount(count: Int): String = count.toString().reversed().chunked(3).joinToString(",").reversed()

/** An outlined field that opens a list, as the look-up sheet's language fields do. */
@Composable
private fun DropdownField(label: String, description: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().semantics {
            role = Role.DropdownList
            contentDescription = "$description: $label"
        },
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
    }
}

@Composable
private fun RemoveButton(description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(Icons.Filled.Delete, contentDescription = description) }
}

/** A list of languages that opens from [field], as wide as it. */
@Composable
private fun LanguageMenu(
    options: List<String?>,
    selected: String?,
    label: (String?) -> String,
    onPick: (String?) -> Unit,
    field: @Composable (open: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val menuWidth = rememberFieldMenuWidth()
    Box {
        Box(menuWidth.field) { field { open = true } }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = menuWidth.menu.heightIn(max = 400.dp)) {
            options.forEach { option ->
                val current = option == selected
                DropdownMenuItem(
                    text = { Text(label(option), fontWeight = if (current) FontWeight.ExtraBold else FontWeight.SemiBold) },
                    trailingIcon = { if (current) Icon(Icons.Filled.Check, contentDescription = "Selected") },
                    onClick = {
                        open = false
                        onPick(option)
                    },
                )
            }
        }
    }
}
