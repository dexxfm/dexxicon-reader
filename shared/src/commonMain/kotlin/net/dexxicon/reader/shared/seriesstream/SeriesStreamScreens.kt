package net.dexxicon.reader.shared.seriesstream

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.dexxicon.reader.core.data.REVIEW_MAX_CHARS
import net.dexxicon.reader.core.data.series.StreamQuestion
import net.dexxicon.reader.core.designsystem.component.CoverImage
import net.dexxicon.reader.shared.cawpile.RateWithCawpileButton
import net.dexxicon.reader.shared.endofbook.readLine
import net.dexxicon.reader.shared.sites.SiteBadge
import net.dexxicon.reader.shared.sites.brand

/**
 * issue #612 — the short page between two issues (board 1), and the questions asked over it
 * (boards 5, 6 and 7). [onExit] gets what the page decided once it's done.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SeriesBetweenScreen(
    state: SeriesBetweenState,
    /** issue #802 — the CAWPILE editor, from "Rate with CAWPILE" under the stars. */
    onOpenCawpile: () -> Unit = {},
    onExit: (BetweenExit) -> Unit,
) {
    LaunchedEffect(state.exit) { state.exit?.let(onExit) }
    BackHandler(enabled = state.exit == null) { state.leave() }
    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            if (state.loading || state.exit != null) {
                Box(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    // issue #644 — a slow server can be left too, as Back does.
                    if (state.exit == null) CloseButton(state, Modifier.padding(start = 20.dp, top = 16.dp))
                    Box(Modifier.fillMaxWidth().padding(top = 64.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            } else {
                BetweenPage(state, onOpenCawpile)
            }
        }
    }
    // issue #643 — a dialog put up while the reader still covers the app never shows (iOS).
    val readerClosing by state.readerClosing.collectAsState()
    if (!readerClosing) state.question?.let { QuestionDialog(state, it) }
}

@Composable
private fun BetweenPage(state: SeriesBetweenState, onOpenCawpile: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Turning the page: a swipe the way the comic reads.
    var dragged = 0f
    Column(
        Modifier
            .widthIn(max = 720.dp)
            .fillMaxSize()
            .imePadding()
            .pointerInput(state.rightToLeft) {
                detectHorizontalDragGestures(
                    onDragStart = { dragged = 0f },
                    onDragEnd = {
                        val forward = if (state.rightToLeft) dragged > TURN_PX else dragged < -TURN_PX
                        if (forward) state.turnPage()
                    },
                ) { _, amount -> dragged += amount }
            }
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // issue #644 — Close does what Back does: the run stops here (its review page follows).
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CloseButton(state)
                Text(
                    finishedLine(state.title).uppercase(),
                    style = MaterialTheme.typography.labelLarge,
                    letterSpacing = 0.8.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
            }
            if (state.markedRead) ReadPill(state)
            if (state.ratingOn) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Rate ${state.title}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    StarPicker(state.stars) { state.stars = it }
                    if (state.cawpileOn) RateWithCawpileButton(onOpenCawpile)
                }
            }
            if (state.markedRead && !state.undone) {
                state.siteCards.filter { it.preview.found }.forEach { card ->
                    BetweenCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SiteBadge(card.preview.site.brand(), 34)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("Update ${card.preview.site.label}", fontWeight = FontWeight.Bold)
                                Text(
                                    if (card.on) siteBetweenLine(card.preview.line(state.stars.takeIf { it in 1..5 }), atSeriesEnd = state.seriesEnd) else "Left as it is on ${card.preview.site.label}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = card.on,
                                onCheckedChange = { card.on = it },
                                modifier = Modifier.semantics { contentDescription = "Update ${card.preview.site.label}" },
                            )
                        }
                    }
                }
            }
            if (state.reviewOn) {
                if (state.writing) {
                    OutlinedTextField(
                        value = state.text,
                        onValueChange = { state.text = it.take(REVIEW_MAX_CHARS) },
                        placeholder = { Text("What did you think?") },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).semantics { contentDescription = "Your review of ${state.title}" },
                    )
                } else {
                    TextButton(onClick = { state.writing = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text("Write a review of ${state.title}", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (state.seriesEnd) SeriesEndCard(state) else NextCard(state)
        Row(
            Modifier
                .align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(50))
                .clickable(role = Role.Button, onClick = state::turnPage)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (state.rightToLeft) Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = colors.onSurfaceVariant)
            Text(if (state.seriesEnd) FINISH_HINT else turnPageHint(state.nextTitle), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = colors.onSurfaceVariant)
            if (!state.rightToLeft) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant)
        }
    }
}

