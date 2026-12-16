package net.dexxicon.reader.shared.reader.lookup

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.dexxicon.reader.core.data.lookup.LanguageChoice
import net.dexxicon.reader.shared.appContainer

/**
 * issue #619 — the look-up sheet on iOS. Swift has the selection and its menu; the sheet and its
 * [LookUpController] are the same ones Android uses. Swift calls these functions (`LookUpBridgeKt`).
 */
private class LookUpSession(val controller: LookUpController, val scope: CoroutineScope)

private var session: LookUpSession? = null
private val current = MutableStateFlow<LookUpController?>(null)

/** The open book's look-up, for the reader's chrome. */
internal val lookUpSession: StateFlow<LookUpController?> = current.asStateFlow()

fun lookUpOpenBook(serverId: String, bookId: String, title: String, language: String?) {
    lookUpCloseBook()
    val scope = MainScope()
    val controller = LookUpController(scope, appContainer.lookUp, LookUpBook(serverId, bookId, title, LanguageChoice.base(language)))
    session = LookUpSession(controller, scope)
    current.value = controller
}

fun lookUpCloseBook() {
    val closing = session ?: return
    session = null
    current.value = null
    closing.controller.close()
    closing.scope.cancel()
}

/** "Look up" or "Translate" for the selected text; null for neither. */
fun lookUpMenuLabel(text: String?): String? = session?.controller?.menuLabel(text)

/** Whether selecting [text] opens the sheet without the menu. */
fun lookUpOpensItself(text: String?): Boolean =
    session?.controller?.let { it.state.value == null && it.opensItself(text) } == true

/** Opens the sheet; [onNote] gets a translation to keep as a note on the selection, [onClosed] runs once. */
fun lookUpOpen(
    text: String?,
    before: String?,
    after: String?,
    translate: Boolean,
    onNote: (String) -> Unit,
    onClosed: () -> Unit,
) {
    val selection = LookUpSelection.of(text, before, after) ?: return
    session?.controller?.open(selection, onNote, onClosed, if (translate) LookUpTab.TRANSLATE else null)
}
