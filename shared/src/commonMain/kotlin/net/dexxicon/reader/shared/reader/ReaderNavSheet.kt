package net.dexxicon.reader.shared.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.dexxicon.reader.core.designsystem.component.ChoiceRow
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim

/** issue #828 — the tabs of the reader's one sheet for finding a place in the book. */
enum class ReaderNavTab { CHAPTERS, BOOKMARKS, HIGHLIGHTS }

/**
 * issue #828 — which tabs the sheet has, what they say and which one it opens on. EPUB has all
 * three; PDF has no highlights. The sheet opens on the tab last used in the book, and on Chapters
 * the first time. A book with no chapter list opens on Bookmarks instead.
 */
object ReaderNav {
    val EPUB_TABS = ReaderNavTab.entries.toList()
    val PDF_TABS = listOf(ReaderNavTab.CHAPTERS, ReaderNavTab.BOOKMARKS)

    /** The tab's label: Chapters has no count, the others show theirs in parentheses. */
    fun label(tab: ReaderNavTab, bookmarks: Int, highlights: Int): String = when (tab) {
        ReaderNavTab.CHAPTERS -> "Chapters"
        ReaderNavTab.BOOKMARKS -> "Bookmarks ($bookmarks)"
        ReaderNavTab.HIGHLIGHTS -> "Highlights ($highlights)"
    }

    /** The tab the sheet opens on, from the one [last] used in this book (null the first time). */
    fun opening(tabs: List<ReaderNavTab>, last: ReaderNavTab?, hasChapters: Boolean): ReaderNavTab {
        val chosen = last?.takeIf { it in tabs } ?: ReaderNavTab.CHAPTERS
        return if (chosen == ReaderNavTab.CHAPTERS && !hasChapters && ReaderNavTab.BOOKMARKS in tabs) {
            ReaderNavTab.BOOKMARKS
        } else {
            chosen
        }
    }
}

/**
 * issue #828 — the tab last used in each book, for as long as the app runs. [app] is the one
 * the readers share; tests make their own.
 */
class ReaderNavMemory {
    private val tabs = mutableMapOf<String, ReaderNavTab>()

    fun last(book: String): ReaderNavTab? = tabs[book]

    fun used(book: String, tab: ReaderNavTab) {
        tabs[book] = tab
    }

    companion object {
        val app = ReaderNavMemory()
    }
}

/**
 * issue #828 — Chapters, Bookmarks and Highlights in one sheet, opened from one button in the
 * reader's top bar. The tabs are the same track the Look up sheet uses ([ChoiceRow]), but fixed:
 * all of them always on screen, never scrolling, the chosen one shown by its fill (no tick).
 * [content] draws the chosen tab's list. [book] keys the remembered tab (the server and the book).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderNavSheet(
    book: String,
    tabs: List<ReaderNavTab>,
    hasChapters: Boolean,
    bookmarkCount: Int,
    onDismiss: () -> Unit,
    highlightCount: Int = 0,
    content: @Composable (ReaderNavTab) -> Unit,
) {
    val memory = ReaderNavMemory.app
    var tab by remember(book) { mutableStateOf(ReaderNav.opening(tabs, memory.last(book), hasChapters)) }
    // Opened all the way: half open, the current chapter could sit below the visible part when
    // it is near the end of the list (the list scrolls it into view, but only as far as it can).
    ModalBottomSheet(
        scrimColor = einkSheetScrim(),
        dragHandle = EinkAwareSheetHandle,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth()) {
            ChoiceRow(
                options = tabs,
                selected = tab,
                label = { ReaderNav.label(it, bookmarkCount, highlightCount) },
                onSelect = {
                    tab = it
                    memory.used(book, it)
                },
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                scrolls = false,
            )
            content(tab)
        }
    }
}

/**
 * issue #828 — whether a reader's top bar fits the full BACK pill and full-size tools beside it.
 * Each tool takes a 48dp tap row; the rest is the Back pill, the tool pill's ends and the bar's
 * own edges. Calibrated on the old six-tool EPUB bar (issue #488): the arrow alone under 400dp,
 * 40dp tools under 360dp. With fewer tools, BACK keeps its word on any phone.
 */
object ReaderToolFit {
    private const val TOOL = 48
    private const val FULL_BACK_ROOM = 112
    private const val ROUND_BACK_ROOM = 72

    /** Back as the round arrow alone, when [tools] leave no room for the word. */
    fun compactBack(tools: Int, widthDp: Float): Boolean = widthDp < tools * TOOL + FULL_BACK_ROOM

    /** The tools at 40dp, when even the round Back leaves too little room for [tools] at 48dp. */
    fun smallTools(tools: Int, widthDp: Float): Boolean = widthDp < tools * TOOL + ROUND_BACK_ROOM
}
