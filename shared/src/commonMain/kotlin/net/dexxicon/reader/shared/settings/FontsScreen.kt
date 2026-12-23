package net.dexxicon.reader.shared.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.alphabetically
import net.dexxicon.reader.core.data.font.AvailableFontFamily
import net.dexxicon.reader.core.data.font.BookOrbitFont
import net.dexxicon.reader.core.data.font.DownloadedFontFamily
import net.dexxicon.reader.core.data.font.FontScope
import net.dexxicon.reader.core.data.font.fontFailureReason
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.shared.di.AppContainer

/** A problem to show under the lists, with the action that might fix it. */
internal data class FontNotice(val text: String, val retry: (() -> Unit)? = null)

/** PR #374 — the state behind [FontsScreen]: BookOrbit font families kept on this device. */
internal class FontsState(private val container: AppContainer, private val scope: CoroutineScope) {
    private val library = container.fontLibrary
    val servers: StateFlow<List<Server>> = container.serverRepository.servers
        .map { servers -> servers.filter { it.type == ServerType.BOOKORBIT } }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val downloaded: StateFlow<List<DownloadedFontFamily>> = library.families
    val missing: StateFlow<Set<String>> = library.missingFamilies
    val damaged: StateFlow<Boolean> = library.damaged

    private val _available = MutableStateFlow<List<AvailableFontFamily>>(emptyList())
    val available: StateFlow<List<AvailableFontFamily>> = _available.asStateFlow()
    /** The server whose lists are showing; null until the first search finishes. */
    private val _searched = MutableStateFlow<String?>(null)
    val searched: StateFlow<String?> = _searched.asStateFlow()
    private val _serverId = MutableStateFlow<String?>(null)
    val serverId: StateFlow<String?> = _serverId.asStateFlow()
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()
    private val _downloading = MutableStateFlow<AvailableFontFamily?>(null)
    val downloading: StateFlow<AvailableFontFamily?> = _downloading.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _notice = MutableStateFlow<FontNotice?>(null)
    val notice: StateFlow<FontNotice?> = _notice.asStateFlow()

    init {
        load()
    }

    private fun load() {
        scope.launch {
            try {
                library.load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notice.value = FontNotice("Your downloaded fonts couldn't be loaded.", retry = ::load)
            }
        }
    }

    fun discover(id: String) {
        if (_busy.value) return
        _serverId.value = id
        _available.value = emptyList()
        _searched.value = null
        action(searching = true) {
            val server = requireNotNull(container.serverRepository.get(id)) { "That server is no longer set up." }
            val found = library.discover(server)
            _available.value = found.families
            _searched.value = id
            _notice.value = found.problem?.let { FontNotice(it, retry = { discover(id) }) }
        }
    }

    fun download(family: AvailableFontFamily) = action(downloading = family) {
        val server = requireNotNull(container.serverRepository.get(family.serverId)) { "That server is no longer set up." }
        try {
            library.download(server, family)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException("Couldn't download ${family.name}: ${fontFailureReason(e)}", e)
        }
    }

    fun setEnabled(id: String, enabled: Boolean) = action { library.setEnabled(id, enabled) }

    fun remove(id: String) = action { library.remove(id) }

    fun reset() = action { library.reset() }

    private fun action(
        searching: Boolean = false,
        downloading: AvailableFontFamily? = null,
        block: suspend () -> Unit,
    ) {
        if (_busy.value) return
        _busy.value = true
        _searching.value = searching
        _downloading.value = downloading
        _notice.value = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notice.value = FontNotice(e.message ?: "Something went wrong with the fonts.")
            } finally {
                _busy.value = false
                _searching.value = false
                _downloading.value = null
            }
        }
    }
}

/**
 * PR #374 — Settings › Book Defaults › Fonts: what's downloaded (on/off, remove), then what the
 * chosen BookOrbit server offers, searched as soon as the screen opens.
 */
