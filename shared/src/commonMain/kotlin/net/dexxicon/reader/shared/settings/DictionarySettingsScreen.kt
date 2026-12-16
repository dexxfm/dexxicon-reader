package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.lookup.DictionaryState
import net.dexxicon.reader.core.data.lookup.LookUpFailure
import net.dexxicon.reader.core.datastore.LookUpSettings
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.shared.nav.rememberFieldMenuWidth
import net.dexxicon.reader.shared.reader.lookup.LookUpPorts
import net.dexxicon.reader.shared.reader.lookup.LookUpText

/** issue #619 — the state behind [DictionarySettingsScreen]. */
internal class DictionarySettingsState(private val ports: LookUpPorts, private val scope: CoroutineScope) {
    val settings: StateFlow<LookUpSettings?> = ports.settings.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)
    val dictionary: StateFlow<DictionaryState> = ports.dictionaryState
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

    init {
        scope.launch { ports.findDictionary() }
        scope.launch {
            val translator = ports.translator ?: return@launch
            _languages.value = translator.languages().sortedBy(::name)
            refresh()
        }
    }

    private suspend fun refresh() {
        _downloaded.value = ports.translator?.downloaded()?.sortedBy(::name)
    }

    fun name(language: String): String = ports.device.languageName(language)

    /** "English, this device's language", or the language chosen. */
    fun translateInto(settings: LookUpSettings): String =
        settings.translateInto?.let(::name) ?: "${name(ports.device.language())}, this device's language"

    fun setOpenOnSelect(on: Boolean) = act { ports.setOpenOnSelect(on) }
    fun setOnline(on: Boolean) = act { ports.setOnline(on) }
    fun setTranslateInto(language: String?) = act { ports.setTranslateInto(language) }
    fun removeDictionary() = act { ports.removeDictionary() }

    fun downloadDictionary() = act {
        ports.downloadDictionary()?.let { _problem.value = LookUpText.offerProblem(it) }
    }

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

/** issue #619 — Settings › Book Defaults › Dictionary and translation. */
@Composable
internal fun DictionarySettingsScreen(ports: LookUpPorts, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state = remember(ports) { DictionarySettingsState(ports, scope) }
    val settings by state.settings.collectAsState()
    val dictionary by state.dictionary.collectAsState()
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
            SettingRow("Use Wiktionary and Wikipedia", "The word you look up is sent to them. Nothing else from the book is.") {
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
            Text("On this device", style = MaterialTheme.typography.titleLarge.copy(letterSpacing = (-0.4).sp))
            when (val here = dictionary) {
                DictionaryState.Absent -> SettingRow("English dictionary", "About 10 MB to download") {
                    FilledTonalButton(onClick = state::downloadDictionary, shape = Pill) { Text("Download") }
                }
                is DictionaryState.Downloading -> SettingRow("English dictionary", "Downloading") {
                    CircularProgressIndicator(progress = { here.fraction }, modifier = Modifier.padding(12.dp).size(24.dp), strokeWidth = 3.dp)
                }
                is DictionaryState.Ready -> SettingRow("English dictionary", fontBytesLabel(here.bytes)) {
                    RemoveButton("Remove the English dictionary", state::removeDictionary)
                }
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
            } else if (state.canTranslate) {
                SettingDescription("Translation languages are kept by the device itself. To remove one, open the Settings app, then Apps, then Translate.")
            }
            problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            if (kept != null) {
                // English is part of the app.
                val more = languages.filter { it != "en" && it !in kept && it !in downloading }
                if (more.isNotEmpty()) {
                    LanguageMenu(more, selected = null, label = { state.name(it.orEmpty()) }, onPick = { it?.let(state::addLanguage) }) { open ->
                        FilledTonalButton(onClick = open, shape = Pill, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("Add a language")
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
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
