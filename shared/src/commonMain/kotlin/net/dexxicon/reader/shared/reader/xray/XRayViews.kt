package net.dexxicon.reader.shared.reader.xray

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.einkBorder
import net.dexxicon.reader.core.designsystem.theme.einkShadow
import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.component.ChoiceRow

/**
 * issue #811 — the X-Ray button in the reader's top bar, after Add bookmark: filled in while X-Ray
 * is on, like Listen. Off, it asks to turn X-Ray on (the first time) or turns it on; on, it opens the
 * small menu: Underline names (on until the book closes) and All names.
 */
@Composable
fun XRayButton(xray: XRayController, modifier: Modifier = Modifier) {
    val on by xray.on.collectAsState()
    val index by xray.index.collectAsState()
    xray.place.collectAsState().value
    var menu by remember { mutableStateOf(false) }
    Box {
        FilledIconToggleButton(
            checked = on,
            onCheckedChange = { if (on) menu = true else xray.turnOnAsked() },
            modifier = modifier.semantics { contentDescription = XRayText.button(on) },
            colors = IconButtonDefaults.filledIconToggleButtonColors(
                containerColor = Color.Transparent,
                contentColor = LocalContentColor.current,
                checkedContainerColor = MaterialTheme.colorScheme.primary,
                checkedContentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            Icon(Icons.Filled.PersonSearch, contentDescription = null)
        }
        XRayMenu(menu, on, index?.count(xray.pageNow) ?: 0, xray, onDismiss = { menu = false })
    }
}

/** The side column's X-Ray button (iPhone Duo): the same, as a round button. */
@Composable
fun XRaySideButton(xray: XRayController, button: @Composable (active: Boolean, onClick: () -> Unit) -> Unit) {
    val on by xray.on.collectAsState()
    val index by xray.index.collectAsState()
    var menu by remember { mutableStateOf(false) }
    Box {
        button(on) { if (on) menu = true else xray.turnOnAsked() }
        XRayMenu(menu, on, index?.count(xray.pageNow) ?: 0, xray, onDismiss = { menu = false })
    }
}

@Composable
private fun XRayMenu(expanded: Boolean, on: Boolean, count: Int, xray: XRayController, onDismiss: () -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(if (xray.underlines) XRayText.UNDERLINE else XRayText.ON, style = MaterialTheme.typography.bodyLarge)
                    Text(XRayText.UNDERLINE_NOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            trailingIcon = { Switch(checked = on, onCheckedChange = null, modifier = Modifier.padding(start = 12.dp)) },
            onClick = {
                if (on) xray.turnOff() else xray.turnOn()
                onDismiss()
            },
            modifier = Modifier.semantics {
                contentDescription = "${if (xray.underlines) XRayText.UNDERLINE else XRayText.ON}, ${XRayText.UNDERLINE_NOTE}"
            },
        )
        DropdownMenuItem(
            text = { Text(XRayText.ALL_NAMES, style = MaterialTheme.typography.bodyLarge) },
            trailingIcon = {
                Text("$count", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            },
            onClick = {
                onDismiss()
                xray.showAllNames()
            },
        )
    }
}

/**
 * issue #811 — over the page: the reading's progress bar (it shrinks to a small ring at the bottom
 * left after 5 seconds or on its X; a tap on the ring shows it again; gone once the book is read),
 * and after a jump to a mention, the way back.
 */
@Composable
fun BoxScope.XRayOverlay(xray: XRayController) {
    val on by xray.on.collectAsState()
    val progress by xray.progress.collectAsState()
    val back by xray.back.collectAsState()
    // Part 3: while the downloaded model comes, the same bar shows the download (board 1c).
    val model = xray.model?.collectAsState()?.value
    val downloading = on && model != null && model !is XRayModelState.Ready
    val stopped = downloading && (model is XRayModelState.Failed || model is XRayModelState.Absent)
    val reading = downloading || (on && progress.reading && !progress.done)
    // Shown again each time X-Ray is turned on, or the ring is tapped.
    var barShown by rememberSaveable(on) { mutableStateOf(true) }
    var shownAt by remember { mutableStateOf(0) }
    LaunchedEffect(stopped) { if (stopped) barShown = true }
    LaunchedEffect(barShown, shownAt, reading, stopped) {
        // A stopped download stays up, for its Try again.
        if (barShown && reading && !stopped) {
            delay(BAR_SECONDS * 1000L)
            barShown = false
        }
    }
    val b = back
    if (b != null) {
        BackPill(b, xray, Modifier.align(Alignment.BottomCenter))
    } else {
        AnimatedVisibility(
            visible = reading && barShown,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        ) {
            if (downloading && model != null) {
                DownloadBar(model, onRetry = xray::retryDownload, onHide = { barShown = false })
            } else {
                ProgressBar(progress, onHide = { barShown = false })
            }
        }
    }
    if (reading && (!barShown || b != null)) {
        val fraction = if (downloading) downloadFraction(model) else progress.fraction
        val percent = (fraction * 100).toInt().coerceIn(0, 100)
        Ring(
            fraction,
            Modifier.align(Alignment.BottomStart).padding(start = 4.dp).clickable(role = Role.Button) {
                barShown = true
                shownAt++
            }.semantics {
                contentDescription = when {
                    model is XRayModelState.Waiting -> XRayText.WAITING_RING
                    downloading -> XRayText.downloadRing(percent)
                    else -> XRayText.ring(progress.percent)
                }
            },
        )
    }
}

private fun downloadFraction(model: XRayModelState?): Float = when (model) {
    is XRayModelState.Downloading -> model.fraction
    is XRayModelState.Checking -> 1f
    is XRayModelState.Failed -> if (model.total > 0) (model.done.toFloat() / model.total).coerceIn(0f, 1f) else 0f
    else -> 0f
}

/** Board 1c: the model's download, in the reading bar's place; stopped, it says why, with Try again. */
@Composable
private fun DownloadBar(model: XRayModelState, onRetry: () -> Unit, onHide: () -> Unit) {
    val fraction = downloadFraction(model)
    val (head, sub) = when (model) {
        is XRayModelState.Downloading -> XRayText.downloading((fraction * 100).toInt()) to XRayText.downloadingSub(model.done, model.total)
        is XRayModelState.Checking -> XRayText.CHECKING to XRayText.CHECKING_SUB
        is XRayModelState.Failed -> XRayText.DOWNLOAD_STOPPED to XRayText.downloadStopped(model.problem, model.done, model.total)
        // #848: an iPhone waiting for Apple Intelligence: why, and no progress line (Apple doesn't say).
        is XRayModelState.Waiting -> XRayText.WAITING to XRayText.waitingSub(model.reason)
        else -> XRayText.DOWNLOAD_STOPPED to XRayText.downloadStopped(null, 0, 0)
    }
    val stopped = model is XRayModelState.Failed || model is XRayModelState.Absent
    val waiting = model is XRayModelState.Waiting
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = einkShadow(6.dp),
        border = einkBorder(),
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(if (waiting) Icons.Filled.Schedule else Icons.Filled.Download, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(head, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (stopped) {
                    TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 40.dp)) { Text(XRayText.TRY_AGAIN) }
                } else {
                    IconButton(onClick = onHide) {
                        Icon(Icons.Filled.Close, contentDescription = XRayText.HIDE_BAR, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (!stopped && !waiting) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().padding(end = 10.dp),
                    drawStopIndicator = {},
                )
            }
        }
    }
}

