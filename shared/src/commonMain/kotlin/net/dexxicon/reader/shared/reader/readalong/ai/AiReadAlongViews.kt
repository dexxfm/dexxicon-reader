package net.dexxicon.reader.shared.reader.readalong.ai

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.einkBorder
import net.dexxicon.reader.core.designsystem.theme.einkShadow
import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.shared.reader.readalong.NarrationLabels
import net.dexxicon.reader.shared.reader.readalong.NarrationOverlay
import net.dexxicon.reader.shared.reader.readalong.NarrationPlace
import net.dexxicon.reader.shared.reader.readalong.ReadAlongUiState
import net.dexxicon.reader.shared.reader.readalong.readAlongDuration
import net.dexxicon.reader.shared.reader.xray.XRayDownloadProblem
import net.dexxicon.reader.shared.reader.xray.XRayModelState

/** issue #870 — Read Along (AI)'s words, as the mockups have them. */
object AiReadAlongText {
    const val TITLE = "Read-along"
    const val WAITING_FOR_MODEL = "Shading starts once the model is ready"
    const val MATCHING = "Matching to the book… a few seconds"
    const val MATCHING_HERE = "Matching from here… a few seconds"
    const val CATCHING_UP = "Shading is catching up…"

    fun detail(shade: AiShade, state: ReadAlongUiState): String {
        val chapterLeft = "${readAlongDuration(state.chapterLeftSeconds)} left in this chapter"
        return state.error ?: when (shade) {
            AiShade.WAITING_FOR_MODEL -> WAITING_FOR_MODEL
            AiShade.MATCHING -> MATCHING
            AiShade.MATCHING_HERE -> MATCHING_HERE
            AiShade.CATCHING_UP -> CATCHING_UP
            AiShade.NO_MATCH, AiShade.UNAVAILABLE -> "Playing without shading · $chapterLeft"
            AiShade.SHADING -> "$chapterLeft · ${readAlongDuration(state.bookLeftSeconds)} in the book"
        }
    }

    fun busy(shade: AiShade): Boolean = shade == AiShade.MATCHING || shade == AiShade.MATCHING_HERE || shade == AiShade.CATCHING_UP

    const val NO_MATCH_NOTE = "This audiobook doesn't seem to match this book. It may be a different edition or a translation, so it plays without shading."
    const val BEHIND_NOTE = "At 2× this phone can't match the audiobook as fast as it plays. Shading comes back when it catches up."

    fun behindNote(speed: Float): String =
        if (speed >= 1.95f) BEHIND_NOTE else "At ${speedText(speed)}× this phone can't match the audiobook as fast as it plays. Shading comes back when it catches up."

    private fun speedText(speed: Float): String {
        val tenths = (speed * 10 + 0.5f).toInt()
        return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
    }

    const val DOWNLOAD_TITLE = "Download the listening model?"
    const val DOWNLOAD_TEXT = "To shade the book as the audiobook plays, this phone listens to the narration and matches it to the text. " +
        "It needs a small listening model, downloaded once and used for every book."

    fun downloadPoints(bytes: Long): List<Pair<String, String>> = listOf(
        "A ${size(bytes)} download." to "Best on Wi-Fi. The audiobook can play while it downloads.",
        "Takes ${size(bytes)} of space." to "You can remove it later in Settings.",
        "Stays on your phone." to "The audiobook and the book are never sent anywhere.",
        "Uses a little more battery as it plays." to "What's matched is kept, so listening again needs nothing more.",
    )

    fun onMobileData(bytes: Long): String = "You're on mobile data. The download uses ${size(bytes)} of it."

    fun downloading(percent: Int): String = "Downloading the listening model · $percent%"
    fun downloadingSub(done: Long, total: Long): String = "${size(done)} of ${size(total)}. The audiobook plays meanwhile."
    const val CHECKING = "Checking the listening model"
    const val CHECKING_SUB = "Almost ready. The audiobook plays meanwhile."
    const val STOPPED = "The listening model didn't finish downloading"

