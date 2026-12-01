package net.dexxicon.reader.core.media

/**
 * issue #404 — which loaded book has really been moved: played, or skipped through. Loading one
 * reports a position too (where it starts), and saving that marked the book as unsynced, so a
 * later sync pushed it over progress made elsewhere in the meantime.
 */
internal class PlayedBook {
    private var mediaId: String? = null

    fun onPlayedOrSought(id: String) {
        mediaId = id
    }

    /** [id] is current now (null: nothing is). Another book taking over means this one has to be
     *  played again; the same one reported again (a new chapter title) still counts. */
    fun onCurrentItem(id: String?) {
        if (id != mediaId) mediaId = null
    }

    fun shouldSave(id: String): Boolean = id == mediaId
}
