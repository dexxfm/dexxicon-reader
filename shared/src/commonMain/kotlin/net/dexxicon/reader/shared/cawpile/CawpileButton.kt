package net.dexxicon.reader.shared.cawpile

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.data.CawpileRatings

/**
 * issue #802 — "Rate with CAWPILE", under the stars on every screen that rates a book: opens the
 * one CAWPILE editor (the one the book page has). Shown for a book on a BookOrbit server with
 * CAWPILE turned on only.
 */
@Composable
fun RateWithCawpileButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(onClick = onClick, modifier = modifier.heightIn(min = 44.dp)) {
        Icon(Icons.Filled.BarChart, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(CawpileTexts.BUTTON)
    }
}

/** issue #802 — the CAWPILE editor hasn't been opened from this screen (or what it saved is shown). */
const val CAWPILE_NOT_OPENED = -1

/** issue #802 — CAWPILE's save count ([CawpileRatings.saveCount]) and the book's last save, read together. */
data class CawpileSaves(val count: Int, val edit: CawpileRatings.Edit?)

/**
 * issue #802 — the stars to show on a screen the CAWPILE editor was opened from ([openedAt]: the
 * save count then), once it's back: the ones the server set from what was saved there, or null
 * when nothing was (closed without saving, or never opened). A removal keeps the stars it left.
 */
fun cawpileStarsOnReturn(openedAt: Int, now: CawpileSaves?): Int? {
    if (openedAt == CAWPILE_NOT_OPENED || now == null || now.count == openedAt) return null
    return now.edit?.stars?.takeIf { it in 1..5 }
}
