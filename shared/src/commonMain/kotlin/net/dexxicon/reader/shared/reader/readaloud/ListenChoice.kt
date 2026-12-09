package net.dexxicon.reader.shared.reader.readaloud

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import net.dexxicon.reader.shared.reader.readalong.NarrationControls
import net.dexxicon.reader.shared.reader.readalong.readAlongDuration

/**
 * issue #611 — "Read from here" on a book with its own narration, before either is playing: which
 * voice is to read from the selection. The platform has already worked out where for both.
 */
class PendingListen(
    val readAlong: () -> Unit,
    val readAloud: () -> Unit,
)

/** What the reader's Listen button does. */
enum class ListenAction {
    /** Nothing to listen with: no button. */
    NONE,

    /** Read aloud starts from the page. */
    READ_ALOUD,

    /** The book's narration starts from the page (a book only it can read, such as fixed layout). */
    READ_ALONG,

    /** The book has its own narration: "Read along" or "Read aloud" is asked. */
    ASK,

    /** One is reading: it stops. */
    STOP,
}

object Listen {
    /**
     * [readAlong] and [readAloud] are what the open book can be listened with; [narrating] is
     * whether either is reading (its bar is up).
     */
    fun action(readAlong: NarrationControls?, readAloud: NarrationControls?, narrating: Boolean): ListenAction = when {
        readAlong == null && readAloud == null -> ListenAction.NONE
        narrating -> ListenAction.STOP
        readAlong != null && readAloud != null -> ListenAction.ASK
        readAloud == null -> ListenAction.READ_ALONG
        else -> ListenAction.READ_ALOUD
    }
}

/**
 * issue #611 — the Listen button's menu on a book with its own narration: "Read along", the
 * book's narration, or "Read aloud", the device's voice.
 */
@Composable
fun ListenChoiceMenu(
    expanded: Boolean,
    narrationSeconds: Double?,
    onDismiss: () -> Unit,
    onReadAlong: () -> Unit,
    onReadAloud: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Filled.Headphones, contentDescription = null) },
            text = {
                ChoiceText(
                    "Read along",
                    listOfNotNull("The book's own narration", narrationSeconds?.let(::readAlongDuration)).joinToString(" · "),
                )
            },
            onClick = {
                onDismiss()
                onReadAlong()
            },
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null) },
            text = { ChoiceText("Read aloud", "Your device's voice") },
            onClick = {
                onDismiss()
                onReadAloud()
            },
        )
    }
}

@Composable
private fun ChoiceText(title: String, subtitle: String) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