    fun stopped(problem: XRayDownloadProblem?, done: Long): String = when (problem) {
        XRayDownloadProblem.SPACE -> "There isn't enough free space."
        XRayDownloadProblem.DAMAGED -> "The file came down damaged. Try again to download it again."
        XRayDownloadProblem.SERVER -> "The download site didn't answer. Try again later."
        XRayDownloadProblem.NETWORK -> if (done > 0) "The connection dropped. Try again to carry on from ${size(done)}." else "The connection dropped. Try again."
        null -> "Try again to download it."
    }

    /** Settings › Book Defaults' row. */
    const val SETTINGS_TITLE = "Read Along (AI) listening model"

    fun settingsLine(bytes: Long): String = "Whisper base · ${size(bytes)}. Read Along (AI) uses it to match audiobooks to their books."

    /** Settings › Audiobooks › Books and their audiobooks' switch. */
    const val SWITCH_TITLE = "Read Along (AI) for paired audiobooks"
    const val SWITCH_TEXT = "Adds Read Along (AI) to the Listen button inside a book whose audiobook is paired. " +
        "This phone matches the narration to the text as it plays, and shades each sentence. Nothing is sent anywhere."

    /** "60 MB": sizes as the mockups write them, rounded. */
    fun size(bytes: Long): String {
        val mb = (bytes + 500_000) / 1_000_000
        if (mb < 1000) return "$mb MB"
        val tenths = (bytes + 50_000_000) / 100_000_000
        return "${tenths / 10}.${tenths % 10} GB"
    }
}

/**
 * issue #870 — Read Along (AI)'s narration bar (the same bar and pill as read-along's), with its
 * download and its notes over it.
 */
@Composable
fun AiReadAlongOverlay(
    controller: AiReadAlongController,
    chromeVisible: Boolean,
    coverUrl: String?,
    bookTitle: String,
    place: NarrationPlace,
    modifier: Modifier = Modifier,
) {
    val shade by controller.shade.collectAsState()
    val state by controller.state.collectAsState()
    val note by controller.note.collectAsState()
    val model by controller.model.state.collectAsState()
    var barHidden by remember { mutableStateOf(false) }
    val downloading = state.active && model !is XRayModelState.Ready && model !is XRayModelState.Absent
    LaunchedEffect(model is XRayModelState.Failed) { if (model is XRayModelState.Failed) barHidden = false }
    val labels = NarrationLabels(
        title = AiReadAlongText.TITLE,
        detail = { AiReadAlongText.detail(shade, it) },
        pill = { "${readAlongDuration(it.chapterLeftSeconds)} left" },
        pillDescription = {
            (if (it.playing) "Pause the audiobook, " else "Play the audiobook, ") +
                "${readAlongDuration(it.chapterLeftSeconds)} left in this chapter"
        },
        optionsButton = "Read-along options",
        optionsTitle = "Read-along",
        optionsSubtitle = listOfNotNull(
            bookTitle.takeIf { it.isNotBlank() },
            "audiobook, ${readAlongDuration(controller.audiobook.durationMs / 1000.0)}",
        ).joinToString(" · "),
        keepScreenOnDetail = "While the audiobook plays in the book",
        busy = { AiReadAlongText.busy(shade) },
    )
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedVisibility(visible = state.active && note != null, enter = fadeIn(), exit = fadeOut()) {
            val n = note
            if (n != null) {
                NoteCard(
                    icon = if (n == AiNote.BEHIND) Icons.Filled.Speed else Icons.Filled.Info,
                    text = if (n == AiNote.BEHIND) AiReadAlongText.behindNote(state.speed) else AiReadAlongText.NO_MATCH_NOTE,
                    onOk = controller::dismissNote,
                )
            }
        }
        AnimatedVisibility(visible = downloading && !barHidden && note == null, enter = fadeIn(), exit = fadeOut()) {
            DownloadBar(model, onRetry = controller::retryDownload, onHide = { barHidden = true })
        }
        NarrationOverlay(
            controller = controller,
            labels = labels,
            chromeVisible = chromeVisible,
            coverUrl = coverUrl,
            place = place,
        )
    }
}