@Composable
private fun ProgressBar(progress: XRayProgress, onHide: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = einkShadow(6.dp),
        border = einkBorder(),
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(XRayText.reading(progress.pageReady, progress.percent), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        XRayText.readingSub(progress.pageReady),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onHide) {
                    Icon(Icons.Filled.Close, contentDescription = XRayText.HIDE_BAR, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            LinearProgressIndicator(
                progress = { progress.fraction },
                modifier = Modifier.fillMaxWidth().padding(end = 10.dp),
                drawStopIndicator = {},
            )
        }
    }
}

/** The small ring the progress bar shrinks to: 18dp, in a 40dp tap target. */
@Composable
private fun Ring(fraction: Float, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    Box(modifier.size(40.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(18.dp)) {
            val stroke = 2.5.dp.toPx()
            val inset = stroke / 2
            val arc = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
            drawArc(accent, -90f, 360f * fraction.coerceIn(0f, 1f), false, Offset(inset, inset), arc, style = Stroke(stroke, cap = StrokeCap.Round))
        }
    }
}

/** "Back to Chapter 3, page 112", with an X to stay here: as the reader's other jump pills. */
@Composable
private fun BackPill(back: XRayBack, xray: XRayController, modifier: Modifier = Modifier) {
    Surface(
        shape = Pill,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = einkShadow(6.dp),
        border = einkBorder(),
        modifier = modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = xray::goBack, modifier = Modifier.heightIn(min = 40.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(back.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
            }
            IconButton(onClick = xray::dismissBack) {
                Icon(Icons.Filled.Close, contentDescription = "Stay here", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** issue #811 — the sheets X-Ray opens over the reader: the first-time question and All names. */
@Composable
fun XRaySheets(xray: XRayController) {
    val intro by xray.intro.collectAsState()
    val allNames by xray.allNamesShown.collectAsState()
    val downloadAsk by xray.downloadAsk.collectAsState()
    if (intro) IntroSheet(xray)
    if (downloadAsk) DownloadSheet(xray)
    if (allNames) AllNamesSheet(xray)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IntroSheet(xray: XRayController) {
    // With the phone's AI, the sheet says so, and that it uses more battery (board 1).
    val ai = xray.brain.summaries
    // Part 3: with the downloaded model, it doesn't say the AI is built in, and says it's slower.
    val downloaded = xray.download != null
    // Open all the way: the buttons are at the bottom.
    ModalBottomSheet(
        scrimColor = einkSheetScrim(),
        dragHandle = EinkAwareSheetHandle,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = { xray.introAnswered(false) },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(48.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
            Text(
                XRayText.INTRO_TITLE,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                buildAnnotatedString {
                    val text = XRayText.introText(xray.bookTitle, ai, downloaded)
                    val at = if (xray.bookTitle.isBlank()) -1 else text.indexOf(xray.bookTitle)
                    if (at < 0) {
                        append(text)
                    } else {
                        append(text.substring(0, at))
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(xray.bookTitle) }
                        append(text.substring(at + xray.bookTitle.length))
                    }
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            val icons = listOf(
                Icons.Filled.Lock,
                Icons.Filled.Schedule,
                if (ai) Icons.Filled.BatteryFull else Icons.Filled.Inventory2,
                Icons.Filled.VisibilityOff,
            )
            val points = when {
                ai && downloaded -> XRayText.INTRO_POINTS_DOWNLOADED
                ai -> XRayText.INTRO_POINTS_AI
                else -> XRayText.INTRO_POINTS
            }
            points.forEachIndexed { i, (head, text) ->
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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = { xray.introAnswered(false) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(XRayText.NOT_NOW) }
                Button(onClick = { xray.introAnswered(true) }, shape = Pill, modifier = Modifier.heightIn(min = 48.dp)) { Text(XRayText.TURN_ON) }
            }
        }
    }
}

/**
 * issue #811, part 3 — board 1b, the second sheet on a phone without built-in AI: X-Ray downloads
 * its AI model once, for every book. On mobile data it says so. Not now leaves X-Ray off.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadSheet(xray: XRayController) {
    val files = xray.download ?: return
    val bytes = files.spec.bytes
    val metered = remember { files.metered() }
    ModalBottomSheet(
        scrimColor = einkSheetScrim(),
        dragHandle = EinkAwareSheetHandle,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = { xray.downloadAnswered(false) },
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
                XRayText.DOWNLOAD_TITLE,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.semantics { heading() },
            )
            Text(XRayText.DOWNLOAD_TEXT, style = MaterialTheme.typography.bodyLarge)
            val icons = listOf(Icons.Filled.CloudDownload, Icons.Filled.Storage, Icons.Filled.Lock, Icons.Filled.Schedule)
            XRayText.downloadPoints(bytes).forEachIndexed { i, (head, text) ->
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
                    Text(XRayText.onMobileData(bytes), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = { xray.downloadAnswered(false) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(XRayText.NOT_NOW) }
                Button(onClick = { xray.downloadAnswered(true) }, shape = Pill, modifier = Modifier.heightIn(min = 48.dp)) { Text(XRayText.DOWNLOAD) }
            }
        }
    }
}

/**
 * issue #811 — All names: every name before the reader's page, by kind (tabs only for kinds that
 * have some), most mentioned first. Tapping one opens its card.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AllNamesSheet(xray: XRayController) {
    val index by xray.index.collectAsState()
    xray.place.collectAsState().value
    val groups = index?.allNames(xray.pageNow).orEmpty()
    // issue #897 — without AI there's nothing to go by in a script without capitals.
    val noCapitals = index?.saved?.noCapitals == true && !xray.brain.summaries
    var kind by remember { mutableStateOf<XRayKind?>(null) }
    val selected = groups.firstOrNull { it.kind == kind } ?: groups.firstOrNull()
    ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = xray::hideAllNames) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    XRayText.TITLE,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    XRayText.allNamesSubtitle(xray.bookTitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected == null) {
                Text(if (noCapitals) XRayText.NO_CAPITALS else XRayText.NO_NAMES, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 24.dp))
            } else {
                if (groups.size > 1) {
                    ChoiceRow(
                        options = groups.map { it.kind },
                        selected = selected.kind,
                        label = { k -> XRayText.tab(k, groups.first { it.kind == k }.rows.size) },
                        onSelect = { kind = it },
                    )
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                    items(selected.rows, key = { it.index }) { row ->
                        NameRow(row) { xray.openCard(row.index) }
                        HorizontalDivider()
                    }
                }
            }
            if (selected != null) Small(XRayText.allNamesFooter(xray.brain.summaries), Modifier.padding(bottom = 16.dp))
        }
    }
}

@Composable
private fun NameRow(row: XRayNameRow, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(row.line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${row.mentions}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Small(XRayText.mentionCount(row.mentions))
        }
    }
}

private const val BAR_SECONDS = 5
