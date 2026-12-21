package net.dexxicon.reader.shared.reader.readaloud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.shared.reader.readalong.NarrationControls
import net.dexxicon.reader.shared.readwise.NewMark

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
     * whether either is reading (its bar is up). issue #870 — [aiOffered]: Read Along (AI) is in the
     * menu (its audiobook paired, or greyed out to say it needs one).
     */
    fun action(
        readAlong: NarrationControls?,
        readAloud: NarrationControls?,
        narrating: Boolean,
        aiOffered: Boolean = false,
    ): ListenAction = when {
        readAlong == null && readAloud == null && !aiOffered -> ListenAction.NONE
        narrating -> ListenAction.STOP
        readAlong != null && readAloud != null -> ListenAction.ASK
        aiOffered && readAloud != null -> ListenAction.ASK
        readAloud == null && readAlong != null -> ListenAction.READ_ALONG
        readAloud == null -> ListenAction.NONE
        else -> ListenAction.READ_ALOUD
    }
}

/** issue #870 — the Listen menu's first item. */
enum class ListenReadAlong {
    /** "Read Along": the book's own narration. */
    NARRATION,

    /** "Read Along (AI)": the paired audiobook, matched on the phone. */
    AI,

    /** "Read Along (AI)", greyed out: the book has no paired audiobook. */
    AI_NEEDS_AUDIOBOOK,
}

/**
 * issue #611, #870 — the Listen button's menu, inside a book: Read Along (the book's own
 * narration, or with Read Along (AI) its paired audiobook) and Read aloud (the phone's voice).
 */
@Composable
fun ListenMenu(
    expanded: Boolean,
    readAlong: ListenReadAlong,
    onDismiss: () -> Unit,
    onReadAlong: () -> Unit,
    onReadAloud: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp).semantics { heading() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Filled.Headphones, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Listen", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val ai = readAlong != ListenReadAlong.NARRATION
        val enabled = readAlong != ListenReadAlong.AI_NEEDS_AUDIOBOOK
        val title = if (ai) "Read Along (AI)" else "Read Along"
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Filled.Headphones, contentDescription = null) },
            text = {
                Column(Modifier.widthIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Column(Modifier.alpha(if (enabled) 1f else DISABLED_ALPHA), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                            if (ai) NewMark()
                        }
                        Text(READ_ALONG_DETAIL, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!enabled) {
                        Text(
                            buildAnnotatedString {
                                append("Needs this book's audiobook. Pair one on the book's page, with ")
                                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Pair with an audiobook") }
                                append(".")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            // The hint stays readable while the item is greyed out.
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            },
            enabled = enabled,
            onClick = {
                onDismiss()
                onReadAlong()
            },
            modifier = (if (enabled && ai) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier)
                .semantics { contentDescription = title + ", " + READ_ALONG_DETAIL + if (enabled) "" else ". Needs this book's audiobook" },
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null) },
            text = { ChoiceText("Read aloud", "Your phone reads the book to you") },
            onClick = {
                onDismiss()
                onReadAloud()
            },
        )
    }
}

private const val READ_ALONG_DETAIL = "Play the audiobook and read along in the book"

/** The greyed-out item, as the mockup: its title and line at 38%, the hint under them at full strength. */
private const val DISABLED_ALPHA = 0.38f

@Composable
private fun ChoiceText(title: String, subtitle: String) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
