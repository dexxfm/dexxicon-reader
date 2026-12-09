package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderGhosting
import net.dexxicon.reader.core.datastore.ReaderPageTurn
import net.dexxicon.reader.core.datastore.ReaderTheme

/**
 * issue #613 — "Page turns" (every theme) and, under the E-ink theme, "Clear ghosting": the
 * same two choices in every reader's settings and in Book defaults.
 */
@Composable
internal fun PageTurnSettings(
    preferences: ReaderDisplayPreferences,
    onChange: ((ReaderDisplayPreferences) -> ReaderDisplayPreferences) -> Unit,
) {
    ReaderChoice(
        title = "Page turns",
        entries = ReaderPageTurn.entries,
        selected = preferences.pageTurn,
        label = { it.label },
        onSelect = { turn -> onChange { it.copy(pageTurn = turn) } },
    )
    SettingNote("E-ink turns the page at once, without the slide.")
    if (preferences.theme == ReaderTheme.EINK) {
        ReaderChoice(
            title = "Clear ghosting",
            entries = ReaderGhosting.entries,
            selected = preferences.clearGhosting,
            label = { it.label },
            onSelect = { g -> onChange { it.copy(clearGhosting = g) } },
        )
        SettingNote("A quick black flash that wipes faint traces of earlier pages.")
    }
}

@Composable
private fun SettingNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/**
 * issue #613 — counts page turns and says when to flash. [turned] is called once per page
 * change; it returns true when the screen should flash black to clear e-ink ghosting.
 */
class GhostingCounter(private val ghosting: () -> ReaderGhosting) {
    private var turns = 0

    fun turned(): Boolean {
        turns++
        return ghosting().flashesOn(turns)
    }
}

/** How long the ghosting flash stays black. */
private const val FLASH_MILLIS = 120L

/**
 * issue #613 — the "Clear ghosting" flash: a full-screen black frame for a moment after every
 * [ReaderGhosting.everyPages]th page change, which makes an e-ink panel redraw every pixel.
 * Only under the E-ink theme; [page] is whatever identifies the page shown (it's the change
 * that counts, not the value). Draw it over the page, inside the reader's own box.
 */
@Composable
fun GhostingFlash(page: Any?, preferences: ReaderDisplayPreferences, modifier: Modifier = Modifier) {
    val on = preferences.theme == ReaderTheme.EINK && preferences.clearGhosting != ReaderGhosting.NEVER
    val ghosting by androidx.compose.runtime.rememberUpdatedState(preferences.clearGhosting)
    val counter = remember { GhostingCounter { ghosting } }
    var flashing by remember { mutableStateOf(false) }
    var seen by remember { mutableIntStateOf(0) }
    LaunchedEffect(page) {
        // The first page shown isn't a turn.
        if (seen++ == 0 || !on) return@LaunchedEffect
        if (counter.turned()) {
            flashing = true
            delay(FLASH_MILLIS)
            flashing = false
        }
    }
    if (flashing) {
        Box(modifier.fillMaxSize().background(Color.Black).clearAndSetSemantics {})
    }
}
