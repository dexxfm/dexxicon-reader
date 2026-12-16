package net.dexxicon.reader.feature.reader.epub

import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.serverapi.annotation.EpubPackage
import net.dexxicon.reader.core.serverapi.annotation.epubSelectionCfiScript
import net.dexxicon.reader.shared.reader.lookup.LookUpController
import net.dexxicon.reader.shared.reader.lookup.LookUpSelection
import org.json.JSONTokener
import org.json.JSONException
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import java.io.IOException
import java.util.UUID

/**
 * issue #726 — whether a text selection has the page to itself: once the finger that made it
 * lifts, until nothing is selected. Later touches, such as a scroll, don't bring the controls back.
 */
internal fun selectionHasPage(already: Boolean, textSelected: Boolean, fingerDown: Boolean): Boolean =
    textSelected && (already || !fingerDown)

/**
 * The text-selection menu. "Highlight" reads the current selection from the navigator and hands
 * the [Locator] to [onHighlight]; issue #619 — "Look up" (or "Translate", for more than a few
 * words) opens the sheet over the page, and "Copy" is here because a custom menu replaces the
 * phone's own.
 *
 * issue #495 — and "Read from here", when the book has narration: [readFromHere] gives
 * what to run then (null hides the item), while the selection is still there to read.
 */
