package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.designsystem.component.ChoiceRowColors
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.einkBorder
import net.dexxicon.reader.core.designsystem.theme.einkShadow
import net.dexxicon.reader.core.model.ReadingProgress
import net.dexxicon.reader.shared.di.AppContainer

/** issue #822 — the two sides of the Track / Peek switch, as the book's page and the reader name them. */
enum class PeekMode(val icon: ImageVector) {
    TRACK(Icons.Filled.Sync),
    PEEK(Icons.Filled.Visibility),
}

/** issue #822 — the switch's labels: "Peek" on the book's page, "Peeking" in the reader while it is. */
fun peekModeLabel(mode: PeekMode, inReader: Boolean): String = when (mode) {
    PeekMode.TRACK -> "Track"
    PeekMode.PEEK -> if (inReader) "Peeking" else "Peek"
}

/** issue #822 — Peek for [serverId]/[bookId] in a reader or the player that [container] serves; null without a book. */
@Composable
fun rememberReaderPeek(container: AppContainer, serverId: String?, bookId: String?, audiobook: Boolean): ReaderPeek? {
    val scope = rememberCoroutineScope()
    return remember(serverId, bookId) {
        if (serverId == null || bookId == null) {
            null
        } else {
            ReaderPeek.of(serverId, bookId, audiobook, container.peekBooks, container.progressRepository, scope)
        }
    }
}

/**
 * issue #822 — the switch floating over the bottom of the page while a book is on Peek and the
 * controls show (and under the player's top bar): Peeking, chosen, and Track. Track asks
 * [ReaderPeek.track]; [here] and [chapterAt] go with it (see there).
 */
@Composable
fun PeekSwitch(
    peek: ReaderPeek,
    modifier: Modifier = Modifier,
    here: () -> ReadingProgress? = { null },
    chapterAt: (PeekPlace) -> String? = { null },
) {
    val tonal = peekTonal(MaterialTheme.colorScheme.surfaceVariant)
    Surface(
        shape = Pill,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shadowElevation = einkShadow(6.dp),
        border = einkBorder(),
        modifier = modifier.semantics { contentDescription = "Progress" },
    ) {
        ChoiceRow(
            options = listOf(PeekMode.PEEK, PeekMode.TRACK),
            selected = PeekMode.PEEK,
            label = { peekModeLabel(it, inReader = true) },
            onSelect = { if (it == PeekMode.TRACK) peek.track(here(), chapterAt) },
            icon = { it.icon },
            wrap = true,
            colors = ChoiceRowColors(
                track = MaterialTheme.colorScheme.surfaceVariant,
                chosen = tonal,
                onChosen = MaterialTheme.colorScheme.onSurface,
            ),
        )
    }
}

/** issue #822 — a tonal fill: the app's teal (mint in the dark) faintly over [under]. */
@Composable
private fun peekTonal(under: Color): Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f).compositeOver(under)

/**
 * issue #822 — "Track from here?", while [peek] asks it: Track from page N, Go back to page M (the
 * reader goes there through [onGoBack]) or Keep peeking. Back or a tap outside keeps peeking.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeekQuestion(peek: ReaderPeek, onGoBack: (ReadingProgress) -> Unit) {
    val question by peek.question.collectAsState()
    val asked = question ?: return
    BasicAlertDialog(onDismissRequest = peek::keepPeeking) {
        Surface(
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(PeekMode.TRACK.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                Text(
                    "Track from here?",
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 16.dp),
                )
                Text(
                    asked.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                )
                Column(Modifier.fillMaxWidth().padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = peek::trackFromHere, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) {
                        Text(asked.trackLabel)
                    }
                    FilledTonalButton(
                        onClick = { peek.goBack()?.let(onGoBack) },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = peekTonal(AlertDialogDefaults.containerColor),
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    ) {
                        Text(asked.backLabel)
                    }
                    TextButton(onClick = peek::keepPeeking, modifier = Modifier.fillMaxWidth()) {
                        Text("Keep peeking")
                    }
                }
            }
        }
    }
}
