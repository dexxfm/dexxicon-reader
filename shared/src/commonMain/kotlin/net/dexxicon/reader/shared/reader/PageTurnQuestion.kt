package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderPageTurn
import net.dexxicon.reader.core.datastore.ReaderTheme
import net.dexxicon.reader.core.designsystem.component.rememberReduceMotion

/**
 * issue #817 — "Choose how pages turn", asked once of a reader who updated with Slide saved.
 * Curl became the default in #814, but builds before it saved Slide with any settings change,
 * so a saved Slide may be a choice or only the old default.
 */
object PageTurnQuestion {
    /**
     * Whether opening this book asks: Slide saved and never answered, in a book that [turnsPages]
     * (a comic, a PDF or EPUB read in pages, not scrolled). Not with the E-ink theme or while the
     * system asks for [reduceMotion] — Curl isn't used then — and those don't count as asked.
     */
    fun asks(preferences: ReaderDisplayPreferences, turnsPages: Boolean, reduceMotion: Boolean): Boolean =
        !preferences.pageTurnAsked &&
            preferences.pageTurn == ReaderPageTurn.SLIDE &&
            preferences.theme != ReaderTheme.EINK &&
            !reduceMotion &&
            turnsPages

    /** "Use Curl" or "Keep Slide": either answers it for good. */
    fun answer(preferences: ReaderDisplayPreferences, useCurl: Boolean): ReaderDisplayPreferences =
        preferences.copy(pageTurn = if (useCurl) ReaderPageTurn.CURL else preferences.pageTurn, pageTurnAsked = true)

    /** A page turn picked in Reading settings or Book defaults is a choice: it's never asked after. */
    fun picked(preferences: ReaderDisplayPreferences, turn: ReaderPageTurn): ReaderDisplayPreferences =
        preferences.copy(pageTurn = turn, pageTurnAsked = true)
}

/**
 * issue #817 — asks [PageTurnQuestion] when a book opens. Back or a tap outside isn't an answer:
 * Slide stays, and it's asked again with the next book, as the online voices question is.
 */
@Composable
internal fun PageTurnQuestionHost(
    preferences: ReaderDisplayPreferences,
    turnsPages: Boolean,
    onUpdatePreferences: suspend ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    val scope = rememberCoroutineScope()
    // Answered or left: not asked again while this book is open.
    var closed by remember { mutableStateOf(false) }
    if (closed || !PageTurnQuestion.asks(preferences, turnsPages, reduceMotion)) return
    PageTurnDialog(
        onAnswer = { useCurl ->
            closed = true
            scope.launch { onUpdatePreferences { PageTurnQuestion.answer(it, useCurl) } }
        },
        onDismiss = { closed = true },
    )
}

/** The question itself, in the same dialog as the online voices one (issue #758). */
@Composable
internal fun PageTurnDialog(onAnswer: (useCurl: Boolean) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose how pages turn") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Curl is the new page turn. The page folds back under your finger, like paper.")
                Text("You're using Slide, which moves the page flat across the screen.")
                Text("You can change this later in Reading settings › Page turns.")
            }
        },
        confirmButton = { TextButton(onClick = { onAnswer(true) }) { Text("Use Curl") } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text("Keep Slide") } },
    )
}