class HighlightSelectionCallback(
    private val activity: FragmentActivity,
    private val navigator: () -> EpubNavigatorFragment?,
    private val publication: Publication,
    /** The selection, its exact place (null when that can't be verified) and a note to go with it. */
    private val onHighlight: (Locator, String?, String?) -> Unit,
    private val readFromHere: () -> (suspend (EpubNavigatorFragment) -> Unit)? = { null },
    /** issue #726 — whether text is selected: true once the menu comes up, false once it goes. */
    private val onSelectingChange: (Boolean) -> Unit = {},
    /** issue #619 — the dictionary and translation sheet. */
    private val lookUp: LookUpController,
) : ActionMode.Callback {
    private var mode: ActionMode? = null

    /** What [LookUpController.menuLabel] said about the text selected now; null until it's read. */
    private var lookUpLabel: String? = null

    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
        this.mode = mode
        lookUpLabel = null
        menu.add(0, MENU_LOOK_UP, 0, "Look up")
        menu.add(0, MENU_HIGHLIGHT, 1, "Highlight")
        menu.add(0, MENU_COPY, 2, "Copy")
        if (readFromHere() != null) menu.add(0, MENU_READ_FROM_HERE, 3, "Read from here")
        onSelectingChange(true)
        activity.lifecycleScope.launch { followSelection(mode) }
        return true
    }

    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
        val item = menu.findItem(MENU_LOOK_UP) ?: return false
        val shown = lookUpLabel
        if (shown == null || item.title == shown) return false
        // A new item: the phone's menu doesn't notice the old one's title changing.
        menu.removeItem(MENU_LOOK_UP)
        menu.add(0, MENU_LOOK_UP, 0, shown)
        return true
    }

    /**
     * A word is looked up and a passage translated, so the item is renamed as the selection's
     * handles move. The page moves the menu by itself then and tells nobody, so it's asked.
     */
    private suspend fun followSelection(mode: ActionMode) {
        while (this.mode === mode) {
            val label = lookUp.menuLabel(selectedText())
            if (label != null && label != lookUpLabel && this.mode === mode) {
                lookUpLabel = label
                mode.invalidate()
            }
            delay(SELECTION_CHECK_MS)
        }
    }

    private suspend fun selectedText(): String? = navigator()?.currentSelection()?.locator?.text?.highlight

    /**
     * Opens the look-up sheet on what's selected. The selection stays marked under the sheet and
     * goes with it, unless the sheet came up by itself ([whenWord]): the menu is then still there
     * for highlighting or copying.
     */
    suspend fun openLookUp(whenWord: Boolean = false) {
        val nav = navigator() ?: return
        val locator = nav.currentSelection()?.locator ?: return
        val text = locator.text
        if (whenWord && !lookUp.opensItself(text.highlight)) return
        val selection = LookUpSelection.of(text.highlight, text.before, text.after) ?: return
        val key = UUID.randomUUID().toString()
        val saved = saveRange(nav, key)
        var noting: Job? = null
        val openedIn = mode
        lookUp.open(
            selection = selection,
            onNote = { note ->
                noting = activity.lifecycleScope.launch {
                    onHighlight(locator, if (saved) captureCfi(nav, locator, key) else null, note)
                }
            },
            onClosed = {
                activity.lifecycleScope.launch {
                    noting?.join()
                    if (saved) forgetRange(nav, key)
                    if (!whenWord) {
                        openedIn?.finish()
                        nav.clearSelection()
                    }
                }
            },
        )
    }

    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
        when (item.itemId) {
            MENU_LOOK_UP -> {
                activity.lifecycleScope.launch { openLookUp() }
                return true
            }
            MENU_COPY -> {
                activity.lifecycleScope.launch {
                    selectedText()?.let(lookUp.device::copy)
                    mode.finish()
                    navigator()?.clearSelection()
                }
                return true
            }
        }
        if (item.itemId == MENU_READ_FROM_HERE) {
            val nav = navigator() ?: return false
            val action = readFromHere() ?: return false
            activity.lifecycleScope.launch {
                action(nav)
                mode.finish()
                nav.clearSelection()
            }
            return true
        }
        if (item.itemId != MENU_HIGHLIGHT) return false
        val nav = navigator() ?: return false
        activity.lifecycleScope.launch {
            val selection = nav.currentSelection()
            if (selection == null) {
                mode.finish()
                return@launch
            }
            val key = UUID.randomUUID().toString()
            val saved = saveRange(nav, key)
            mode.finish()
            val cfi = if (saved) {
                try {
                    captureCfi(nav, selection.locator, key)
                } finally {
                    forgetRange(nav, key)
                }
            } else {
                null
            }
            if (cfi == null) Logger.w("HighlightSelection", "Could not verify the selected EPUB position; saving locally")
            onHighlight(selection.locator, cfi, null)
            nav.clearSelection()
        }
        return true
    }

    /** Keeps the selected range on the page under [key], for [captureCfi] once the selection has gone. */
    private suspend fun saveRange(nav: EpubNavigatorFragment, key: String): Boolean = nav.evaluateJavascript(
        """(function() {
            const s = window.getSelection();
            if (!s || s.rangeCount !== 1 || s.isCollapsed) return false;
            window.__dexxiconHighlightRanges ||= {};
            window.__dexxiconHighlightRanges["$key"] = s.getRangeAt(0).cloneRange();
            return true;
        })()""",
    ) == "true"

    private suspend fun forgetRange(nav: EpubNavigatorFragment, key: String) {
        nav.evaluateJavascript("delete window.__dexxiconHighlightRanges?.['$key']")
    }

    private suspend fun captureCfi(nav: EpubNavigatorFragment, locator: Locator, key: String): String? {
        try {
            val container = readResource("META-INF/container.xml") ?: return null
            val packagePath = EpubPackage.rootFilePath(container) ?: return null
            val packageXml = readResource(packagePath) ?: return null
            val step = EpubPackage.spineStep(packageXml, packagePath, locator.href.toString()) ?: return null
            val chapter = readResource(locator.href.toString()) ?: return null
            val text = locator.text.highlight ?: return null
            val result = nav.evaluateJavascript(epubSelectionCfiScript(chapter, step, text, key)) ?: return null
            return JSONTokener(result).nextValue() as? String
        } catch (error: IOException) {
            Logger.w("HighlightSelection", "Could not read the EPUB package: ${error::class.simpleName}")
        } catch (error: IllegalArgumentException) {
            Logger.w("HighlightSelection", "Invalid EPUB package: ${error::class.simpleName}")
        } catch (error: JSONException) {
            Logger.w("HighlightSelection", "Could not decode the EPUB position")
        }
        return null
    }

    private suspend fun readResource(href: String): String? {
        val resource = Url(href)?.let(publication::get) ?: return null
        return try {
            val result = resource.read()
            result.getOrNull()?.decodeToString().also {
                if (it == null) Logger.w("HighlightSelection", "Could not read EPUB resource: ${result.failureOrNull()}")
            }
        } finally {
            resource.close()
        }
    }

    override fun onDestroyActionMode(mode: ActionMode) {
        if (this.mode === mode) this.mode = null
        onSelectingChange(false)
    }

    private companion object {
        const val SELECTION_CHECK_MS = 300L
        const val MENU_HIGHLIGHT = 0x7ADD
        const val MENU_READ_FROM_HERE = 0x7ADE
        const val MENU_LOOK_UP = 0x7ADF
        const val MENU_COPY = 0x7AE0
    }
}
