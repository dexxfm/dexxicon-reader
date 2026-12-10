package net.dexxicon.reader.shared.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.component.PillButton
import net.dexxicon.reader.core.model.BookDetail
import net.dexxicon.reader.shared.catalog.BookPairing
import net.dexxicon.reader.shared.catalog.PairSwitchSheet
import net.dexxicon.reader.shared.detailForOpening
import net.dexxicon.reader.shared.di.AppContainer

/**
 * issue #617 — "Read the book from Chapter 7" in the player, for an audiobook paired with a
 * book on any server: the book opens at this chapter (or its own place, as the switch setting
 * says) once the player has closed. Nothing shows for an audiobook with no book.
 */
@Composable
fun PairedBookAction(container: AppContainer, state: PlayerUiSnapshot?, onClose: () -> Unit) {
    val serverId = state?.serverId ?: return
    val bookId = state.bookId
    val scope = rememberCoroutineScope()
    val pairing = remember(serverId, bookId) { BookPairing(container, scope) }
    var audiobook by remember(serverId, bookId) { mutableStateOf<BookDetail?>(null) }
    LaunchedEffect(serverId, bookId) {
        val detail = container.detailForOpening(serverId, bookId).detail ?: return@LaunchedEffect
        audiobook = detail
        pairing.load(detail)
    }
    val close by rememberUpdatedState(onClose)
    val position by rememberUpdatedState(state.positionMs)
    val playing by rememberUpdatedState(state.isPlaying)
    val open: (BookDetail) -> Unit = { book ->
        // Reading now, not listening.
        if (playing) container.playerActions?.playPause?.invoke()
        container.requestOpenBook(AudiobookRef(book.summary.serverId, book.summary.id))
        close()
    }
    pairing.question?.let { q ->
        PairSwitchSheet(q, onAnswer = pairing::answer, onDismiss = pairing::dismissQuestion)
    }
    val audio = audiobook ?: return
    if (pairing.pairedBook == null) return
    val chapter = state.currentChapterTitle?.takeIf { it.isNotBlank() }
    Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
        PillButton(
            icon = Icons.AutoMirrored.Filled.MenuBook,
            label = if (chapter != null) "Read the book from $chapter" else "Read the book",
            onClick = { pairing.readBook(position, audio, open) },
        )
    }
}