@Composable
fun FontsScreen(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state = remember { FontsState(container, scope) }
    val servers by state.servers.collectAsState()
    val downloaded by state.downloaded.collectAsState()
    val missing by state.missing.collectAsState()
    val damaged by state.damaged.collectAsState()
    val available by state.available.collectAsState()
    val searched by state.searched.collectAsState()
    val serverId by state.serverId.collectAsState()
    val searching by state.searching.collectAsState()
    val downloading by state.downloading.collectAsState()
    val busy by state.busy.collectAsState()
    val notice by state.notice.collectAsState()
    val selectedId = serverId?.takeIf { id -> servers.any { it.id == id } } ?: servers.firstOrNull()?.id

    LaunchedEffect(selectedId) {
        if (selectedId != null && selectedId != serverId) state.discover(selectedId)
    }

    DefaultsScaffold("Fonts", onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                "Font families from your BookOrbit server, kept on this device. Enabled ones appear " +
                    "at the end of the reader's Font family list.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (damaged) {
                FontNoticeCard(
                    "Your downloaded fonts couldn't be read, so books open with their own fonts for now. " +
                        "Resetting removes the downloaded fonts from this device; you can download them again below.",
                    button = "Reset downloaded fonts",
                    enabled = !busy,
                    onClick = state::reset,
                )
            }
            if (downloaded.isNotEmpty()) {
                FontsHeading("Downloaded")
                Column {
                    downloaded.sortedWith(alphabetically { it.name }).forEach { family ->
                        DownloadedFontRow(family, family.id in missing, busy, state)
                    }
                }
            }
            if (damaged || downloaded.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 6.dp))
            FontsHeading("On the server") {
                if (searching) {
                    CircularProgressIndicator(Modifier.padding(8.dp).size(24.dp), strokeWidth = 3.dp)
                } else if (selectedId != null) {
                    IconButton(enabled = !busy, onClick = { state.discover(selectedId) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh the server's fonts")
                    }
                }
            }
            if (servers.isEmpty()) {
                Text(
                    "Add a BookOrbit server under Settings › Servers to download its fonts.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                if (servers.size > 1) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Server", style = MaterialTheme.typography.titleMedium)
                        ChoiceRow(
                            options = servers.map { it.id },
                            selected = selectedId,
                            label = { id -> servers.firstOrNull { it.id == id }?.displayName.orEmpty() },
                            onSelect = state::discover,
                            enabled = { !busy },
                        )
                    }
                }
                Column {
                    FontScope.entries.forEach { scope ->
                        val families = available.filter { it.scope == scope }
                        if (families.isNotEmpty()) {
                            Text(
                                if (scope == FontScope.SERVER) "SERVER COLLECTION" else "PERSONAL COLLECTION",
                                style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.6.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            families.forEach { family ->
                                val done = downloaded.any {
                                    it.serverId == family.serverId && it.scope == family.scope && it.name == family.name
                                }
                                ServerFontRow(family, done, downloading == family, enabled = !busy && !damaged, state)
                            }
                        }
                    }
                }
                if (searched != null && available.isEmpty() && notice == null) {
                    Text("This server has no font families yet.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            notice?.let { n ->
                FontNoticeCard(n.text, button = n.retry?.let { "Try again" }, enabled = !busy, onClick = { n.retry?.invoke() })
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun FontsHeading(text: String, trailing: @Composable () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.titleLarge.copy(letterSpacing = (-0.4).sp),
            modifier = Modifier.weight(1f),
        )
        trailing()
    }
}

@Composable
private fun FontRowText(name: String, detail: String, detailIsError: Boolean = false, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        Text(
            detail,
            style = MaterialTheme.typography.bodyMedium,
            color = if (detailIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DownloadedFontRow(family: DownloadedFontFamily, missing: Boolean, busy: Boolean, state: FontsState) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FontRowText(
            family.name,
            if (missing) "Files missing: remove it and download it again" else downloadedFontDetail(family),
            detailIsError = missing,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = family.enabled && !missing,
            enabled = !busy && !missing,
            onCheckedChange = { state.setEnabled(family.id, it) },
            modifier = Modifier.semantics { contentDescription = "Enable ${family.name}" },
        )
        IconButton(enabled = !busy, onClick = { state.remove(family.id) }) {
            Icon(Icons.Filled.Delete, contentDescription = "Remove ${family.name}")
        }
    }
}

@Composable
private fun ServerFontRow(
    family: AvailableFontFamily,
    downloaded: Boolean,
    downloading: Boolean,
    enabled: Boolean,
    state: FontsState,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FontRowText(family.name, fontFamilySummary(family.faces), modifier = Modifier.weight(1f))
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        when {
            downloaded -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = muted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Downloaded", style = MaterialTheme.typography.labelLarge, color = muted)
            }
            downloading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 3.dp)
                Spacer(Modifier.width(8.dp))
                Text("Downloading", style = MaterialTheme.typography.bodyMedium, color = muted)
            }
            else -> FilledTonalButton(
                enabled = enabled,
                onClick = { state.download(family) },
                contentPadding = PaddingValues(start = 10.dp, end = 14.dp),
                modifier = Modifier.height(36.dp).semantics { contentDescription = "Download ${family.name}" },
            ) {
                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Download", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun FontNoticeCard(text: String, button: String?, enabled: Boolean, onClick: () -> Unit) {
    val error = MaterialTheme.colorScheme.error
    Surface(
        shape = RoundedCornerShape(16.dp),
        // A tint of the error colour, as in the mockup: quiet in dark mode, unlike errorContainer.
        color = error.copy(alpha = 0.14f).compositeOver(MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = error)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                if (button != null) {
                    OutlinedButton(
                        enabled = enabled,
                        onClick = onClick,
                        border = BorderStroke(1.dp, error),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = error),
                        modifier = Modifier.height(36.dp),
                    ) { Text(button) }
                }
            }
        }
    }
}

internal fun downloadedFontDetail(family: DownloadedFontFamily): String =
    "${family.serverName} · ${if (family.scope == FontScope.SERVER) "Server" else "Personal"}"

/** "4 styles · 380 KB", or "Variable, 2 files · 1.2 MB" when the faces cover weight ranges. */
internal fun fontFamilySummary(faces: List<BookOrbitFont>): String {
    val count = faces.size
    val what = if (faces.any { it.weightMin != null }) {
        "Variable, $count ${if (count == 1) "file" else "files"}"
    } else {
        "$count ${if (count == 1) "style" else "styles"}"
    }
    return "$what · ${fontBytesLabel(faces.sumOf { it.fileSize })}"
}

internal fun fontBytesLabel(bytes: Long): String {
    val kb = (bytes + 512) / 1024
    if (kb < 1024) return "${maxOf(kb, 1)} KB"
    val tenths = (bytes * 10 + 524_288) / 1_048_576
    return "${tenths / 10}.${tenths % 10} MB"
}
