package net.dexxicon.reader.feature.reader.epub

import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.serverapi.annotation.EpubPackage
import net.dexxicon.reader.core.serverapi.annotation.epubSelectionCfiScript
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
 * Adds a "Highlight" item to the text-selection context menu. On tap it reads the current
 * selection from the navigator and hands the [Locator] to [onHighlight].
 *
 * issue #495 — and "Read from here" first, when the book has narration: [readFromHere] gives
 * what to run then (null hides the item), while the selection is still there to read.
 */
class HighlightSelectionCallback(
    private val activity: FragmentActivity,
    private val navigator: () -> EpubNavigatorFragment?,
    private val publication: Publication,
    private val onHighlight: (Locator, String?) -> Unit,
    private val readFromHere: () -> (suspend (EpubNavigatorFragment) -> Unit)? = { null },
    /** issue #726 — whether text is selected: true once the menu comes up, false once it goes. */
    private val onSelectingChange: (Boolean) -> Unit = {},
) : ActionMode.Callback {

    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
        if (readFromHere() != null) menu.add(0, MENU_READ_FROM_HERE, 0, "Read from here")
        menu.add(0, MENU_HIGHLIGHT, 1, "Highlight")
        onSelectingChange(true)
        return true
    }

    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false

    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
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
            val saved = nav.evaluateJavascript(
                """(function() {
                    const s = window.getSelection();
                    if (!s || s.rangeCount !== 1 || s.isCollapsed) return false;
                    window.__dexxiconHighlightRanges ||= {};
                    window.__dexxiconHighlightRanges["$key"] = s.getRangeAt(0).cloneRange();
                    return true;
                })()""",
            ) == "true"
            mode.finish()
            val cfi = if (saved) {
                try {
                    captureCfi(nav, selection.locator, key)
                } finally {
                    nav.evaluateJavascript("delete window.__dexxiconHighlightRanges?.['$key']")
                }
            } else {
                null
            }
            if (cfi == null) Logger.w("HighlightSelection", "Could not verify the selected EPUB position; saving locally")
            onHighlight(selection.locator, cfi)
            nav.clearSelection()
        }
        return true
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

    override fun onDestroyActionMode(mode: ActionMode) = onSelectingChange(false)

    private companion object {
        const val MENU_HIGHLIGHT = 0x7ADD
        const val MENU_READ_FROM_HERE = 0x7ADE
    }
}