/** issue #644 — the run review page's Close (board 4), on the page between issues: leaves it as Back does. */
@Composable
private fun CloseButton(state: SeriesBetweenState, modifier: Modifier = Modifier) {
    FilledTonalIconButton(onClick = state::leave, modifier = modifier) { Icon(Icons.Filled.Close, contentDescription = "Close") }
}

@Composable
private fun ReadPill(state: SeriesBetweenState) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(14.dp), color = colors.surfaceContainerHighest) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!state.undone) Icon(Icons.Filled.Check, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
            Text(
                readLine(state.serverName, state.undone),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).padding(start = 8.dp, top = 10.dp, bottom = 10.dp),
            )
            if (!state.undone) TextButton(onClick = state::undo) { Text("Undo", fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun NextCard(state: SeriesBetweenState) {
    val next = state.next ?: return
    val detail = state.nextDetail
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClickLabel = "Open", onClick = state::turnPage),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.width(64.dp)) {
                CoverImage(coverUrl = detail?.summary?.coverUrl ?: next.issue.coverUrl, contentDescription = null, aspectRatio = 2f / 3f)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("NEXT ISSUE", style = MaterialTheme.typography.labelMedium, letterSpacing = 0.6.sp, fontWeight = FontWeight.Bold, color = colors.onSurfaceVariant)
                Text(state.nextTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    nextIssueLine(detail?.pageCount, next.copy.downloaded, next.copy.serverName.takeIf { next.otherServer }),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

/** issue #635 — in place of the next issue, at the last issue of the series: turning the page finishes the run. */
@Composable
private fun SeriesEndCard(state: SeriesBetweenState) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClickLabel = "Finish", onClick = state::turnPage),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(SERIES_END_KICKER, style = MaterialTheme.typography.labelMedium, letterSpacing = 0.6.sp, fontWeight = FontWeight.Bold, color = colors.onSurfaceVariant)
            Text(state.seriesName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(seriesEndLine(state.title), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

/** Boards 5, 6 and 7 (and This series): asked over the page between issues. */
@Composable
private fun QuestionDialog(state: SeriesBetweenState, question: StreamQuestion) {
    val next = state.next
    val nextTitle = state.nextTitle
    val title: String
    val body: String
    val secondary: String
    val primary: String
    var remembers = false
    when (question) {
        StreamQuestion.THIS_SERIES -> {
            title = THIS_SERIES_TITLE
            body = thisSeriesBody(state.seriesName)
            secondary = "Not in this series"
            primary = "Continue"
        }
        StreamQuestion.GAP -> {
            val gap = next?.gap ?: return
            title = gapTitle(state.seriesName, gap)
            body = gapBody(gap, nextTitle)
            secondary = "Stop here"
            primary = gapContinue(issueShort(next.issue.index, nextTitle))
        }
        StreamQuestion.OTHER_SERVER -> {
            title = OTHER_SERVER_TITLE
            body = otherServerBody(nextTitle, state.serverName, next?.copy?.serverName ?: "another server")
            secondary = "Stop here"
            primary = "Continue"
            remembers = true
        }
        StreamQuestion.DOWNLOAD -> {
            title = DOWNLOAD_TITLE
            body = downloadBody(nextTitle)
            secondary = "Not now"
            primary = "Download"
            remembers = true
        }
    }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(body)
                if (remembers) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Checkbox) { state.remember = !state.remember }
                            .heightIn(min = 44.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = state.remember, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(REMEMBER_CHOICE, style = MaterialTheme.typography.bodyLarge)
                            Text(REMEMBER_WHERE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { state.answer(true) }) { Text(primary, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = { state.answer(false) }) { Text(secondary, fontWeight = FontWeight.Bold) } },
    )
}

/** issue #612 — the full review page when you stop reading a run of issues (board 4). */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SeriesRunReviewScreen(state: SeriesRunReviewState, onClose: () -> Unit) {
    LaunchedEffect(state.done) { if (state.done) onClose() }
    BackHandler { state.notNow() }
    val colors = MaterialTheme.colorScheme
    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalIconButton(onClick = state::notNow) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                    Column(Modifier.weight(1f)) {
                        Text(runHeading(state.issues.size), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
                        runReadLine(state.run.seriesName, state.issues)?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    state.issues.forEachIndexed { i, issue ->
                        Row(Modifier.heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.width(36.dp)) { CoverImage(coverUrl = issue.coverUrl, contentDescription = null, aspectRatio = 2f / 3f) }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(issueTitle(state.run.seriesName, issue.index, issue.title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(runRowLine(issue, last = i == state.issues.lastIndex), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                            SmallStars(issue.stars ?: 0)
                        }
                    }
                }
                if (state.kind == net.dexxicon.reader.core.data.EndReviewKind.BOOK || state.kind == net.dexxicon.reader.core.data.EndReviewKind.SERIES) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(state.reviewLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = state.text,
                            onValueChange = { state.text = it.take(REVIEW_MAX_CHARS) },
                            placeholder = { Text("Write a review (optional)") },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 84.dp).semantics { contentDescription = state.reviewLabel },
                        )
                    }
                }
                state.sites.forEach { (site, issues) ->
                    BetweenCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            net.dexxicon.reader.core.data.sites.ReadingSite.entries.firstOrNull { it.label == site }?.let { SiteBadge(it.brand(), 34) }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("$site updated", fontWeight = FontWeight.Bold)
                                Text(runSiteLine(state.run.seriesName, issues), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                if (state.asking) {
                    Surface(shape = RoundedCornerShape(16.dp), color = colors.surface, border = androidx.compose.foundation.BorderStroke(1.dp, colors.outline)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(RUN_ASK_TITLE, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(RUN_ASK_BODY, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                                OutlinedButton(onClick = { state.answerAsk(always = false) }) { Text("Never show", fontWeight = FontWeight.Bold) }
                                OutlinedButton(onClick = { state.answerAsk(always = true) }) { Text("Always show", fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }
                state.saveError?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                    TextButton(onClick = state::notNow, enabled = !state.saving) { Text("Not now", fontWeight = FontWeight.Bold) }
                    Button(onClick = state::save, enabled = state.canSave && !state.saving) {
                        if (state.saving) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.onPrimary)
                        } else {
                            Text("Save", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BetweenCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

/** Tap star N for N stars. */
@Composable
private fun StarPicker(rating: Int, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (star in 1..5) {
            val filled = star <= rating
            Icon(
                if (filled) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = "Rate $star star${if (star == 1) "" else "s"}",
                tint = if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { onPick(star) }.padding(5.dp).size(34.dp),
            )
        }
    }
}

@Composable
private fun SmallStars(rating: Int) {
    Row(
        Modifier.semantics { contentDescription = if (rating > 0) "$rating star${if (rating == 1) "" else "s"}" else "Not rated" },
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        for (star in 1..5) {
            Icon(
                if (star <= rating) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = null,
                tint = if (star <= rating) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** How far a swipe goes before the page turns, in pixels. */
private const val TURN_PX = 120f
