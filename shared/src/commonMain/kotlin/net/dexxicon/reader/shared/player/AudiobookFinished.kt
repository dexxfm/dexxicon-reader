package net.dexxicon.reader.shared.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import net.dexxicon.reader.shared.di.AppContainer

/** issue #394 — an audiobook, named well enough to show its details. */
data class AudiobookRef(val serverId: String, val bookId: String)

/**
 * issue #394 — sits beside [PlayerScreen]: when the book plays to its end, asks the app to show
 * that book's details and closes the player. A book finishing while no player screen is open
 * moves nobody anywhere.
 */
@Composable
fun CloseWhenBookFinishes(container: AppContainer, onClose: () -> Unit) {
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(container) {
        container.finishedAudiobooks.collect { book ->
            container.requestBookDetail(book)
            close()
        }
    }
}
