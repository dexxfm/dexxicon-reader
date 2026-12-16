package net.dexxicon.reader.shared.collections

import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.isUnreachable
import net.dexxicon.reader.core.model.CollectionHolds
import net.dexxicon.reader.shared.library.bookCountText

/** issues #731, #732 — the wording of collections, apart from the screens so it can be tested. */
internal object CollectionTexts {

    /** On book details: what the book's chip says. */
    fun chip(count: Int): String = when (count) {
        0 -> "Add to collection"
        1 -> "In 1 collection"
        else -> "In $count collections"
    }

    /** "9 books", "14 issues", "5 series": what a collection holds, counted. */
    fun count(holds: CollectionHolds, count: Int): String = when (holds) {
        CollectionHolds.BOOKS -> bookCountText(count)
        CollectionHolds.ISSUES -> if (count == 1) "1 issue" else "$count issues"
        CollectionHolds.SERIES -> "$count series"
    }

    /** The heading over a comic server's lists, and what ticking one adds. */
    fun heading(holds: CollectionHolds): String = if (holds == CollectionHolds.ISSUES) "Reading lists" else "Collections"

    fun adds(holds: CollectionHolds, seriesSize: Int?): String = when {
        holds != CollectionHolds.SERIES -> "Adds this issue only."
        seriesSize == null || seriesSize < 2 -> "Adds the whole series."
        else -> "Adds the whole series, all $seriesSize issues."
    }

    /** In "New collection", for a comic: what each kind is. */
    fun kind(holds: CollectionHolds): String = if (holds == CollectionHolds.ISSUES) "Reading list" else "Collection"

    fun kindAdds(holds: CollectionHolds, seriesSize: Int?): String = when {
        holds != CollectionHolds.SERIES -> "Holds single issues. Adds this issue."
        seriesSize == null || seriesSize < 2 -> "Holds whole series. Adds this one."
        else -> "Holds whole series. Adds all $seriesSize issues."
    }

    fun seenBy(shared: Boolean): String =
        if (shared) "Everyone who can open this library will see it." else "Only you will see it."

    /** Why something couldn't be put in or taken out; the row is tapped to try again. */
    fun notChanged(adding: Boolean, error: DexxiconError, server: String): String =
        "${if (adding) "Not added" else "Not removed"}: ${reason(error, server)}. Tap to try again."

    /** The snackbar after a removal from inside a collection failed. */
    fun notRemoved(error: DexxiconError, server: String): String = "Not removed: ${reason(error, server)}."

    /** ...and after Undo couldn't put it back. */
    fun notPutBack(error: DexxiconError, server: String): String = "Not put back: ${reason(error, server)}."

    fun notCreated(error: DexxiconError, server: String): String = when {
        error.isUnreachable -> "Couldn't reach $server, so the collection wasn't created."
        error is DexxiconError.Unauthorized -> "$server didn't allow it, so the collection wasn't created."
        else -> "$server couldn't create the collection."
    }

    fun nameTaken(server: String): String = "$server already has a collection with this name. Choose another one."

    // ---- issue #743: renaming and deleting ----

    fun notRenamed(error: DexxiconError, server: String): String = when {
        error.isUnreachable -> "Couldn't reach $server, so the name wasn't changed."
        error is DexxiconError.Unauthorized -> "$server didn't allow it, so the name wasn't changed."
        error is DexxiconError.NotFound -> "This collection is no longer on $server."
        else -> "$server couldn't rename the collection."
    }

    fun deleteTitle(name: String): String = "Delete “$name”?"

    /**
     * What deleting takes away, and what stays. [count] is what it holds, where known; a
     * collection others see says that they lose it too.
     */
    fun deleteText(shared: Boolean, server: String, holds: CollectionHolds, count: Int?): String {
        val what = when {
            count == null || count < 1 -> when (holds) {
                CollectionHolds.BOOKS -> "The books in it"
                CollectionHolds.ISSUES -> "The issues in it"
                CollectionHolds.SERIES -> "The series in it"
            }
            else -> "The ${count(holds, count)} in it"
        }
        val stay = if (count == 1) "stays" else "stay"
        val kept = if (count == 0) "" else "$what $stay ${if (shared) "on the server" else "in your library"}. "
        return (if (shared) "Everyone on $server will lose this collection. " else "") + kept + "This can't be undone."
    }

    fun deleted(name: String): String = "“$name” was deleted"

    fun notDeleted(error: DexxiconError, server: String): String = "Not deleted: ${reason(error, server)}."

    /** Over a menu without Rename and Delete, for a collection the server would let others change. */
    fun locked(ownedByOther: Boolean, server: String): String =
        if (ownedByOther) "Shared with you. Only its owner can rename or delete it." else "Your account on $server can't rename or delete collections."

    /** Mid-sentence, without its full stop. */
    private fun reason(error: DexxiconError, server: String): String = when {
        error.isUnreachable -> "couldn't reach $server"
        error is DexxiconError.Unauthorized -> "$server didn't allow it"
        error is DexxiconError.NotFound -> "it's no longer on $server"
        error is DexxiconError.Unsupported -> error.message?.trimEnd('.') ?: "$server can't do that"
        else -> "$server had a problem"
    }
}
