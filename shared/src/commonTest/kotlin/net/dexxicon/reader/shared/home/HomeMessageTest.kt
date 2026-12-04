package net.dexxicon.reader.shared.home

import androidx.compose.material3.SnackbarDuration
import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #508 — Home's snackbar always goes away on its own. */
class HomeMessageTest {
    @Test
    fun anUndoStaysLongerButNotForever() {
        val undo = HomeMessage("Removed “Dune” from Continue", actionLabel = "Undo", onAction = {})
        assertEquals(SnackbarDuration.Long, undo.snackbarDuration)
    }

    @Test
    fun aPlainNoteIsShort() {
        assertEquals(SnackbarDuration.Short, HomeMessage("Couldn't open “Dune”.").snackbarDuration)
    }
}