@Composable
private fun CardSurface(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = einkShadow(6.dp),
        border = einkBorder(),
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
            .widthIn(max = 600.dp)
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) { content() }
}

/** The no-match and slow-phone notes: an icon, what happened, and OK. */
@Composable
private fun NoteCard(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, onOk: () -> Unit) {
    CardSurface {
        Row(
            Modifier.padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f), modifier = Modifier.size(28.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                }
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onOk, modifier = Modifier.heightIn(min = 40.dp)) { Text("OK") }
        }
    }
}

/** The listening model's download, over the narration bar while the audiobook plays unshaded. */
@Composable
private fun DownloadBar(model: XRayModelState, onRetry: () -> Unit, onHide: () -> Unit) {
    val fraction = when (model) {
        is XRayModelState.Downloading -> model.fraction
        is XRayModelState.Checking -> 1f
        is XRayModelState.Failed -> if (model.total > 0) (model.done.toFloat() / model.total).coerceIn(0f, 1f) else 0f
        else -> 0f
    }
    val (head, sub) = when (model) {
        is XRayModelState.Downloading -> AiReadAlongText.downloading((fraction * 100).toInt()) to AiReadAlongText.downloadingSub(model.done, model.total)
        is XRayModelState.Checking -> AiReadAlongText.CHECKING to AiReadAlongText.CHECKING_SUB
        is XRayModelState.Failed -> AiReadAlongText.STOPPED to AiReadAlongText.stopped(model.problem, model.done)
        else -> AiReadAlongText.STOPPED to AiReadAlongText.stopped(null, 0)
    }
    val stopped = model is XRayModelState.Failed
    CardSurface {
        Column(Modifier.padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Filled.Download, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(head, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (stopped) {
                    TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 40.dp)) { Text("Try again") }
                } else {
                    IconButton(onClick = onHide) {
                        Icon(Icons.Filled.Close, contentDescription = "Hide", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (!stopped) {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().padding(end = 10.dp), drawStopIndicator = {})
            }
        }
    }
}

/**
 * issue #870 — the sheet asking to download the listening model, the first time Read Along (AI)
 * is chosen. On mobile data it says so. Not now leaves the audiobook unplayed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiReadAlongSheets(controller: AiReadAlongController) {
    val ask by controller.downloadAsk.collectAsState()
    if (!ask) return
    val bytes = controller.model.spec.bytes
    val metered = remember { controller.model.metered() }
    ModalBottomSheet(
        scrimColor = einkSheetScrim(),
        dragHandle = EinkAwareSheetHandle,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = { controller.downloadAnswered(false) },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(48.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Download, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
            Text(
                AiReadAlongText.DOWNLOAD_TITLE,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.semantics { heading() },
            )
            Text(AiReadAlongText.DOWNLOAD_TEXT, style = MaterialTheme.typography.bodyLarge)
            val icons = listOf(Icons.Filled.CloudDownload, Icons.Filled.Storage, Icons.Filled.Lock, Icons.Filled.BatteryFull)
            AiReadAlongText.downloadPoints(bytes).forEachIndexed { i, (head, text) ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Icon(icons[i], contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(head) }
                            append(" ")
                            withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(text) }
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (metered) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Icon(Icons.Filled.SignalCellularAlt, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(22.dp))
                    Text(AiReadAlongText.onMobileData(bytes), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = { controller.downloadAnswered(false) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Not now") }
                Button(onClick = { controller.downloadAnswered(true) }, shape = Pill, modifier = Modifier.heightIn(min = 48.dp)) { Text("Download") }
            }
        }
    }
}
