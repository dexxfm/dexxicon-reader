package net.dexxicon.reader.shared.reader.xray

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.shared.reader.lookup.LookUpController
import net.dexxicon.reader.shared.reader.lookup.LookUpState

/**
 * issue #811 — the Look up sheet's X-Ray tab: the summary so far (with a brain that writes one),
 * what the book's own cast list or glossary says, where the name was first seen, how often it has
 * come up, who or what it's often with, and the reader's own note. All from the pages before the
 * reader's. Without a summary, the simpler card says why (board 8).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun XRayCardTab(state: LookUpState, lookUp: LookUpController) {
    val card = state.xray ?: return
    val xray = lookUp.xray
    val accent = MaterialTheme.colorScheme.primary
    val summaries = xray?.brain?.summaries == true
    val problem = card.summaryProblem
    if (card.summary != null || card.summaryPending || problem != null) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                Text(XRayText.SUMMARY, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = accent)
            }
            when {
                card.summary != null -> {
                    Text(card.summary, style = MaterialTheme.typography.bodyLarge)
                    Small(XRayText.SUMMARY_NOTE)
                }
                card.summaryPending -> Small(XRayText.SUMMARY_PENDING)
                // issue #852 — why there's no summary, with Try again when asking again may work.
                problem != null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        XRayText.summaryProblem(problem),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (problem.tryAgain) {
                        FilledTonalButton(onClick = lookUp::tryAgain, shape = Pill, modifier = Modifier.heightIn(min = 44.dp)) {
                            Text(XRayText.TRY_AGAIN)
                        }
                    }
                }
            }
        }
    } else if (!summaries) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(22.dp))
                Text(xray?.noSummary ?: XRayText.NO_SUMMARY, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    card.fromBook?.let { entry ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(XRayText.FROM_BOOK, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = accent)
            Text(entry.text, style = MaterialTheme.typography.bodyLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Small(entry.source, Modifier.weight(1f))
                if (entry.locatorJson != null && xray != null) {
                    FilledTonalButton(onClick = { xray.goTo(entry.locatorJson) }, shape = Pill, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text(XRayText.OPEN_PAGE)
                    }
                }
            }
        }
    }
    HorizontalDivider()
    val seen = card.firstSeen
    if (seen == null) {
        Text(XRayText.NOTHING_YET, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Labelled(XRayText.FIRST_SEEN, seen.place)
            if (seen.sentence.isNotBlank()) {
                Text(
                    "“${seen.sentence}”",
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Labelled(XRayText.MENTIONED, XRayText.times(card.mentions), Modifier.weight(1f))
            FilledTonalButton(onClick = { lookUp.showMentions(true) }, shape = Pill, modifier = Modifier.heightIn(min = 44.dp)) {
                Text(XRayText.MENTIONS)
            }
        }
    }
    if (card.oftenWith.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(XRayText.OFTEN_WITH, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                card.oftenWith.forEach { other ->
                    Surface(
                        onClick = { xray?.openCard(other) },
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                    ) {
                        Text(other, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                    }
                }
            }
        }
    }
    YourNote(card, xray)
    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Small(XRayText.NO_SPOILERS, Modifier.weight(1f))
        if (xray != null) TextButton(onClick = xray::showAllNames) { Text(XRayText.ALL_NAMES) }
    }
}

/** The reader's own note on the name: shown with a pencil to change it, or "Add a note". */
@Composable
private fun YourNote(card: XRayCard, xray: XRayController?) {
    xray ?: return
    var editing by remember(card.name) { mutableStateOf(false) }
    var draft by remember(card.name, editing) { mutableStateOf(card.yourNote.orEmpty()) }
    when {
        editing -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text(XRayText.YOUR_NOTE) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { editing = false }) { Text("Cancel") }
                FilledTonalButton(
                    onClick = {
                        xray.setNote(card.name, draft)
                        editing = false
                    },
                    shape = Pill,
                ) { Text("Save") }
            }
        }
        card.yourNote != null -> Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    XRayText.YOUR_NOTE,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(card.yourNote, style = MaterialTheme.typography.bodyLarge)
            }
            IconButton(onClick = { editing = true }) { Icon(Icons.Filled.Edit, contentDescription = "Edit note") }
        }
        else -> FilledTonalButton(
            onClick = { editing = true },
            shape = Pill,
            contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
            modifier = Modifier.heightIn(min = 44.dp),
        ) {
            Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(XRayText.ADD_NOTE, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/**
 * issue #811 — the name's mentions in place of the card: newest first, by chapter, only before
 * the reader's page. Tapping one goes there, with a way back (board 10).
 */
@Composable
internal fun XRayMentionsView(state: LookUpState, lookUp: LookUpController) {
    val card = state.xray ?: return
    val xray = lookUp.xray ?: return
    val groups = remember(card) { xray.mentionGroups(card.index) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconButton(onClick = { lookUp.showMentions(false) }) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to ${card.name}")
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                XRayText.mentionsTitle(card.name),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.semantics { heading() },
            )
            Small(XRayText.mentionsSubtitle(card.mentions))
        }
    }
    groups.forEach { group ->
        Text(
            group.heading,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 4.dp),
        )
        group.rows.forEach { row ->
            Row(
                Modifier.fillMaxWidth()
                    .clickable(enabled = row.locatorJson != null) { row.locatorJson?.let(xray::goTo) }
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(boldName(row.sentence, row.name), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Small("p. ${row.page}")
            }
            HorizontalDivider()
        }
    }
}

/** [sentence] with each [name] in it in bold. */
@Composable
private fun boldName(sentence: String, name: String) = buildAnnotatedString {
    var at = 0
    while (at < sentence.length) {
        val next = sentence.indexOf(name, at)
        if (next < 0 || name.isEmpty()) {
            append(sentence.substring(at))
            break
        }
        append(sentence.substring(at, next))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(name) }
        at = next + name.length
    }
}

@Composable
private fun Labelled(label: String, value: String, modifier: Modifier = Modifier) {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(label) }
            append(" ")
            withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(value) }
        },
        style = MaterialTheme.typography.titleSmall,
        modifier = modifier,
    )
}

@Composable
internal fun Small(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}
